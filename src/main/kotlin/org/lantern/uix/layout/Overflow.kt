package org.lantern.uix.layout

import org.lantern.uix.style.StyleProperty
import org.lantern.uix.widget.IWidget
import org.lantern.uix.widget.panel.PanelWidgetImpl
import org.lantern.uix.widget.slot.HotbarSelectionWidgetImpl

/**
 * `overflow` / `overflow-x` / `overflow-y`：任一轴写了 hidden / auto / scroll 就把组件裁在自己的区域里
 * （[WidgetGeometry.box]，没写宽高时随内容撑开而不是按 0 把内容全部裁掉）；
 * auto / scroll 的轴还能滚动（只有容器能滚，见 [Scrolling]），scroll 一直显示滚动条，auto 只在内容超出时显示。
 * 单轴的值覆盖 `overflow`；只写一个轴时另一个轴照样裁切但不能滚。
 */
object Overflow {

    /** hotbar-selection 画在选中槽位上而不在自己的区域里，自身不参与裁切。 */
    fun clips(widget: IWidget): Boolean {
        if (widget is HotbarSelectionWidgetImpl) return false
        val style = widget.style
        return isClipping(style.getString(StyleProperty.OVERFLOW)) ||
            isClipping(style.getString(StyleProperty.OVERFLOW_X)) ||
            isClipping(style.getString(StyleProperty.OVERFLOW_Y))
    }

    fun scrollsX(widget: IWidget): Boolean = widget is PanelWidgetImpl && isScrolling(axis(widget, StyleProperty.OVERFLOW_X))

    fun scrollsY(widget: IWidget): Boolean = widget is PanelWidgetImpl && isScrolling(axis(widget, StyleProperty.OVERFLOW_Y))

    fun scrolls(widget: IWidget): Boolean = scrollsX(widget) || scrollsY(widget)

    /** `scroll`：内容没超出也画滚动条（轨道 + 占满的滑块）。 */
    fun alwaysShowsBarX(widget: IWidget): Boolean = axis(widget, StyleProperty.OVERFLOW_X) == "scroll"

    fun alwaysShowsBarY(widget: IWidget): Boolean = axis(widget, StyleProperty.OVERFLOW_Y) == "scroll"

    fun contains(widget: IWidget, mouseX: Int, mouseY: Int): Boolean {
        val box = WidgetGeometry.box(widget)
        return mouseX in box.x until box.x + box.width && mouseY in box.y until box.y + box.height
    }

    private fun axis(widget: IWidget, property: StyleProperty): String =
        widget.style.getString(property).ifEmpty { widget.style.getString(StyleProperty.OVERFLOW) }

    private fun isClipping(value: String): Boolean = value == "hidden" || isScrolling(value)

    private fun isScrolling(value: String): Boolean = value == "auto" || value == "scroll"
}
