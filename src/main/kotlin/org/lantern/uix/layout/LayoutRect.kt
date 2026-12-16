package org.lantern.uix.layout

import org.lantern.uix.widget.IWidget
import java.util.IdentityHashMap

/**
 * 单个 widget 的布局计算结果坐标。
 */
data class LayoutRect(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int
)

/** 滚动容器的内容尺寸（同 CSS 的 scrollWidth / scrollHeight），至少是容器自身尺寸。 */
data class ContentSize(val width: Int, val height: Int)

/**
 * 整棵 widget 树的布局结果，使用 IdentityHashMap 以 widget 实例为 key。
 */
class LayoutResult {
    private val rects = IdentityHashMap<IWidget, LayoutRect>()
    private val contents = IdentityHashMap<IWidget, ContentSize>()

    fun put(widget: IWidget, rect: LayoutRect) {
        rects[widget] = rect
    }

    fun get(widget: IWidget): LayoutRect? = rects[widget]

    fun contains(widget: IWidget): Boolean = rects.containsKey(widget)

    fun putContentSize(panel: IWidget, size: ContentSize) {
        contents[panel] = size
    }

    fun contentSize(panel: IWidget): ContentSize? = contents[panel]

    /** 将所有条目复制到目标 LayoutResult 中。 */
    fun copyTo(target: LayoutResult) {
        target.rects.putAll(rects)
        target.contents.putAll(contents)
    }

    fun all(): Map<IWidget, LayoutRect> = rects

    fun allContentSizes(): Map<IWidget, ContentSize> = contents
}
