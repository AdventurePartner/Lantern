package org.lantern.core.animgraph.runtime

import org.lantern.core.animgraph.clip.Clip
import org.lantern.core.animgraph.clip.LoopMode
import org.lantern.core.animgraph.def.Blend1DNodeDef
import org.lantern.core.animgraph.def.Blend2DNodeDef
import org.lantern.core.animgraph.def.ClipNodeDef
import org.lantern.core.animgraph.def.EmptyNodeDef
import org.lantern.core.animgraph.def.NodeDef
import org.lantern.core.animgraph.def.RefNodeDef
import org.lantern.core.animgraph.def.SelectNodeDef
import org.lantern.core.animgraph.def.SlotNodeDef
import org.lantern.core.animgraph.def.StateMachineNodeDef
import org.lantern.core.animgraph.def.TimeSpec
import org.lantern.core.animgraph.molang.MolangQueries
import org.lantern.core.animgraph.pose.Pose
import org.lantern.core.animgraph.pose.PoseOps

/** 节点求值需要的图实例能力 */
internal interface EvalContext {
    val graph: GraphInstance
    val frame: Long
    val now: Double

    fun resolveClip(ref: String, library: String?): Clip?
    fun syncPhase(group: String): Float?
    fun setSyncPhase(group: String, phase: Float)
    fun emitClipEvents(clip: Clip, from: Float, to: Float, wrapped: Boolean)
    fun slotPose(slot: String, out: Pose): Boolean
    fun borrow(): Pose
    fun release(pose: Pose)
    fun instantiate(def: NodeDef): NodeRt
}

/**
 * 节点运行时。每个实体的图实例各有一棵；同一节点定义被引用多处时各自一份。
 *
 * 激活语义：上一帧没被求值的节点这一帧被求值，视为重新激活（剪辑从头、或按同步组继承相位）；
 * 淡出途中被重新选中不算重新激活，时间轴继续——与旧实现「掉头淡回、不重启」一致
 */
internal abstract class NodeRt(val def: NodeDef) {
    private var lastFrame = Long.MIN_VALUE

    /** 剪辑能否解析到。不可用的选项/状态被跳过，缺剪辑就穿透到下一优先级 */
    abstract fun available(ctx: EvalContext): Boolean

    fun evaluate(ctx: EvalContext, dt: Float, out: Pose): Boolean {
        if (lastFrame != ctx.frame - 1 && lastFrame != ctx.frame) activate(ctx)
        lastFrame = ctx.frame
        return doEvaluate(ctx, dt, out)
    }

    protected open fun activate(ctx: EvalContext) {}

    protected abstract fun doEvaluate(ctx: EvalContext, dt: Float, out: Pose): Boolean

    /** 主剪辑播放进度 0~1（循环剪辑按当前一圈） */
    open fun progress(): Float = 0f

    /** 主剪辑长度（秒） */
    open fun length(): Float = 0f

    /** 每秒推进的归一化相位（混合节点做相位锁定用；非剪辑节点为 0） */
    open fun phaseRate(ctx: EvalContext): Float = 0f

    /** 混合节点下发的锁定相位（只对剪辑节点有意义） */
    open fun lockPhase(phase: Float) {}

    open fun describe(): String = def.path
}

internal class EmptyRt : NodeRt(EmptyNodeDef) {
    override fun available(ctx: EvalContext) = false
    override fun doEvaluate(ctx: EvalContext, dt: Float, out: Pose) = false
    override fun describe() = "空"
}

internal class RefRt(def: RefNodeDef, private val target: NodeRt) : NodeRt(def) {
    override fun available(ctx: EvalContext) = target.available(ctx)
    override fun doEvaluate(ctx: EvalContext, dt: Float, out: Pose) = target.evaluate(ctx, dt, out)
    override fun progress() = target.progress()
    override fun length() = target.length()
    override fun phaseRate(ctx: EvalContext) = target.phaseRate(ctx)
    override fun lockPhase(phase: Float) = target.lockPhase(phase)
    override fun describe() = target.describe()
    fun inner(): NodeRt = target
}

