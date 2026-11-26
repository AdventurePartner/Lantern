package org.lantern.core.animgraph.runtime

import kotlin.math.min
import org.lantern.core.animgraph.clip.Clip
import org.lantern.core.animgraph.def.ActionDef
import org.lantern.core.animgraph.def.Authority
import org.lantern.core.animgraph.def.EventDef
import org.lantern.core.animgraph.def.MotionDef
import org.lantern.core.animgraph.def.Range
import org.lantern.core.animgraph.def.StepDef
import org.lantern.core.animgraph.pose.Pose
import org.lantern.core.animgraph.pose.PoseOps

/** 动作是怎么开始的 */
enum class Origin {
    /** 本客户端按自己看到的触发播放（纯表现） */
    LOCAL,

    /** 本地玩家 predicted 动作：本地先播，已上报服务端 */
    OWN_PREDICTED,

    /** 服务端下发 */
    SERVER
}

/** 服务端播放指令（ActionPlay） */
class ServerPlay(
    /** 动作 id；null = 临时动作（只播一段剪辑） */
    val actionId: String?,
    val step: Int = 0,
    val direction: String = "none",
    val instance: Long,
    /** 发起到现在已经过的秒数（迟到的观察者从中途接上） */
    val offset: Float = 0f,
    /** 本客户端负责回报播完 */
    val report: Boolean = false,
    // 临时动作参数
    val clip: String? = null,
    val library: String? = null,
    val slot: String? = null,
    val priority: Int = 100,
    val loop: Boolean = false,
    val speed: Float = 1f,
    val blendIn: Float = 0.25f,
    val blendOut: Float = 0.25f
)

/**
 * 一次动作播放。权重 = 淡入进度 × 淡出余量；被新动作顶替的旧播放保留到新的完全淡入，
 * 期间两者交叉淡化
 */
class Playback internal constructor(
    val action: ActionDef?,
    val actionId: String,
    val instance: Long,
    val origin: Origin,
    val stepIndex: Int,
    val step: StepDef?,
    val direction: String,
    val slot: String,
    val priority: Int,
    val clip: Clip,
    val loop: Boolean,
    var speed: Float,
    val blendIn: Float,
    val blendOut: Float,
    val exclusive: Boolean,
    val interruptible: Boolean,
    val report: Boolean
) {
    var time = 0f
        internal set
    internal var fadeIn = 0f
    internal var fadingOut = false
    internal var fadeOutElapsed = 0f
    internal var fadeOutDuration = 0f
    var paused = false
        internal set
    internal var superseded = false
    internal var nextEvent = 0
    internal var finished = false
    internal val events: List<Pair<Float, EventDef>> =
        (step?.events ?: emptyList()).map { it.at.seconds(clip.length) to it }.sortedBy { it.first }
    internal val locks: List<Pair<String, Range>> =
        step?.windows?.locks?.flatMap { (k, ranges) -> ranges.map { k to it } } ?: emptyList()
    internal var nextLock = BooleanArray(locks.size)

    /** 可以接下一段/分支的时刻（秒） */
    val cancelAt: Float = step?.cancel?.seconds(clip.length) ?: clip.length

    fun weight(): Float {
        val inW = if (blendIn <= 0f) 1f else min(fadeIn / blendIn, 1f)
        val outW = if (!fadingOut) 1f else if (fadeOutDuration <= 0f) 0f else 1f - min(fadeOutElapsed / fadeOutDuration, 1f)
        return inW * outW
    }

    internal val done: Boolean get() = fadingOut && fadeOutElapsed >= fadeOutDuration

    /** 仍在主导所在槽（没被顶替、没在淡出） */
    val active: Boolean get() = !fadingOut && !superseded
}

/**
 * 动作调度：槽位、优先级打断、连招段位与输入缓冲、权威分流、事件与位移。
 *
 * 权威分流（谁来发起）：
 * - 本地玩家：predicted 本地先播并上报；confirmed 只发请求；local 直接播；server 不理会本地触发
 * - 其他玩家：只播 local 动作，其余等服务端转播
 * - 生物：除 server 外都当本地表现播（生物的挥手、受击是每个客户端都看得到的）
 */
class ActionRunner internal constructor(private val graph: GraphInstance) {

    private class ComboState {
        var step = -1
        var lastTriggerAt = 0.0
        var cancelReadyAt = 0.0
    }

