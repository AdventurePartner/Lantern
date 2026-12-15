package org.lantern.uix.widget.input

import net.minecraft.client.gui.GuiGraphics
import org.lantern.uix.event.MouseEvent
import org.lantern.uix.input.FocusManager
import org.lantern.uix.widget.BaseWidget

class InputWidgetImpl(
    var value: String = "",
    var placeholder: String = "",
    var maxLength: Int = 256,
    var onChange: String = "",
    /** 显示成 `*`（密码框）；脚本可切换，[value] 始终是真实内容 */
    var password: Boolean = false
) : BaseWidget() {

    override val widgetType: String = "input"

    var focused: Boolean = false
    var cursorPos: Int = 0
    var viewStart: Int = 0

    private val inputHandlers = mutableListOf<(String) -> Unit>()
    private val submitHandlers = mutableListOf<(String) -> Unit>()

    /** 先获得焦点再跑挂上来的 click 处理器（界面脚本等），最后拦下这次点击 */
    override fun dispatchClick(event: MouseEvent) {
        FocusManager.focus(this)
        super.dispatchClick(event)
        event.consume()
    }

    /** 玩家每次输入或删除字符后，参数为新的内容。 */
    fun onInput(handler: (String) -> Unit) {
        inputHandlers.add(handler)
    }

    /** 玩家按回车，在执行 `on-change` 之前。 */
    fun onSubmit(handler: (String) -> Unit) {
        submitHandlers.add(handler)
    }

    fun dispatchSubmit() {
        val current = value
        submitHandlers.forEach { it(current) }
    }

    private fun changed() {
        val current = value
        inputHandlers.forEach { it(current) }
    }

    fun insertChar(c: Char) {
        if (value.length >= maxLength) return
        value = value.substring(0, cursorPos) + c + value.substring(cursorPos)
        cursorPos++
        changed()
    }

    fun backspace() {
        if (cursorPos > 0) {
            value = value.substring(0, cursorPos - 1) + value.substring(cursorPos)
            cursorPos--
            changed()
        }
    }

    fun deleteForward() {
        if (cursorPos < value.length) {
            value = value.substring(0, cursorPos) + value.substring(cursorPos + 1)
            changed()
        }
    }

    fun moveCursorLeft() { if (cursorPos > 0) cursorPos-- }
    fun moveCursorRight() { if (cursorPos < value.length) cursorPos++ }
    fun moveCursorHome() { cursorPos = 0 }
    fun moveCursorEnd() { cursorPos = value.length }

    override fun render(arg: GuiGraphics, i: Int, j: Int, f: Float) {
        super.render(arg, i, j, f)
    }
}