internal class ClipRt(private val d: ClipNodeDef) : NodeRt(d) {
    var time = 0f
        private set
    private var clip: Clip? = null
    private var locked = -1f
    private var loops = true

    override fun available(ctx: EvalContext) = ctx.resolveClip(d.clip, d.library) != null

    override fun activate(ctx: EvalContext) {
        time = 0f
        val c = ctx.resolveClip(d.clip, d.library) ?: return
        clip = c
        // 同步组：换片时继承组里的相位（旧实现的 carryPhase），步态切换不顿挫
        val group = d.sync ?: return
        val phase = ctx.syncPhase(group) ?: return
        if (c.length > 0f) time = phase * c.length
    }

    override fun doEvaluate(ctx: EvalContext, dt: Float, out: Pose): Boolean {
        val c = ctx.resolveClip(d.clip, d.library) ?: return false
        val old = clip
        if (c !== old) {
            // 剪辑集换了（换武器）：按相位接到新剪辑上
            if (old != null && old.length > 0f && c.length > 0f) time = time / old.length * c.length
            clip = c
        }
        loops = (d.loop ?: c.loop ?: LoopMode.LOOP) == LoopMode.LOOP
        val env = ctx.graph.env
        val prev = time
        when {
            locked >= 0f -> {
                time = locked * c.length
                locked = -1f
            }
            c.animTimeUpdate != null -> {
                env.setQuery(MolangQueries.ANIM_TIME, time.toDouble())
                env.setQuery(MolangQueries.DELTA_TIME, dt.toDouble())
                time = c.animTimeUpdate.eval(env).toFloat()
            }
            else -> time += dt * (d.speed?.eval(env)?.toFloat() ?: 1f)
        }
        var wrapped = false
        if (loops && c.length > 0f) {
            if (time >= c.length || time < 0f) wrapped = true
            time = ((time % c.length) + c.length) % c.length
        } else {
            time = time.coerceIn(0f, c.length)
        }
        if (c.events.isNotEmpty() && time != prev) ctx.emitClipEvents(c, prev, time, wrapped)
        d.sync?.let { if (c.length > 0f) ctx.setSyncPhase(it, time / c.length) }
        PoseOps.sample(c, time, loops, env, out)
        return true
    }

    override fun progress(): Float {
        val c = clip ?: return 0f
        return if (c.length > 0f) (time / c.length).coerceIn(0f, 1f) else 1f
    }

    override fun length(): Float = clip?.length ?: 0f

    override fun phaseRate(ctx: EvalContext): Float {
        val c = ctx.resolveClip(d.clip, d.library) ?: return 0f
        if (c.length <= 0f) return 0f
        return (d.speed?.eval(ctx.graph.env)?.toFloat() ?: 1f) / c.length
    }

    override fun lockPhase(phase: Float) {
        locked = phase
    }

    override fun describe() = "${d.clip}@${"%.2f".format(time)}"
}

/**
 * 交叉淡化切换器：select 与状态机共用。保留正在淡出的旧节点（最多 4 个），
 * 从最旧到最新依次交叉淡化；切到 null 等于淡出到「不出姿态」，控制权交还给下层
 */
internal class Switcher {
    private class Entry(val node: NodeRt?, val duration: Float) {
        var elapsed = 0f
        val weight: Float get() = if (duration <= 0f) 1f else (elapsed / duration).coerceIn(0f, 1f)
    }

    private val entries = ArrayList<Entry>()

    val current: NodeRt? get() = entries.lastOrNull()?.node

    fun switchTo(node: NodeRt?, duration: Float) {
        // 同一节点不能在列表里出现两次（一帧会被推进两次）：去掉旧的那份
        if (node != null) entries.removeAll { it.node === node }
        entries += Entry(node, duration.coerceAtLeast(0f))
        if (duration <= 0f) {
            val last = entries.last()
            entries.clear()
            entries += last
        }
        while (entries.size > 4) entries.removeAt(0)
    }

