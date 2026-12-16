package org.lantern.uix.widget.entity

import net.minecraft.client.gui.GuiGraphics
import net.minecraft.util.Mth
import org.lantern.uix.event.MouseEvent
import org.lantern.uix.widget.BaseWidget

/**
 * 纸娃娃：在界面里画一个实体（玩家自己、准星目标或按 UUID / 玩家名指定）。
 * 实体的查找在 [DollEntities]，绘制在 EntityDollRenderer。
 */
class EntityWidgetImpl : BaseWidget() {

    override val widgetType: String = "entity"

    /** `entity` 键原文；含 `%变量%` 时由变量刷新改写 */
    var source: String = DollTarget.SELF
        set(value) {
            field = value
            target = DollTarget.parse(value)
        }

    var target: DollTarget = DollTarget.Self
        private set

    var rotate: DollRotation = DollRotation.MOUSE

    /** 身体朝向（度）：0 正面朝屏幕，正值往屏幕右侧转 */
    var yaw: Float = 0f

    /** 整体俯仰（度）：正值从上往下看 */
    var pitch: Float = 0f

    /** 自动适配框之后再乘的倍率 */
    var scale: Float = 1f

    override fun render(arg: GuiGraphics, i: Int, j: Int, f: Float) {
        // Rendering handled by EntityDollRenderer via the canvas system
    }

    override fun dispatchPointerDown(event: MouseEvent) {
        super.dispatchPointerDown(event)
        // 拖动旋转：左键按下就捕获鼠标，之后的拖动都转给这个组件
        if (rotate == DollRotation.DRAG && event.button == 0) event.consume()
    }

    override fun dispatchPointerDrag(event: MouseEvent) {
        super.dispatchPointerDrag(event)
        if (rotate != DollRotation.DRAG || event.consumed) return
        yaw = Mth.wrapDegrees(yaw + event.deltaX * DRAG_DEGREES_PER_PIXEL)
        pitch = (pitch + event.deltaY * DRAG_DEGREES_PER_PIXEL).coerceIn(-MAX_DRAG_PITCH, MAX_DRAG_PITCH)
    }

    companion object {
        const val DEFAULT_WIDTH = 50
        const val DEFAULT_HEIGHT = 70

        private const val DRAG_DEGREES_PER_PIXEL = 1.5f
        const val MAX_DRAG_PITCH = 45f
    }
}
