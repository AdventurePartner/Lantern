package org.lantern.core.animgraph.pose

/**
 * 姿态：骨骼名（小写）-> 13 个浮点。
 *
 * 布局：[0..2] 旋转、[3..5] 位移、[6..8] 缩放，都是**预乘**值（值 × 覆盖度）；
 * [9] [10] [11] 分别是旋转、位移、缩放三个通道的覆盖度 0~1；[12] 是「被动过」位掩码（叠加层用）。
 *
 * 覆盖度表示「这个通道有多少由动画决定，其余回落静态值」。层的淡入淡出、换片交叉淡化、
 * 切到空节点全部统一成覆盖度变化：淡出的层不再把骨骼往 0 拉，而是把控制权交还给下层。
 * 最终输出时按 值 + 静止值 × (1 - 覆盖度) 还原（旋转/位移静止值 0，缩放 1）
 */
class Pose {
    val bones: HashMap<String, FloatArray> = HashMap()

    val isEmpty: Boolean get() = bones.isEmpty()

    fun entry(bone: String): FloatArray = bones.getOrPut(bone) { FloatArray(SIZE) }

    fun clear() = bones.clear()

    companion object {
        const val SIZE = 13
        const val ROT = 0
        const val POS = 3
        const val SCALE = 6
        const val COVERAGE = 9
        const val TOUCHED = 12

        /** 通道序号：0 旋转、1 位移、2 缩放 */
        const val CHANNELS = 3

        @JvmField val EMPTY = Pose()

        fun restOf(channel: Int): Float = if (channel == 2) 1f else 0f
    }
}

/** 每骨每通道的权重来源（层遮罩）；null 遮罩 = 全部 1 */
fun interface BoneWeights {
    fun weight(bone: String, channel: Int): Float

    companion object {
        @JvmField val ALL = BoneWeights { _, _ -> 1f }
    }
}