    fun clear() = entries.clear()

    fun evaluate(ctx: EvalContext, dt: Float, out: Pose): Boolean {
        if (entries.isEmpty()) return false
        for (e in entries) e.elapsed = (e.elapsed + dt).coerceAtMost(e.duration)
        // 最新一个已完全淡入的条目之前的都可以丢了
        val lastFull = entries.indexOfLast { it.elapsed >= it.duration }
        if (lastFull > 0) repeat(lastFull) { entries.removeAt(0) }
        if (entries.size == 1) {
            val e = entries[0]
            return e.node?.evaluate(ctx, dt, out) ?: false
        }
        var acc = ctx.borrow()
        var produced = entries[0].node?.evaluate(ctx, dt, acc) ?: false
        for (i in 1 until entries.size) {
            val e = entries[i]
            val tmp = ctx.borrow()
            produced = (e.node?.evaluate(ctx, dt, tmp) ?: false) || produced
            val next = ctx.borrow()
            PoseOps.crossfade(acc, tmp, e.weight, next)
            ctx.release(acc)
            ctx.release(tmp)
            acc = next
        }
        PoseOps.copy(acc, out)
        ctx.release(acc)
        return produced
    }
}

internal class SelectRt(
    private val d: SelectNodeDef,
    private val options: List<NodeRt>
) : NodeRt(d) {
    private var current = UNSET
    private var since = 0.0
    private val switcher = Switcher()

    override fun available(ctx: EvalContext) = options.any { it.available(ctx) }

    private fun pick(ctx: EvalContext): Int {
        val env = ctx.graph.env
        for (i in options.indices) {
            val option = d.options[i]
            if (option.condition != null && !option.condition.evalBool(env)) continue
            if (!options[i].available(ctx)) continue
            return i
        }
        return NONE
    }

    override fun doEvaluate(ctx: EvalContext, dt: Float, out: Pose): Boolean {
        val target = pick(ctx)
        if (target != current) {
            val dwelling = current >= 0 && ctx.now - since < d.minTime && options[current].available(ctx)
            if (!dwelling) {
                val duration = when {
                    current == UNSET -> 0f
                    else -> (if (current >= 0) d.options[current].exit else null)
                        ?: (if (target >= 0) d.options[target].transition else null)
                        ?: d.transition
                }
                switcher.switchTo(if (target >= 0) options[target] else null, duration)
                current = target
                since = ctx.now
            }
        }
        return switcher.evaluate(ctx, dt, out)
    }

    val currentIndex: Int get() = current

    override fun progress() = switcher.current?.progress() ?: 0f
    override fun length() = switcher.current?.length() ?: 0f
    override fun describe() = if (current >= 0) "选项${current + 1}:" + options[current].describe() else "（无）"

    private companion object {
        const val UNSET = -2
        const val NONE = -1
    }
}

/** 混合节点的子节点相位锁定：子剪辑共享一个归一化相位，按权重平均推进（走跑混合不错步） */
internal abstract class BlendRt(def: NodeDef, protected val children: List<NodeRt>) : NodeRt(def) {
    protected var phase = 0f
    private val weights = FloatArray(children.size)

    override fun available(ctx: EvalContext) = children.any { it.available(ctx) }

    protected abstract fun computeWeights(ctx: EvalContext, weights: FloatArray)

