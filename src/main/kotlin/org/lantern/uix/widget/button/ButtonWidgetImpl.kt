package org.lantern.uix.widget.button

import net.minecraft.client.gui.GuiGraphics
import org.lantern.internal.action.UiActionHandler
import org.lantern.internal.util.KeySpec
import org.lantern.uix.event.MouseEvent
import org.lantern.uix.widget.BaseWidget
import org.lantern.uix.widget.ITextHolder

class ButtonWidgetImpl(
    override var text: String = "",
    var action: String = ""
) : BaseWidget(), ITextHolder {

    override val widgetType: String = "button"

    /** gui 里按这个键等于点击本按钮（没有输入框聚焦时） */
    var key: KeySpec? = null

    /** 先跑挂上来的 click 处理器（界面脚本等），它们 consume 了事件就不再执行 [action]。 */
    override fun dispatchClick(event: MouseEvent) {
        super.dispatchClick(event)
        if (event.consumed || action.isBlank()) return
        UiActionHandler.execute(action, this)
        event.consume()
    }

    override fun render(arg: GuiGraphics, i: Int, j: Int, f: Float) {
        super.render(arg, i, j, f)
    }
}
