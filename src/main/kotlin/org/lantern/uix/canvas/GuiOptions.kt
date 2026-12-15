package org.lantern.uix.canvas

import org.lantern.uix.style.Background

/** gui 界面（GuiCanvas）的界面级设置，四份 GuiCanvas 共用。 */
data class GuiOptions(
    /** 界面后面整屏铺的遮罩（`backdrop`），写法同 `background`；默认半透明黑 */
    val backdrop: Background = DEFAULT_BACKDROP,
    /** `close-on-esc: false` 时按 ESC 不关闭，只能经 `close` 动作、`ui.close()` 或服务端关闭 */
    val closeOnEsc: Boolean = true
) {
    companion object {
        val DEFAULT_BACKDROP: Background = Background.Color(0x80000000.toInt())
        val DEFAULT = GuiOptions()
    }
}