    override fun doEvaluate(ctx: EvalContext, dt: Float, out: Pose): Boolean {
        java.util.Arrays.fill(weights, 0f)
        computeWeights(ctx, weights)
        var rate = 0f
        var total = 0f
        for (i in children.indices) {
            if (weights[i] <= 0f) continue
            rate += weights[i] * children[i].phaseRate(ctx)
            total += weights[i]
        }
        if (total <= 0f) return false
        phase = (((phase + dt * rate / total) % 1f) + 1f) % 1f
        var acc: Pose? = null
        var accWeight = 0f
        for (i in children.indices) {
            val w = weights[i]
            if (w <= 0f) continue
            val child = children[i]
            child.lockPhase(phase)
            val tmp = ctx.borrow()
            if (!child.evaluate(ctx, dt, tmp)) {
                ctx.release(tmp)
                continue
            }
            if (acc == null) {
                acc = tmp
                accWeight = w
            } else {
                accWeight += w
                val next = ctx.borrow()
                PoseOps.crossfade(acc, tmp, w / accWeight, next)
                ctx.release(acc)
                ctx.release(tmp)
                acc = next
            }
        }
        if (acc == null) return false
        PoseOps.copy(acc, out)
        ctx.release(acc)
        return true
    }

    override fun progress() = phase
    override fun length(): Float = children.maxOfOrNull { it.length() } ?: 0f
}

internal class Blend1DRt(private val d: Blend1DNodeDef, children: List<NodeRt>) : BlendRt(d, children) {
    override fun computeWeights(ctx: EvalContext, weights: FloatArray) {
        val avail = d.points.indices.filter { children[it].available(ctx) }
        if (avail.isEmpty()) return
        val x = d.by.eval(ctx.graph.env).toFloat()
        val first = avail.first()
        val last = avail.last()
        when {
            x <= d.points[first].at -> weights[first] = 1f
            x >= d.points[last].at -> weights[last] = 1f
            else -> for (k in 0 until avail.size - 1) {
                val a = avail[k]
                val b = avail[k + 1]
                val ax = d.points[a].at
                val bx = d.points[b].at
                if (x >= ax && x <= bx) {
                    val t = if (bx > ax) (x - ax) / (bx - ax) else 1f
                    weights[a] = 1f - t
                    weights[b] = t
                    break
                }
            }
        }
    }

    override fun describe() = "blend1d(" + d.points.joinToString { "${it.at}" } + ")"
}

internal class Blend2DRt(private val d: Blend2DNodeDef, children: List<NodeRt>) : BlendRt(d, children) {
    override fun computeWeights(ctx: EvalContext, weights: FloatArray) {
        val env = ctx.graph.env
        val x = d.x.eval(env).toFloat()
        val y = d.y.eval(env).toFloat()
        var sum = 0f
        for (i in d.points.indices) {
            if (!children[i].available(ctx)) continue
            val p = d.points[i]
            val dx = x - p.x
            val dy = y - p.y
            val dist = dx * dx + dy * dy
            if (dist < 1e-6f) {
                java.util.Arrays.fill(weights, 0f)
                weights[i] = 1f
                return
            }
            // 反距离平方加权
            weights[i] = 1f / dist
            sum += weights[i]
        }
        if (sum <= 0f) return
        for (i in weights.indices) weights[i] /= sum
        // 太小的权重不值得采样
        for (i in weights.indices) if (weights[i] < 0.02f) weights[i] = 0f
    }

    override fun describe() = "blend2d(${d.points.size} 点)"
}

