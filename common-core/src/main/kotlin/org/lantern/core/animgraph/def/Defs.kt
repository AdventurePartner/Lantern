package org.lantern.core.animgraph.def

import com.google.gson.JsonObject
import org.lantern.core.animgraph.clip.LoopMode
import org.lantern.core.animgraph.molang.MolangExpr

/*
 * 动画定义模型。服务端从 yml 解析校验、展开 extends 后整份下发，客户端按同一套解析器构建运行时。
 * 表达式在解析时就编译成 MolangExpr：服务端借此做校验，客户端直接拿去求值
 */

/** 时间点/时长：秒、刻（`12t`）或剪辑进度百分比（`70%`） */
class TimeSpec(val value: Float, val unit: Unit) {
    enum class Unit { SECONDS, PERCENT }

    /** 换算成秒；百分比按 [length] 计算 */
    fun seconds(length: Float): Float = if (unit == Unit.PERCENT) value * length else value

    override fun toString(): String = if (unit == Unit.PERCENT) "${value * 100}%" else "${value}s"

    companion object {
        val ZERO = TimeSpec(0f, Unit.SECONDS)
        val END = TimeSpec(1f, Unit.PERCENT)
    }
}

// ---------------------------------------------------------------- 骨架

class RigDef(
    val id: String,
    /** 逻辑名 -> 模型骨骼名（都小写）。遮罩与外观部位映射按逻辑名写 */
    val aliases: Map<String, String>,
    val masks: Map<String, MaskDef>
)

sealed class MaskDef {
    /** 骨骼（逻辑名或实际名，小写）-> 权重 */
    class Bones(val weights: Map<String, Float>) : MaskDef()

    /** 另一个遮罩的补集：权重 = 1 - 该遮罩的权重 */
    class RestOf(val of: String) : MaskDef()
}

// ---------------------------------------------------------------- 参数

enum class ParamType { NUMBER, BOOL, ENUM }

class ParamDef(
    val name: String,
    val type: ParamType,
    /** 枚举取值（type = ENUM） */
    val values: List<String>,
    /** 默认值：数字/布尔为数值，枚举为取值字符串 */
    val defaultNumber: Double,
    val defaultString: String?,
    /** 派生参数的表达式；为 null 表示由服务端下发 */
    val expr: MolangExpr?,
    /** 平滑秒数（一阶低通，0 = 不平滑）；上升与下降可以分开 */
    val dampUp: Float,
    val dampDown: Float,
    /** 去抖：表达式持续为真这么久才变 1、持续为假这么久才变 0（与 damp 二选一） */
    val delayOn: Float,
    val delayOff: Float
) {
    val derived: Boolean get() = expr != null
}

// ---------------------------------------------------------------- 节点

sealed class NodeDef {
    /** 由哪一行配置生成，报错和调试叠层用 */
    var path: String = ""
}

class ClipNodeDef(
    /** `@键`（经剪辑集解析）或剪辑原名 */
    val clip: String,
    /** 只对原名有效：指定剪辑所在的库；null = 当前剪辑集的库 */
    val library: String?,
    val speed: MolangExpr?,
    /** null = 跟随剪辑文件自己的 loop 字段，再没有就是 LOOP */
    val loop: LoopMode?,
    /** 同步组：组内剪辑换片时继承相位 */
    val sync: String?
) : NodeDef()

class BlendPoint(val at: Float, val node: NodeDef)

class Blend1DNodeDef(val by: MolangExpr, val points: List<BlendPoint>) : NodeDef()

class BlendPoint2D(val x: Float, val y: Float, val node: NodeDef)

class Blend2DNodeDef(val x: MolangExpr, val y: MolangExpr, val points: List<BlendPoint2D>) : NodeDef()

/**
 * @param transition 切到这个选项的过渡秒数（null = 用 select 的）
 * @param exit 从这个选项切走的过渡秒数（优先于目标的 transition；跌落这类定格姿态要零过渡退出）
 */
class SelectOption(val condition: MolangExpr?, val node: NodeDef, val transition: Float?, val exit: Float?)

class SelectNodeDef(
    val options: List<SelectOption>,
    val transition: Float,
    /** 选中后至少保持这么久才允许换（防边界抖动） */
    val minTime: Float
) : NodeDef()

class StateDef(
    val name: String,
    val node: NodeDef,
    val enter: MolangExpr?,
    val exit: MolangExpr?,
    val tags: Set<String>,
    val minTime: Float
)

