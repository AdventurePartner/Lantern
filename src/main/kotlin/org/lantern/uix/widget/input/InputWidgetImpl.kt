package org.lantern.uix.widget.input

import net.minecraft.client.gui.GuiGraphics
import org.lantern.uix.event.EventType
import org.lantern.uix.event.KeyPressEvent
import org.lantern.uix.event.MouseEvent
import org.lantern.uix.event.UiEvents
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

    override val events: List<EventType<*>>
        get() = EVENTS

    /** 先获得焦点再跑挂上来的 click 处理器（界面脚本等），最后拦下这次点击 */
    override fun dispatchClick(event: MouseEvent) {
        FocusManager.focus(this)
        super.dispatchClick(event)
        event.consume()
    }

    fun dispatchSubmit() = emit(SUBMIT, value)

    private fun changed() = emit(INPUT, value)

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

    companion object {
        /** 玩家每次输入或删除字符后，载荷是新的内容 */
        val INPUT = EventType<String>("input")

        /** 玩家按回车：失去焦点之后、执行 `on-change` 之前 */
        val SUBMIT = EventType<String>("submit")

        /** 获得焦点（点击、脚本 focus()） */
        val FOCUS = EventType<Unit>("focus")

        /** 失去焦点（点别处、ESC、回车、脚本 blur()、界面关闭） */
        val BLUR = EventType<Unit>("blur")

        /** 聚焦时按键，先于默认编辑；consume 后不做默认处理（含 ESC 失焦、回车提交）。按住会重复触发 */
        val KEY_DOWN = EventType<KeyPressEvent>("keydown")

        private val EVENTS: List<EventType<*>> = UiEvents.BASE + listOf(INPUT, SUBMIT, FOCUS, BLUR, KEY_DOWN)
    }
}
