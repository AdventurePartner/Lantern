package org.lantern.core.animgraph.runtime

import java.util.UUID
import org.lantern.core.animgraph.clip.Clip
import org.lantern.core.animgraph.clip.ClipEvent
import org.lantern.core.animgraph.def.AnimDefs
import org.lantern.core.animgraph.def.BlendMode
import org.lantern.core.animgraph.def.ClipSetDef
import org.lantern.core.animgraph.def.GraphDef
import org.lantern.core.animgraph.def.NodeDef
import org.lantern.core.animgraph.def.ParamDef
import org.lantern.core.animgraph.def.ParamType
import org.lantern.core.animgraph.def.RigDef
import org.lantern.core.animgraph.molang.MolangEnv
import org.lantern.core.animgraph.molang.MolangFunctions
import org.lantern.core.animgraph.molang.MolangQueries
import org.lantern.core.animgraph.molang.MolangStrings
import org.lantern.core.animgraph.molang.MolangSymbolTable
import org.lantern.core.animgraph.pose.Pose
import org.lantern.core.animgraph.pose.PoseOps

/**
 * 一个实体的动画图实例：每帧读 [Actor]，求参数、跑各层节点与动作，产出 [pose]。
 *
 * 只在渲染线程使用（各端实体渲染与收包处理都在主线程）
 */