class TransitionDef(
    /** 空 = 任意状态 */
    val from: Set<String>,
    val to: String,
    val condition: MolangExpr?,
    /** 需要的触发器（配置里写 trigger）；转移发生时被消费 */
    val on: String?,
    /** 所在状态播到这个时间点之后才允许 */
    val after: TimeSpec?,
    val duration: Float,
    val priority: Int,
    /** 允许 from 等于 to（重新进入，时间轴从头） */
    val allowSelf: Boolean,
    /** 无视所在状态的 min-time */
    val force: Boolean
)

class StateMachineNodeDef(
    val states: Map<String, StateDef>,
    val entry: String,
    /** 已按优先级降序、同级按声明顺序排好 */
    val transitions: List<TransitionDef>
) : NodeDef()

/** 动作槽：动作在这里播；空闲时播 [idle]，没有则不出姿态（透出下层） */
class SlotNodeDef(val slot: String, val idle: NodeDef?) : NodeDef()

/** 引用图里 nodes 下的具名节点（每处引用各自一份运行状态） */
class RefNodeDef(val name: String) : NodeDef()

/** 不出姿态 */
object EmptyNodeDef : NodeDef()

// ---------------------------------------------------------------- 层与图

enum class BlendMode { OVERRIDE, ADDITIVE }

/** 某个遮罩区域在本层的三通道权重（旋转/位移/缩放），可写表达式 */
class ChannelWeights(val rot: MolangExpr, val pos: MolangExpr, val scale: MolangExpr)

class LayerDef(
    val name: String,
    val node: NodeDef,
    val blend: BlendMode,
    /** 区域名（骨架遮罩名）-> 权重；null = 全身满权重 */
    val mask: Map<String, ChannelWeights>?,
    val weight: MolangExpr?
)

class ClipSetDef(
    val name: String,
    /** 动画库路径（相对 assets/lantern/，可带命名空间） */
    val library: String?,
    /** 键 -> 剪辑名 */
    val clips: Map<String, String>,
    /** 父剪辑集：本集没有的键到父集找 */
    val parent: String?
)

class ClipSetRule(val condition: MolangExpr?, val use: String)

class GraphDef(
    val id: String,
    val rig: String?,
    val clipsets: Map<String, ClipSetDef>,
    /** 从上往下第一个满足的剪辑集生效；没有规则时用 default */
    val clipsetRules: List<ClipSetRule>,
    val params: Map<String, ParamDef>,
    val nodes: Map<String, NodeDef>,
    val layers: List<LayerDef>,
    /** 这张图的宿主能做的动作 */
    val actions: List<String>
) {
    /** 动作槽名 -> 所在层名 */
    val slots: Map<String, String> by lazy {
        val out = LinkedHashMap<String, String>()
        fun walk(node: NodeDef, layer: String, seen: MutableSet<String>) {
            when (node) {
                is SlotNodeDef -> {
                    out.putIfAbsent(node.slot, layer)
                    node.idle?.let { walk(it, layer, seen) }
                }
                is Blend1DNodeDef -> node.points.forEach { walk(it.node, layer, seen) }
                is Blend2DNodeDef -> node.points.forEach { walk(it.node, layer, seen) }
                is SelectNodeDef -> node.options.forEach { walk(it.node, layer, seen) }
                is StateMachineNodeDef -> node.states.values.forEach { walk(it.node, layer, seen) }
                is RefNodeDef -> if (seen.add(node.name)) nodes[node.name]?.let { walk(it, layer, seen) }
                else -> {}
            }
        }
        for (layer in layers) walk(layer.node, layer.name, HashSet())
        out
    }
}

// ---------------------------------------------------------------- 动作

/** 谁有权发起动作 */
enum class Authority {
    /** 发起者客户端先播，服务端校验后转播；被拒则回滚 */
    PREDICTED,

    /** 发起者请求，服务端放行后对所有人（含发起者）播 */
    CONFIRMED,

    /** 只能由服务端发起（API、MythicMobs、服务端事件） */
    SERVER,

    /** 纯表现：每个客户端按自己看到的触发各自播放，服务端不参与 */
    LOCAL
}

/** 动作的触发方式 */
class TriggerDef(
    /** 按键写法同 keys.yml，如 left_alt、ctrl+q；null = 不由按键触发 */
    val key: String?,
    /** 触发器名（attack/use/hurt/heal/spawn/death/jump/land 或自定义）；null = 只由服务端/按键发起 */
    val event: String?
)

