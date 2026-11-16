package org.lantern.uix.enums

import org.lantern.uix.style.StyleProperty
import org.lantern.uix.style.StyleRule

/** `resize`：玩家能否拖右下角把手调整组件大小，以及能调哪个方向。 */
enum class ResizeMode(val key: String, val horizontal: Boolean, val vertical: Boolean) {
    NONE("none", false, false),
    BOTH("both", true, true),
    HORIZONTAL("horizontal", true, false),
    VERTICAL("vertical", false, true);

    companion object {
        private val BY_KEY = entries.associateBy { it.key }
        fun fromKey(key: String): ResizeMode? = BY_KEY[key]

        fun of(style: StyleRule): ResizeMode =
            fromKey(style.getString(StyleProperty.RESIZE, NONE.key)) ?: NONE
    }
}