    private class Queued(val action: ActionDef, val origin: Origin, val expiresAt: Double)

    private val slots = LinkedHashMap<String, ArrayList<Playback>>()
    private val combos = HashMap<String, ComboState>()
    private val cooldowns = HashMap<String, Double>()
    private val consumer = Triggers.Consumer()
    private var queued: Queued? = null
    private var localInstance = LOCAL_INSTANCE_BASE

    /** 触发器名 -> 用它触发的动作（优先级降序） */
    private val byTrigger: Map<String, List<ActionDef>> = graph.graphDef.actions
        .mapNotNull { graph.defs.actions[it] }
        .filter { it.trigger.event != null }
        .groupBy { it.trigger.event!! }
        .mapValues { (_, v) -> v.sortedByDescending { it.priority } }

    fun playbacks(): List<Playback> = slots.values.flatten()

    fun isActive(actionId: String): Boolean = slots.values.any { list -> list.any { it.actionId == actionId && it.active } }

    fun timeOf(actionId: String): Float =
        slots.values.asSequence().flatten().firstOrNull { it.actionId == actionId && it.active }?.time ?: -1f

    val anyActive: Boolean get() = slots.values.any { list -> list.any { it.active } }

    /**
     * 本地玩家这一下左键是否交给连招：图里有压制原版攻击的 `trigger: attack` 动作且此刻能起（冷却与 when 通过）
     * 或正在播，或者正在播任何压制原版攻击的动作。平台据此不发原版攻击——原版攻击包比连招起播上报早一帧到服务端，
     * 那时服务端还没有压制窗口，每轮第一下会漏出原版伤害
     */
    fun takesMeleeClick(): Boolean {
        if (graph.role != GraphInstance.Role.OWNER) return false
        if (slots.values.any { list -> list.any { it.active && it.action?.suppressVanillaAttack == true } }) return true
        val candidates = byTrigger["attack"] ?: return false
        return candidates.any { action ->
            action.suppressVanillaAttack &&
                (action.authority == Authority.PREDICTED || action.authority == Authority.CONFIRMED) &&
                (isActive(action.id) || ready(action))
        }
    }

    // ------------------------------------------------------------ 每帧

    internal fun update(dt: Float) {
        val now = graph.now
        for (name in byTrigger.keys) {
            if (graph.triggers.pending(name, consumer, now)) {
                graph.triggers.consume(name, consumer)
                onTrigger(name)
            }
        }
        queued?.let { q ->
            if (now > q.expiresAt) queued = null else if (comboAdvance(q.action, q.origin, queueIfEarly = false)) queued = null
        }
        for (list in slots.values) {
            for (p in list) advance(p, dt)
            // 最新一个完全淡入的播放之前的旧播放都可以丢了
            val lastFull = list.indexOfLast { it.active && it.weight() >= 1f }
            if (lastFull > 0) repeat(lastFull) { list.removeAt(0) }
            list.removeAll { it.done }
        }
    }

    private fun advance(p: Playback, dt: Float) {
        if (p.paused) return
        val prev = p.time
        p.time += dt * p.speed
        p.fadeIn += dt
        if (p.fadingOut) p.fadeOutElapsed += dt
        val length = p.clip.length
        var wrapped = false
        if (p.loop && length > 0f) {
            if (p.time >= length) {
                wrapped = true
                p.time %= length
            }
        } else {
            p.time = p.time.coerceIn(0f, length)
        }
        fireEvents(p, prev, wrapped)
        if (p.clip.events.isNotEmpty() && p.time != prev) graph.emitClipEvents(p.clip, prev, p.time, wrapped)
        if (graph.role == GraphInstance.Role.OWNER) predictLocks(p)
        // on-finish: kill 的死亡演出停在末帧等服务端处死，不淡出（否则尸体先站起来一下）
        if (!p.loop && p.active && p.action?.onFinish != "kill") {
            // 收尾与下层交叠：提前一个淡出时长开始退，淡出发生在动作尾段里，
            // 而不是播完定格一帧再淡（旧实现翻滚落地「发死」的来源）。交叠上限取剪辑的一半
            val overlap = min(p.blendOut, length * 0.5f)
            if (p.time >= length - overlap) beginFadeOut(p, p.blendOut)
        }
        if (!p.loop && !p.finished && p.time >= length) {
            p.finished = true
            onFinished(p)
        }
    }