class Range(val from: TimeSpec, val to: TimeSpec)

class MotionDef(
    /** 位移距离（格），方向取发起时的移动输入方向（没有输入取朝向） */
    val distance: Float,
    /** 位移持续秒数；0 = 剪辑长度 */
    val duration: Float,
    /** linear / ease_out / ease_in / ease_in_out */
    val curve: String,
    /** 起跳垂直速度（格/秒） */
    val vertical: Float
)

/** 玩法窗口：只在服务端时间线上生效 */
class WindowsDef(
    val invulnerable: List<Range>,
    val suppressAttack: List<Range>,
    /** 输入锁：move / jump / sneak / turn / attack / use -> 区间 */
    val locks: Map<String, List<Range>>
) {
    val isEmpty: Boolean get() = invulnerable.isEmpty() && suppressAttack.isEmpty() && locks.isEmpty()

    companion object {
        val NONE = WindowsDef(emptyList(), emptyList(), emptyMap())
    }
}

class EventDef(
    val at: TimeSpec,
    val kind: Kind,
    /** 原始配置（音效 id、粒子参数、相机参数、服务端指令等），由执行方按 kind 解读 */
    val data: JsonObject,
    /** SCRIPT 事件的表达式 */
    val script: MolangExpr?
) {
    enum class Kind {
        /** 客户端：音效 */
        SOUND,

        /** 客户端：粒子 */
        PARTICLE,

        /** 客户端：相机（只作用于发起者本人，或配了 radius 时作用于范围内玩家） */
        CAMERA,

        /** 客户端：molang 脚本（改 v.*） */
        SCRIPT,

        /** 服务端：mm-skill / command / sound / damage 等，由服务端时间线执行 */
        SERVER
    }

    val clientSide: Boolean get() = kind != Kind.SERVER
}

/** 剪辑引用：固定一段，或按发起时的方向选 */
class ClipRef(
    val clip: String?,
    /** 方向名（forward/backward/left/right/forward_left/.../none）-> 剪辑 */
    val byDirection: Map<String, String>
) {
    fun resolve(direction: String): String? {
        if (clip != null) return clip
        if (byDirection.isEmpty()) return null
        val fallback = when (direction) {
            "forward_left", "forward_right" -> "forward"
            "backward_left", "backward_right" -> "backward"
            else -> "none"
        }
        return byDirection[direction] ?: byDirection[fallback] ?: byDirection["none"] ?: byDirection["forward"]
            ?: byDirection.values.first()
    }
}

class StepDef(
    val clip: ClipRef,
    /** 播到这里之后可以接下一段 / 分支；null = 播完才能接 */
    val cancel: TimeSpec?,
    val blendIn: Float,
    val blendOut: Float,
    val speed: Float,
    val loop: Boolean,
    val events: List<EventDef>,
    val windows: WindowsDef,
    val motion: MotionDef?,
    /** 可取消窗口内收到该触发器（或按键动作 id）就转去另一个动作 */
    val branch: Map<String, String>
)

class ActionDef(
    val id: String,
    val trigger: TriggerDef,
    val authority: Authority,
    val cooldown: Float,
    /** 发起条件（客户端求值） */
    val condition: MolangExpr?,
    val slot: String,
    val priority: Int,
    /** 剪辑原名所在的库；null = 宿主当前剪辑集的库 */
    val library: String?,
    val steps: List<StepDef>,
    /** 连招输入窗口：上一段可取消之后这么久没有接上就回到第一段 */
    val window: Float,
    val suppressVanillaAttack: Boolean,
    /** 播完后：null / "kill"（服务端处死宿主）/ 另一个动作 id */
    val onFinish: String?,
    /** 服务端计时用的长度提示（秒）；null = 等客户端回报剪辑长度 */
    val length: Float?,
    /** 可被同优先级动作打断 */
    val interruptible: Boolean,
    /** 独占：播放期间其它槽里优先级更低的动作不能开始，起播时把它们停掉（翻滚时不该还在挥刀） */
    val exclusive: Boolean
)

// ---------------------------------------------------------------- 整体

class AnimDefs(
    val rigs: Map<String, RigDef>,
    val graphs: Map<String, GraphDef>,
    val actions: Map<String, ActionDef>,
    /** 全局服务端参数（params.yml），所有图都能用 v.名字 读 */
    val params: Map<String, ParamDef>
) {
    companion object {
        val EMPTY = AnimDefs(emptyMap(), emptyMap(), emptyMap(), emptyMap())
    }
}
