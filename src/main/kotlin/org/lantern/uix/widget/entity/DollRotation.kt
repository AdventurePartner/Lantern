package org.lantern.uix.widget.entity

/** 纸娃娃的朝向：`rotate` 键的取值。 */
enum class DollRotation(val key: String) {
    /** 跟随鼠标（同原版背包）；没有鼠标的 HUD 里按 yaw / pitch 固定 */
    MOUSE("mouse"),

    /** 按 yaw / pitch 固定 */
    FIXED("fixed"),

    /** 按住左键拖动旋转，初始角度取 yaw / pitch */
    DRAG("drag");

    companion object {
        fun fromKey(key: String?): DollRotation? = entries.firstOrNull { it.key.equals(key?.trim(), ignoreCase = true) }
    }
}
