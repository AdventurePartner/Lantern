package org.lantern.uix.style

import org.lantern.uix.widget.IWidget
import org.lantern.uix.widget.tabs.TabWidgetImpl

/**
 * 两种隐藏：`visible: false` 不画、不参与命中，但仍占布局位置（同 CSS 的 visibility: hidden）；
 * `display: none` 连位置也不占，flex 里后面的兄弟组件会补上来。
 * 没选中的 tab（面板）按 `display: none` 处理，但不改它的 style，脚本写的 `display` 照常保留。
 */
object Display {

    fun isNone(style: StyleRule): Boolean =
        (style.get(StyleProperty.DISPLAY) as? String)?.trim()?.equals("none", ignoreCase = true) == true

    fun isNone(widget: IWidget): Boolean =
        isNone(widget.style) || (widget is TabWidgetImpl && !widget.isSelected)

    /** 不画也不参与命中（两种隐藏都算）。 */
    fun isHidden(widget: IWidget): Boolean =
        !widget.style.getBoolean(StyleProperty.VISIBLE) || isNone(widget)
}