internal class StateMachineRt(
    private val d: StateMachineNodeDef,
    private val ctxFactory: (NodeDef) -> NodeRt,
    initial: Map<String, NodeRt>
) : NodeRt(d) {
    private val nodes = HashMap(initial)
    var current: String? = null
        private set
    var stateTime = 0f
        private set
    private val switcher = Switcher()
    private val consumer = Triggers.Consumer()

    override fun available(ctx: EvalContext): Boolean = nodes[d.entry]?.available(ctx) ?: false

    private fun enter(ctx: EvalContext, name: String, duration: Float, restart: Boolean) {
        val env = ctx.graph.env
        current?.let { d.states[it]?.exit?.eval(env) }
        val state = d.states.getValue(name)
        val node = if (restart) ctxFactory(state.node).also { nodes[name] = it } else nodes.getValue(name)
        switcher.switchTo(node, duration)
        current = name
        stateTime = 0f
        state.enter?.eval(env)
    }

    override fun doEvaluate(ctx: EvalContext, dt: Float, out: Pose): Boolean {
        val env = ctx.graph.env
        if (current == null) enter(ctx, d.entry, 0f, false) else stateTime += dt
        val cur = current!!
        val curNode = nodes.getValue(cur)
        env.setQuery(MolangQueries.STATE_TIME, stateTime.toDouble())
        env.setQuery(MolangQueries.STATE_PROGRESS, curNode.progress().toDouble())
        val triggers = ctx.graph.triggers
        val curState = d.states.getValue(cur)
        for (t in d.transitions) {
            if (t.from.isNotEmpty() && cur !in t.from) continue
            if (t.to == cur && !t.allowSelf) continue
            if (!t.force && stateTime < curState.minTime) continue
            if (t.on != null && !triggers.pending(t.on, consumer, ctx.now)) continue
            if (t.after != null) {
                val need = if (t.after.unit == TimeSpec.Unit.PERCENT) t.after.value * curNode.length() else t.after.value
                if (stateTime < need) continue
            }
            if (t.condition != null && !t.condition.evalBool(env)) continue
            if (!nodes.getValue(t.to).available(ctx)) continue
            if (t.on != null) triggers.consume(t.on, consumer)
            ctx.graph.recordTransition(def.path, cur, t.to)
            enter(ctx, t.to, t.duration, t.to == cur)
            break
        }
        // 还没被任何转移用掉的触发器，过了缓冲期自然失效；这里不额外处理
        return switcher.evaluate(ctx, dt, out)
    }

    override fun progress() = current?.let { nodes[it]?.progress() } ?: 0f
    override fun length() = current?.let { nodes[it]?.length() } ?: 0f
    override fun describe() = "状态 $current（${"%.2f".format(stateTime)}s）" + (current?.let { " " + nodes[it]?.describe() } ?: "")
}

internal class SlotRt(private val d: SlotNodeDef, private val idle: NodeRt?) : NodeRt(d) {
    override fun available(ctx: EvalContext) = true

    override fun doEvaluate(ctx: EvalContext, dt: Float, out: Pose): Boolean {
        if (idle == null) return ctx.slotPose(d.slot, out)
        val action = ctx.borrow()
        val hasAction = ctx.slotPose(d.slot, action)
        val hasIdle = idle.evaluate(ctx, dt, out)
        if (hasAction) PoseOps.overlay(out, action, 1f, null)
        ctx.release(action)
        return hasIdle || hasAction
    }

    override fun describe() = "槽 ${d.slot}"
}

/** 节点树实例化 */
internal object NodeFactory {
    fun create(def: NodeDef, named: Map<String, NodeDef>): NodeRt = when (def) {
        is ClipNodeDef -> ClipRt(def)
        is Blend1DNodeDef -> Blend1DRt(def, def.points.map { create(it.node, named) })
        is Blend2DNodeDef -> Blend2DRt(def, def.points.map { create(it.node, named) })
        is SelectNodeDef -> SelectRt(def, def.options.map { create(it.node, named) })
        is StateMachineNodeDef -> StateMachineRt(
            def,
            { create(it, named) },
            def.states.mapValues { create(it.value.node, named) }
        )
        is SlotNodeDef -> SlotRt(def, def.idle?.let { create(it, named) })
        is RefNodeDef -> {
            val target = named[def.name]
            if (target == null) EmptyRt() else RefRt(def, create(target, named))
        }
        is EmptyNodeDef -> EmptyRt()
    }

    /** 层根节点往下穿过引用，取状态机（q.in_state 用） */
    fun stateMachineOf(node: NodeRt): StateMachineRt? = when (node) {
        is StateMachineRt -> node
        is RefRt -> stateMachineOf(node.inner())
        else -> null
    }
}