    private fun fireEvents(p: Playback, prev: Float, wrapped: Boolean) {
        if (p.events.isEmpty()) return
        if (wrapped) {
            // 循环一圈：先把尾巴上的事件放完，再从头开始
            while (p.nextEvent < p.events.size) dispatch(p, p.events[p.nextEvent++].second)
            p.nextEvent = 0
        }
        while (p.nextEvent < p.events.size && p.events[p.nextEvent].first <= p.time) {
            dispatch(p, p.events[p.nextEvent++].second)
        }
    }

    private fun dispatch(p: Playback, event: EventDef) {
        when (event.kind) {
            EventDef.Kind.SERVER -> {}
            EventDef.Kind.SCRIPT -> event.script?.eval(graph.env)
            else -> graph.host.cosmeticEvent(graph.uuid, event, null)
        }
    }

    private fun predictLocks(p: Playback) {
        for (i in p.locks.indices) {
            if (p.nextLock[i]) continue
            val (kind, range) = p.locks[i]
            val from = range.from.seconds(p.clip.length)
            if (p.time >= from) {
                p.nextLock[i] = true
                val to = range.to.seconds(p.clip.length)
                if (to > from) graph.host.predictLock(graph.uuid, kind, (to - from) / maxOf(p.speed, 0.01f))
            }
        }
    }

    private fun beginFadeOut(p: Playback, duration: Float) {
        if (p.fadingOut) return
        p.fadingOut = true
        p.fadeOutElapsed = 0f
        p.fadeOutDuration = duration
    }

    private fun onFinished(p: Playback) {
        if (p.report) graph.host.reportFinish(graph.uuid, p.instance, p.clip.length)
        val action = p.action ?: return
        val next = action.onFinish ?: return
        if (next == "kill") return
        // 接续由发起方负责：本地/预测动作在本地接，服务端动作由服务端接
        if (p.origin == Origin.SERVER) return
        val nextAction = graph.defs.actions[next] ?: return
        start(nextAction, 0, p.direction, p.origin)
    }

    // ------------------------------------------------------------ 触发

    private fun originFor(action: ActionDef): Origin? = when (graph.role) {
        GraphInstance.Role.OWNER -> when (action.authority) {
            Authority.PREDICTED -> Origin.OWN_PREDICTED
            Authority.LOCAL -> Origin.LOCAL
            Authority.CONFIRMED -> {
                graph.host.requestStart(graph.uuid, action, "none")
                null
            }
            Authority.SERVER -> null
        }
        GraphInstance.Role.REMOTE_PLAYER -> if (action.authority == Authority.LOCAL) Origin.LOCAL else null
        GraphInstance.Role.ENTITY -> if (action.authority == Authority.SERVER) null else Origin.LOCAL
    }

    private fun ready(action: ActionDef): Boolean {
        val readyAt = cooldowns[action.id] ?: 0.0
        if (graph.now < readyAt) return false
        return action.condition?.evalBool(graph.env) ?: true
    }

    private fun onTrigger(name: String) {
        if (tryBranch(name)) return
        val candidates = byTrigger[name] ?: return
        for (action in candidates) {
            if (!ready(action) && !isActive(action.id)) continue
            val origin = originFor(action) ?: continue
            val started = if (action.steps.size > 1 || action.steps[0].cancel != null) {
                comboAdvance(action, origin, queueIfEarly = true)
            } else {
                start(action, 0, "none", origin)
            }
            if (started) return
        }
    }

    /** 可取消窗口内收到分支触发：转去目标动作 */
    private fun tryBranch(trigger: String): Boolean {
        for (list in slots.values) {
            val p = list.lastOrNull { it.active } ?: continue
            val target = p.step?.branch?.get(trigger) ?: continue
            if (p.time < p.cancelAt) continue
            val action = graph.defs.actions[target] ?: continue
            val origin = if (p.origin == Origin.SERVER) originFor(action) ?: continue else p.origin
            if (start(action, 0, p.direction, origin)) return true
        }
        return false
    }

