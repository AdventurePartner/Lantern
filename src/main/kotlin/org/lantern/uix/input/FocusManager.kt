package org.lantern.uix.input

import org.lantern.internal.action.UiActionHandler
import org.lantern.uix.event.KeyPressEvent
import org.lantern.uix.layout.WidgetGeometry
import org.lantern.uix.widget.input.InputWidgetImpl
import org.lwjgl.glfw.GLFW

/** 输入框焦点：同一时间最多一个。焦点真的换了才发 blur / focus（先旧后新）。 */
object FocusManager {

    private var current: InputWidgetImpl? = null

    val focused: InputWidgetImpl? get() = current

    fun focus(widget: InputWidgetImpl) {
        if (current === widget) {
            widget.moveCursorEnd()
            return
        }
        blur()
        current = widget
        widget.focused = true
        widget.moveCursorEnd()
        widget.emit(InputWidgetImpl.FOCUS, Unit)
    }

    fun blur() {
        val widget = current ?: return
        current = null
        widget.focused = false
        widget.emit(InputWidgetImpl.BLUR, Unit)
    }

    /** 界面里按下左键：没点在聚焦中的输入框上才失焦（点在它上面只移光标，不发 blur / focus） */
    fun blurIfOutside(mouseX: Int, mouseY: Int) {
        val widget = current ?: return
        val box = WidgetGeometry.box(widget)
        val x = WidgetGeometry.absoluteX(widget)
        val y = WidgetGeometry.absoluteY(widget)
        if (mouseX in x until x + box.width && mouseY in y until y + box.height) return
        blur()
    }

    fun handleChar(c: Char): Boolean {
        val w = current ?: return false
        w.insertChar(c)
        return true
    }

    /** 先交给输入框的 keydown 处理器，没被 consume 再做默认编辑；返回 true 表示这个键被输入框接走了 */
    fun handleKey(keyCode: Int, modifiers: Int): Boolean {
        val w = current ?: return false
        val event = KeyPressEvent(keyCode, modifiers)
        w.emit(InputWidgetImpl.KEY_DOWN, event)
        if (event.consumed) return true
        // 处理器可能已经让它失焦（blur()、删组件、关界面）
        if (current !== w) return true
        return when (keyCode) {
            GLFW.GLFW_KEY_BACKSPACE                       -> { w.backspace(); true }
            GLFW.GLFW_KEY_DELETE                          -> { w.deleteForward(); true }
            GLFW.GLFW_KEY_LEFT                            -> { w.moveCursorLeft(); true }
            GLFW.GLFW_KEY_RIGHT                           -> { w.moveCursorRight(); true }
            GLFW.GLFW_KEY_HOME                            -> { w.moveCursorHome(); true }
            GLFW.GLFW_KEY_END                             -> { w.moveCursorEnd(); true }
            GLFW.GLFW_KEY_ESCAPE                          -> { blur(); true }
            GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> {
                val action = w.onChange
                blur()
                w.dispatchSubmit()
                if (action.isNotBlank()) UiActionHandler.execute(action, w)
                true
            }
            else -> false
        }
    }
}
