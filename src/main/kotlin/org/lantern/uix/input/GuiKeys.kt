package org.lantern.uix.input

import org.lantern.uix.event.MouseEvent
import org.lantern.uix.layout.LayoutCache
import org.lantern.uix.layout.LayoutOverrides
import org.lantern.uix.script.ScriptRuntime
import org.lantern.uix.style.Display
import org.lantern.uix.widget.IWidget
import org.lantern.uix.widget.button.ButtonWidgetImpl
import org.lantern.uix.widget.tabs.TabsWidgetImpl
import org.lwjgl.glfw.GLFW

/**
 * gui 界面的按键：先交给界面脚本的 `keydown`，没被 consume 再找写了这个 `key` 的按钮当作点击；
 * 松开时给界面脚本发 `keyup`（只发按下时交给了界面的键）。
 * 有输入框聚焦时不处理（数字、字母要打进输入框）。四份 GuiCanvas 在 keyPressed / keyReleased 里转发。
 */
object GuiKeys {

    /**
     * 按住不放时原版会反复调 keyPressed：只在第一次按下时触发。值为上次收到该键的时间，
     * 超过 [REPEAT_WINDOW_MS] 没再收到就当作新的按下（松开事件丢了也不会卡住）。
     */
    private val held = HashMap<Int, Long>()

    /** 首次按下时被处理掉的键：重复事件也吞掉，不漏给原版 */
    private val consumedHeld = HashSet<Int>()

    /** 按下时交给了界面（当时没有输入框在输入）的键：松开时给界面脚本发 keyup，keydown / keyup 成对 */
    private val screenHeld = HashSet<Int>()

    private const val REPEAT_WINDOW_MS = 1000L

    /** 返回 true 表示这个键被界面处理掉了 */
    fun press(screenId: String, root: IWidget, keyCode: Int, modifiers: Int): Boolean {
        val now = System.currentTimeMillis()
        val last = held.put(keyCode, now)
        if (last != null && now - last < REPEAT_WINDOW_MS) return keyCode in consumedHeld
        consumedHeld.remove(keyCode)
        if (FocusManager.focused != null) return false
        screenHeld.add(keyCode)
        val consumed = ScriptRuntime.onGuiKey(screenId, root, keyCode, modifiers) ||
            clickButton(root, keyCode, modifiers) ||
            switchTab(root, keyCode, modifiers)
        if (consumed) consumedHeld.add(keyCode)
        return consumed
    }

    fun release(screenId: String, root: IWidget, keyCode: Int, modifiers: Int) {
        held.remove(keyCode)
        consumedHeld.remove(keyCode)
        if (screenHeld.remove(keyCode)) ScriptRuntime.onGuiKeyUp(screenId, root, keyCode, modifiers)
    }

    /** 界面打开、关闭时清掉按住状态 */
    fun reset() {
        held.clear()
        consumedHeld.clear()
        screenHeld.clear()
    }

    /**
     * 匹配的按钮里取修饰键要求最多的（同时写了 "s" 与 "ctrl+s" 时 Ctrl+S 只触发后者），同样多时取先写的。
     * 隐藏的按钮（自身或祖先 `visible: false` / `display: none`）不触发。
     */
    private fun clickButton(root: IWidget, keyCode: Int, modifiers: Int): Boolean {
        var best: ButtonWidgetImpl? = null
        var bestMods = -1
        fun visit(widget: IWidget) {
            if (Display.isHidden(widget)) return
            if (widget is ButtonWidgetImpl) {
                val key = widget.key
                if (key != null && key.matches(keyCode, modifiers)) {
                    val mods = Integer.bitCount(key.requiredMods)
                    if (mods > bestMods) {
                        best = widget
                        bestMods = mods
                    }
                }
            }
            widget.getChildren().forEach { if (it is IWidget) visit(it) }
        }
        visit(root)
        val button = best ?: return false
        val rect = LayoutCache.findRect(button)
        // 与鼠标点击走同一条路：先跑脚本的 click 处理器，没被 consume 再执行 action
        button.dispatchClick(MouseEvent(x = (rect?.width ?: 0) / 2, y = (rect?.height ?: 0) / 2, target = button))
        return true
    }

    /**
     * 方向键切换选项卡：标签栏横排用 ←/→，竖排用 ↑/↓，Home / End 到首尾（跳过禁用的，到头循环）。
     * 作用于本界面最近一次点过的 tabs，还没点过时取第一个可见的；带 Ctrl / Alt / Shift 时不处理。
     */
    private fun switchTab(root: IWidget, keyCode: Int, modifiers: Int): Boolean {
        if (modifiers and (GLFW.GLFW_MOD_CONTROL or GLFW.GLFW_MOD_ALT or GLFW.GLFW_MOD_SHIFT or GLFW.GLFW_MOD_SUPER) != 0) return false
        val tabs = activeTabs(root) ?: return false
        val vertical = tabs.list.vertical
        // 已经在头尾、只有一个可选时也算处理掉，不漏给原版的焦点切换
        when (keyCode) {
            GLFW.GLFW_KEY_HOME -> tabs.selectEdge(last = false)
            GLFW.GLFW_KEY_END -> tabs.selectEdge(last = true)
            if (vertical) GLFW.GLFW_KEY_UP else GLFW.GLFW_KEY_LEFT -> tabs.move(-1)
            if (vertical) GLFW.GLFW_KEY_DOWN else GLFW.GLFW_KEY_RIGHT -> tabs.move(1)
            else -> return false
        }
        return true
    }

    private fun activeTabs(root: IWidget): TabsWidgetImpl? {
        TabsWidgetImpl.lastUsed?.get()?.let { last ->
            if (LayoutOverrides.rootOf(last) === root && isShown(last)) return last
        }
        fun visit(widget: IWidget): TabsWidgetImpl? {
            if (Display.isHidden(widget)) return null
            if (widget is TabsWidgetImpl) return widget
            widget.getChildren().forEach { child -> if (child is IWidget) visit(child)?.let { return it } }
            return null
        }
        return visit(root)
    }

    /** 自身与祖先都没隐藏 */
    private fun isShown(widget: IWidget): Boolean {
        var current: IWidget? = widget
        while (current != null) {
            if (Display.isHidden(current)) return false
            current = current.parent as? IWidget
        }
        return true
    }
}
