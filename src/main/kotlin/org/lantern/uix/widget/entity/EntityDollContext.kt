package org.lantern.uix.widget.entity

import net.minecraft.world.entity.Entity

/** 纸娃娃这一帧的摆法（度）：[bodyRot] 同原版 yBodyRot（180 = 正面朝屏幕），头相对身体转 [headYaw]、抬 [headPitch]，整体绕水平轴转 [tilt]。 */
data class DollPose(val bodyRot: Float, val headYaw: Float, val headPitch: Float, val tilt: Float)

/**
 * 纸娃娃绘制期间的全局标记，给挂在实体渲染上的代码区分「画进界面」与「画进世界」。
 * 只在渲染线程上读写。
 */
object EntityDollContext {

    /**
     * 正在画纸娃娃（1.20.1 / 1.21.1：整个绘制期间；1.21.10 / 1.21.11：提取渲染状态期间）。
     * 名牌不画，实体模型的载体绑定不平移（否则模型会被挪出框）
     */
    @JvmStatic
    var drawing: Boolean = false
        private set

    /** 1.20.1 / 1.21.1 画的时候临时改写了实体朝向，动画图采样要读改写前的值 */
    class RealRotations(val entity: Entity, val bodyYaw: Float, val headYaw: Float, val pitch: Float)

    private var real: RealRotations? = null

    fun realRotations(entity: Entity): RealRotations? = real?.takeIf { it.entity === entity }

    inline fun <T> during(real: RealRotations? = null, block: () -> T): T {
        begin(real)
        try {
            return block()
        } finally {
            end()
        }
    }

    @PublishedApi
    internal fun begin(real: RealRotations?) {
        drawing = true
        this.real = real
    }

    @PublishedApi
    internal fun end() {
        drawing = false
        real = null
    }
}