class GraphInstance(
    val uuid: UUID,
    val graphDef: GraphDef,
    val defs: AnimDefs,
    /** 宿主绑定的骨架（外观/模型配置可以覆盖图里写的） */
    val rig: RigDef?,
    val host: AnimHost,
    val role: Role
) : MolangFunctions {

    enum class Role {
        /** 本地玩家自己 */
        OWNER,

        /** 别的玩家 */
        REMOTE_PLAYER,

        /** 非玩家实体 */
        ENTITY
    }

    val env = MolangEnv().also { it.functions = this }
    val triggers = Triggers()
    private val sense = Sense()

    var now = 0.0
        private set
    private var nowMs = 0L
    private var lastMs = -1L
    private var frame = 0L
    private var spawned = false

    /** 当前生效的剪辑集名 */
    var clipset: String = defaultClipset()
        private set

    /** 本帧输出：骨骼名 -> 9 个绝对值（NaN = 回落初始值） */
    var pose: Map<String, FloatArray> = emptyMap()
        private set

    private val syncPhases = HashMap<String, Float>()
    private val pool = ArrayList<Pose>()
    private var actor = Actor()

    // 参数：派生参数的平滑/去抖状态
    private class ParamState(val def: ParamDef, val id: Int) {
        var value = 0.0
        var initialized = false
        var heldSince = 0.0
        var heldValue = false
    }

    private val derived = ArrayList<ParamState>()
    private val missingReported = HashSet<String>()
    private val recentTransitions = ArrayDeque<String>()

    private val ctx = object : EvalContext {
        override val graph: GraphInstance get() = this@GraphInstance
        override val frame: Long get() = this@GraphInstance.frame
        override val now: Double get() = this@GraphInstance.now
        override fun resolveClip(ref: String, library: String?) = this@GraphInstance.resolveClip(ref, library)
        override fun syncPhase(group: String) = syncPhases[group]
        override fun setSyncPhase(group: String, phase: Float) {
            syncPhases[group] = phase
        }
        override fun emitClipEvents(clip: Clip, from: Float, to: Float, wrapped: Boolean) =
            this@GraphInstance.emitClipEvents(clip, from, to, wrapped)
        override fun slotPose(slot: String, out: Pose) = actions.slotPose(slot, out)
        override fun borrow() = this@GraphInstance.borrow()
        override fun release(pose: Pose) = this@GraphInstance.release(pose)
        override fun instantiate(def: NodeDef) = NodeFactory.create(def, graphDef.nodes)
    }

    private val layers: List<LayerRt> = graphDef.layers.map { layer ->
        val mask = layer.mask?.let { regions -> rig?.let { MaskRt(it, regions) } }
        LayerRt(layer, NodeFactory.create(layer.node, graphDef.nodes), mask)
    }

    val actions = ActionRunner(this)

    init {
        // 参数默认值
        for (p in defs.params.values + graphDef.params.values) {
            val id = MolangSymbolTable.VARIABLES.id(p.name)
            if (p.derived) {
                derived += ParamState(p, id)
            } else {
                env.variables[id] = defaultOf(p)
            }
        }
    }

    private fun defaultOf(p: ParamDef): Double =
        if (p.type == ParamType.ENUM) MolangStrings.intern(p.defaultString ?: "none") else p.defaultNumber

    // ------------------------------------------------------------ 外部输入

    /** 服务端下发的参数值（数值或枚举文本） */
    fun setParam(name: String, value: Double) {
        env.variables[MolangSymbolTable.VARIABLES.id(name)] = value
    }

    fun setParam(name: String, value: String) {
        env.variables[MolangSymbolTable.VARIABLES.id(name)] = MolangStrings.intern(value)
    }

    fun clearParam(name: String) {
        val p = graphDef.params[name] ?: defs.params[name]
        val id = MolangSymbolTable.VARIABLES.id(name)
        if (p != null && !p.derived) env.variables[id] = defaultOf(p) else env.variables.clear(id)
    }

    /** 服务端发来的触发器 */
    fun fireTrigger(name: String) = triggers.fire(name, now)

    // ------------------------------------------------------------ 每帧

    /**
     * @param nowMs 单调时钟（毫秒）
     */
    fun update(input: Actor, nowMs: Long) {
        actor = input
        val dt = if (lastMs < 0) 0f else ((nowMs - lastMs) / 1000f).coerceIn(0f, 0.25f)
        lastMs = nowMs
        this.nowMs = nowMs
        now = nowMs / 1000.0
        frame++

        sense.update(input, nowMs)
        writeQueries(input, dt)
        fireBuiltinTriggers()
        updateParams(dt)
        clipset = pickClipset()
        actions.update(dt)
        env.setQuery(MolangQueries.IS_ACTING, actions.anyActive)

        val base = borrow()
        for (layer in layers) {
            val lp = borrow()
            val produced = layer.root.evaluate(ctx, dt, lp)
            if (produced) {
                val w = (layer.def.weight?.eval(env)?.toFloat() ?: 1f).coerceIn(0f, 1f)
                layer.weight = w
                layer.mask?.prepare(env)
                when (layer.def.blend) {
                    BlendMode.OVERRIDE -> PoseOps.overlay(base, lp, w, layer.mask)
                    BlendMode.ADDITIVE -> PoseOps.additive(base, lp, w, layer.mask)
                }
            } else {
                layer.weight = 0f
            }
            release(lp)
        }
        pose = PoseOps.finish(base)
        release(base)
    }

    private fun writeQueries(a: Actor, dt: Float) {
        val e = env
        val alive = a.living && !a.dead
        e.setQuery(MolangQueries.DELTA_TIME, dt.toDouble())
        e.setQuery(MolangQueries.LIFE_TIME, a.tickCount / 20.0)
        e.setQuery(MolangQueries.TIME_STAMP, a.gameTime.toDouble())
        e.setQuery(MolangQueries.TIME_OF_DAY, a.dayTime % 24000L / 24000.0)
        e.setQuery(MolangQueries.DAY, a.gameTime / 24000.0)

        e.setQuery(MolangQueries.IS_MOVING, sense.moving)
        e.setQuery(MolangQueries.GROUND_SPEED, sense.groundSpeed.toDouble())
        e.setQuery(MolangQueries.VERTICAL_SPEED, sense.verticalSpeed.toDouble())
        e.setQuery(MolangQueries.FORWARD_SPEED, sense.forwardSpeed.toDouble())
        e.setQuery(MolangQueries.STRAFE_SPEED, sense.strafeSpeed.toDouble())
        e.setQuery(MolangQueries.IS_ON_GROUND, !sense.airborne)
        e.setQuery(MolangQueries.AIR_TIME, sense.airTime(nowMs).toDouble())
        e.setQuery(MolangQueries.DISTANCE_MOVED, sense.distanceMoved)
        e.setQuery(MolangQueries.MODIFIED_MOVE_SPEED, (sense.groundSpeed / 4.317f).coerceIn(0f, 1f).toDouble())

        e.setQuery(MolangQueries.IS_SNEAKING, a.living && a.sneaking)
        e.setQuery(MolangQueries.IS_SPRINTING, a.living && a.sprinting)
        e.setQuery(MolangQueries.IS_IN_WATER, a.living && a.inWater)
        e.setQuery(MolangQueries.IS_RIDING, a.living && a.passenger)
        e.setQuery(MolangQueries.IS_FLYING, a.living && a.flying)
        e.setQuery(MolangQueries.IS_CLIMBING, a.living && a.climbing)
        e.setQuery(MolangQueries.IS_GLIDING, a.living && a.gliding)

        e.setQuery(MolangQueries.IS_ALIVE, alive)
        e.setQuery(MolangQueries.HEALTH, a.health.toDouble())
        e.setQuery(MolangQueries.MAX_HEALTH, a.maxHealth.toDouble())
        e.setQuery(MolangQueries.HURT_TIME, a.hurtTime.toDouble())
        e.setQuery(MolangQueries.IS_BABY, a.baby)
        e.setQuery(MolangQueries.SCALE, a.scale.toDouble())

        e.setQuery(MolangQueries.PITCH, a.pitch.toDouble())
        e.setQuery(MolangQueries.YAW, a.yaw.toDouble())
        e.setQuery(MolangQueries.BODY_Y_ROTATION, a.bodyYaw.toDouble())
        e.setQuery(MolangQueries.YAW_SPEED, a.yawSpeed.toDouble())

        e.setQuery(MolangQueries.IS_USING_ITEM, a.living && a.usingItem)
        e.setQuery(MolangQueries.USING, if (a.living && a.usingItem) a.useAction else "none")
        e.setQuery(MolangQueries.USING_MAIN_HAND, a.usingMainHand)
        e.setQuery(MolangQueries.USE_TIME, a.useTicks / 20.0)
        e.setQuery(MolangQueries.MAINHAND_TYPE, a.mainHandType)
        e.setQuery(MolangQueries.MAINHAND_ID, a.mainHandId)
        e.setQuery(MolangQueries.OFFHAND_TYPE, a.offHandType)
        e.setQuery(MolangQueries.OFFHAND_ID, a.offHandId)
        e.setQuery(MolangQueries.SWING_PROGRESS, a.attackAnim.toDouble())
    }

    private fun fireBuiltinTriggers() {
        if (!spawned) {
            spawned = true
            triggers.fire("spawn", now)
        }
        if (sense.jumped) triggers.fire("jump", now)
        if (sense.landed) triggers.fire("land", now)
        if (sense.attacked) triggers.fire("attack", now)
        if (sense.used) triggers.fire("use", now)
        if (sense.hurt) triggers.fire("hurt", now)
        if (sense.healed) triggers.fire("heal", now)
        if (sense.died) triggers.fire("death", now)
    }

    private fun updateParams(dt: Float) {
        for (s in derived) {
            val p = s.def
            val raw = p.expr!!.eval(env)
            when {
                p.delayOn > 0f || p.delayOff > 0f -> {
                    // 去抖：持续满足才翻转
                    val want = raw != 0.0
                    if (!s.initialized) {
                        s.initialized = true
                        s.heldValue = want
                        s.heldSince = now
                        s.value = if (want) 1.0 else 0.0
                    }
                    if (want != s.heldValue) {
                        s.heldValue = want
                        s.heldSince = now
                    }
                    val need = if (want) p.delayOn else p.delayOff
                    if (now - s.heldSince >= need) s.value = if (want) 1.0 else 0.0
                }
                p.dampUp > 0f || p.dampDown > 0f -> {
                    if (!s.initialized) {
                        s.initialized = true
                        s.value = raw
                    } else {
                        val tau = if (raw > s.value) p.dampUp else p.dampDown
                        s.value = if (tau <= 0f) raw else s.value + (raw - s.value) * minOf(dt / tau, 1f)
                    }
                }
                else -> s.value = raw
            }
            env.variables[s.id] = s.value
        }
    }

    // ------------------------------------------------------------ 剪辑集

    private fun defaultClipset(): String =
        if ("default" in graphDef.clipsets) "default" else graphDef.clipsets.keys.firstOrNull() ?: ""

    private fun pickClipset(): String {
        for (rule in graphDef.clipsetRules) {
            if (rule.condition == null || rule.condition.evalBool(env)) return rule.use
        }
        return defaultClipset()
    }

    private fun clipsetChain(name: String): Sequence<ClipSetDef> = generateSequence(graphDef.clipsets[name]) { set ->
        set.parent?.let { graphDef.clipsets[it] }
    }.take(8)

    /**
     * `@键` 经当前剪辑集（及其父集）解析成剪辑名与库；剪辑原名取 [library]，没写就用当前剪辑集的库
     */
    fun resolveClip(ref: String, library: String?): Clip? {
        val chain = clipsetChain(clipset)
        val name: String
        var lib: String? = library
        if (ref.startsWith("@")) {
            val key = ref.substring(1)
            var found: String? = null
            for (set in chain) {
                found = set.clips[key]
                if (found != null) {
                    lib = lib ?: chain.firstNotNullOfOrNull { it.library }
                    break
                }
            }
            name = found ?: return null
        } else {
            name = ref
            lib = lib ?: chain.firstNotNullOfOrNull { it.library }
        }
        val l = lib ?: return null
        val clip = host.clips(l)?.get(name)
        if (clip == null && missingReported.add("$l#$name")) host.missingClip(uuid, l, name)
        return clip
    }

    internal fun emitClipEvents(clip: Clip, from: Float, to: Float, wrapped: Boolean) {
        for (e in clip.events) {
            val hit = if (wrapped) e.time > from || e.time <= to else e.time > from && e.time <= to
            if (!hit) continue
            if (e.kind == ClipEvent.Kind.SCRIPT) e.script?.eval(env) else host.clipEvent(uuid, e.kind, e.effect, e.locator)
        }
    }

    // ------------------------------------------------------------ 姿态池

    internal fun borrow(): Pose = if (pool.isEmpty()) Pose() else pool.removeAt(pool.size - 1)

    internal fun release(pose: Pose) {
        pose.clear()
        if (pool.size < 32) pool += pose
    }

    // ------------------------------------------------------------ 带参数 query

    override fun call(function: MolangQueries.Function, args: DoubleArray): Double {
        fun str(i: Int) = MolangStrings.lookup(args[i]) ?: ""
        fun bool(b: Boolean) = if (b) 1.0 else 0.0
        return when (function) {
            MolangQueries.ITEM_NAME_HAS -> bool(actor.mainHandName.contains(str(0)))
            MolangQueries.ITEM_LORE_HAS -> bool(actor.mainHandLore.any { it.contains(str(0)) })
            MolangQueries.OFFHAND_NAME_HAS -> bool(actor.offHandName.contains(str(0)))
            MolangQueries.OFFHAND_LORE_HAS -> bool(actor.offHandLore.any { it.contains(str(0)) })
            MolangQueries.IN_STATE -> bool(stateOf(str(0)) == str(1))
            MolangQueries.LAYER_STATE_TIME -> stateMachine(str(0))?.stateTime?.toDouble() ?: 0.0
            MolangQueries.LAYER_WEIGHT -> layers.firstOrNull { it.def.name == str(0) }?.weight?.toDouble() ?: 0.0
            MolangQueries.ACTION_ACTIVE -> bool(actions.isActive(str(0)))
            MolangQueries.ACTION_TIME -> actions.timeOf(str(0)).toDouble()
            else -> 0.0
        }
    }

    private fun stateMachine(layer: String): StateMachineRt? =
        layers.firstOrNull { it.def.name == layer }?.let { NodeFactory.stateMachineOf(it.root) }

    /** 某层状态机的当前状态（调试与 q.in_state 用） */
    fun stateOf(layer: String): String? = stateMachine(layer)?.current

    // ------------------------------------------------------------ 调试

    internal fun recordTransition(path: String, from: String, to: String) {
        recentTransitions.addLast("${"%.2f".format(now % 1000)} $path: $from → $to")
        while (recentTransitions.size > 10) recentTransitions.removeFirst()
    }

    /** 调试叠层：各层、参数、触发器、动作、最近转移 */
    fun describe(): List<String> {
        val out = ArrayList<String>()
        out += "图 ${graphDef.id}  剪辑集 $clipset"
        for (layer in layers) {
            out += "层 ${layer.def.name} ×${"%.2f".format(layer.weight)}  ${layer.root.describe()}"
        }
        out += "动作 " + actions.describe().ifEmpty { "-" }
        val vars = env.variables.snapshot()
        if (vars.isNotEmpty()) {
            out += "参数 " + vars.entries.joinToString { (k, v) -> "$k=" + (MolangStrings.lookup(v) ?: "%.2f".format(v)) }
        }
        val active = triggers.active(now)
        if (active.isNotEmpty()) out += "触发 " + active.joinToString()
        out += "运动 mov=${if (sense.moving) 1 else 0} v=${"%.1f".format(sense.groundSpeed)} air=${"%.2f".format(sense.airTime(nowMs))}"
        if (missingReported.isNotEmpty()) out += "缺剪辑 " + missingReported.joinToString()
        out.addAll(recentTransitions)
        return out
    }
}
