package org.lantern.uix.event

import org.lantern.uix.IComponent

/**
 * [x]/[y] 相对收到事件的组件区域左上角；拖动事件的 [deltaX]/[deltaY] 是距上一次拖动（或按下）的位移。
 * [target] 是最初命中的组件（冒泡到父组件时仍指向它）；滚轮的 [scrollX]/[scrollY] 向上（向左）为正，一格为 1。
 */
data class MouseEvent(
    val x: Int,
    val y: Int,
    val button: Int = 0,
    override var consumed: Boolean = false,
    val deltaX: Int = 0,
    val deltaY: Int = 0,
    val target: IComponent? = null,
    val scrollX: Double = 0.0,
    val scrollY: Double = 0.0
) : Consumable {
    override fun consume() { consumed = true }
}

/** 键盘按下：[keyCode] 是 GLFW 键码，[modifiers] 是 GLFW 修饰键位。 */
class KeyPressEvent(val keyCode: Int, val modifiers: Int) : Consumable {
    override var consumed: Boolean = false
        private set

    override fun consume() { consumed = true }
}
