package org.lantern.uix.event

/** [x]/[y] 相对组件区域左上角；拖动事件的 [deltaX]/[deltaY] 是距上一次拖动（或按下）的位移。 */
data class MouseEvent(
    val x: Int,
    val y: Int,
    val button: Int = 0,
    var consumed: Boolean = false,
    val deltaX: Int = 0,
    val deltaY: Int = 0
) {
    fun consume() { consumed = true }
}
