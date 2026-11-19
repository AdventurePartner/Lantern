package org.lantern.uix.widget.input

import net.minecraft.client.gui.GuiGraphics
import org.lantern.uix.input.FocusManager
import org.lantern.uix.widget.BaseWidget

class InputWidgetImpl(
    var value: String = "",
    var placeholder: String = "",
    var maxLength: Int = 256,
    var onChange: String = ""
) : BaseWidget() {

    override val widgetType: String = "input"

    var focused: Boolean = false
    var cursorPos: Int = 0
    var viewStart: Int = 0

    private val inputHandlers = mutableListOf<(String) -> Unit>()
    private val submitHandlers = mutableListOf<(String) -> Unit>()

    init {
        onClick { event ->
            FocusManager.focus(this)
            event.consume()
        }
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