    /**
     * 连招推进。当前段还没到可取消点就排队（不打断，否则每刀都被腰斩成快进）；
     * 输入窗口从「当前段可取消」那一刻起算，超过窗口回到第一段
     */
    private fun comboAdvance(action: ActionDef, origin: Origin, queueIfEarly: Boolean): Boolean {
        val now = graph.now
        val combo = combos.getOrPut(action.id) { ComboState() }
        val playing = slots[action.slot]?.lastOrNull { it.active && it.actionId == action.id }
        if (playing != null && playing.time < playing.cancelAt) {
            if (queueIfEarly) {
                queued = Queued(action, origin, maxOf(now + 0.5, combo.cancelReadyAt + 0.15))
                return true
            }
            return false
        }
        val windowStart = maxOf(combo.cancelReadyAt, combo.lastTriggerAt)
        val index = if (combo.step < 0 || (action.window > 0f && now - windowStart > action.window)) {
            0
        } else {
            (combo.step + 1) % action.steps.size
        }
        if (!start(action, index, "none", origin)) {
            if (queueIfEarly && playing != null) {
                queued = Queued(action, origin, now + 0.5)
                return true
            }
            return false
        }
        return true
    }

    /** 本地玩家按下动作键 */
    fun inputPressed(actionId: String, direction: String): Boolean {
        if (graph.role != GraphInstance.Role.OWNER) return false
        if (actionId !in graph.graphDef.actions) return false
        if (tryBranch(actionId)) return true
        val action = graph.defs.actions[actionId] ?: return false
        if (!ready(action)) return false
        if (action.authority == Authority.CONFIRMED) {
            // 只发请求，放行后服务端回发 ActionPlay；本地也记冷却，免得连按刷请求
            graph.host.requestStart(graph.uuid, action, direction)
            if (action.cooldown > 0f) cooldowns[action.id] = graph.now + action.cooldown
            return true
        }
        val origin = originFor(action) ?: return false
        return if (action.steps.size > 1) comboAdvance(action, origin, queueIfEarly = true) else start(action, 0, direction, origin)
    }

    // ------------------------------------------------------------ 起播

    private fun activeIn(slot: String): Playback? = slots[slot]?.lastOrNull { it.active }

    private fun canStart(slot: String, priority: Int, actionId: String): Boolean {
        activeIn(slot)?.let { a ->
            if (a.actionId != actionId) {
                if (priority < a.priority) return false
                if (priority == a.priority && !a.interruptible) return false
            }
        }
        for ((s, list) in slots) {
            if (s == slot) continue
            val o = list.lastOrNull { it.active } ?: continue
            if (o.exclusive && o.priority >= priority && o.actionId != actionId) return false
        }
        return true
    }

    internal fun start(
        action: ActionDef,
        stepIndex: Int,
        direction: String,
        origin: Origin,
        instance: Long = nextInstance(),
        offset: Float = 0f,
        report: Boolean = origin == Origin.OWN_PREDICTED
    ): Boolean {
        val step = action.steps.getOrNull(stepIndex) ?: return false
        if (action.slot !in graph.graphDef.slots) return false
        val ref = step.clip.resolve(direction) ?: return false
        val clip = graph.resolveClip(ref, action.library) ?: return false
        if (!canStart(action.slot, action.priority, action.id)) return false
        val p = Playback(
            action, action.id, instance, origin, stepIndex, step, direction, action.slot, action.priority, clip,
            step.loop, step.speed, step.blendIn, step.blendOut, action.exclusive, action.interruptible, report
        )
        place(p, offset, step.motion)
        if (action.cooldown > 0f) cooldowns[action.id] = graph.now + action.cooldown
        val combo = combos.getOrPut(action.id) { ComboState() }
        combo.step = stepIndex
        combo.lastTriggerAt = graph.now
        combo.cancelReadyAt = graph.now + p.cancelAt / maxOf(p.speed, 0.01f)
        if (origin == Origin.OWN_PREDICTED) graph.host.reportStart(graph.uuid, action, stepIndex, direction, instance, clip.length)
        return true
    }

    private fun place(p: Playback, offset: Float, motion: MotionDef?) {
        val list = slots.getOrPut(p.slot) { ArrayList() }
        // 顶替：旧的保留到新的淡入完成，期间交叉淡化；旧的带位移就停掉
        for (old in list) {
            if (old.active) {
                old.superseded = true
                if (old.step?.motion != null && graph.role == GraphInstance.Role.OWNER) graph.host.stopMotion(graph.uuid)
            }
        }
        if (p.exclusive) {
            for ((s, other) in slots) {
                if (s == p.slot) continue
                other.filter { it.active && it.priority < p.priority }.forEach { beginFadeOut(it, 0.1f) }
            }
            if (queued != null) queued = null
        }
        p.time = offset.coerceIn(0f, p.clip.length)
        if (offset > 0f) {
            p.fadeIn = p.blendIn
            while (p.nextEvent < p.events.size && p.events[p.nextEvent].first <= p.time) p.nextEvent++
        }
        list += p
        if (motion != null && motion.distance > 0f && graph.role == GraphInstance.Role.OWNER) {
            graph.host.startMotion(graph.uuid, motion, p.direction, p.clip.length / maxOf(p.speed, 0.01f))
        }
    }

    private fun nextInstance(): Long = ++localInstance

    // ------------------------------------------------------------ 服务端

    fun serverPlay(msg: ServerPlay): Boolean {
        // 自己预测的动作服务端不会回发；万一收到同一实例就忽略
        if (playbacks().any { it.instance == msg.instance && it.active }) return true
        val id = msg.actionId
        if (id != null) {
            val action = graph.defs.actions[id] ?: return false
            return start(action, msg.step, msg.direction, Origin.SERVER, msg.instance, msg.offset, msg.report)
        }
        val clipName = msg.clip ?: return false
        val clip = graph.resolveClip(clipName, msg.library) ?: return false
        val slot = msg.slot?.takeIf { it in graph.graphDef.slots }
            ?: graph.graphDef.slots.keys.firstOrNull() ?: return false
        if (!canStart(slot, msg.priority, "clip:$clipName")) return false
        val p = Playback(
            null, "clip:$clipName", msg.instance, Origin.SERVER, 0, null, msg.direction, slot, msg.priority, clip,
            msg.loop, msg.speed, msg.blendIn, msg.blendOut, exclusive = true, interruptible = false, report = msg.report
        )
        place(p, msg.offset, null)
        return true
    }

    /** stop / cancel / pause / resume / seek / speed */
    fun control(instance: Long, op: String, value: Float = 0f) {
        val p = playbacks().firstOrNull { it.instance == instance } ?: return
        when (op) {
            "stop" -> beginFadeOut(p, p.blendOut)
            "cancel" -> {
                beginFadeOut(p, 0.1f)
                if (p.step?.motion != null && graph.role == GraphInstance.Role.OWNER) graph.host.stopMotion(graph.uuid)
                // 被拒的预测动作：冷却退回，免得玩家白等
                p.action?.let { cooldowns.remove(it.id) }
            }
            "pause" -> p.paused = true
            "resume" -> p.paused = false
            "seek" -> {
                p.time = if (p.loop && p.clip.length > 0f) ((value % p.clip.length) + p.clip.length) % p.clip.length
                else value.coerceIn(0f, p.clip.length)
                p.nextEvent = p.events.indexOfFirst { it.first > p.time }.let { if (it < 0) p.events.size else it }
            }
            "speed" -> p.speed = value
        }
    }

    /** 服务端按动作 id 停（stop 全部同名动作） */
    fun stopAction(actionId: String) {
        for (p in playbacks()) if (p.actionId == actionId && p.active) beginFadeOut(p, p.blendOut)
    }

    fun clear() {
        slots.clear()
        combos.clear()
        queued = null
    }

    // ------------------------------------------------------------ 采样

    internal fun slotPose(slot: String, out: Pose): Boolean {
        val list = slots[slot] ?: return false
        if (list.isEmpty()) return false
        val env = graph.env
        var acc: Pose? = null
        for (p in list) {
            val w = p.weight()
            val tmp = graph.borrow()
            PoseOps.sample(p.clip, p.time, p.loop, env, tmp)
            if (acc == null) {
                PoseOps.scale(tmp, w)
                acc = tmp
            } else {
                val next = graph.borrow()
                PoseOps.crossfade(acc, tmp, w, next)
                graph.release(acc)
                graph.release(tmp)
                acc = next
            }
        }
        val result = acc ?: return false
        PoseOps.copy(result, out)
        graph.release(result)
        return true
    }

    fun describe(): String = slots.entries.joinToString("; ") { (slot, list) ->
        "$slot=" + list.joinToString(",") { p ->
            "${p.actionId}#${p.stepIndex}@${"%.2f".format(p.time)}" + (if (p.fadingOut) "↓" else "") + (if (p.paused) "⏸" else "")
        }
    }

    companion object {
        /** 本地生成的实例号带高位，和服务端序号错开 */
        const val LOCAL_INSTANCE_BASE = 1L shl 40
    }
}
