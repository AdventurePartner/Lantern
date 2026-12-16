package org.lantern.uix.layout

import org.lantern.uix.widget.IWidget
import org.lantern.uix.widget.panel.PanelWidgetImpl
import java.util.IdentityHashMap

/**
 * 全局布局缓存。
 * 对每棵 widget 树懒计算并缓存布局结果，同时维护一个
 * 扁平索引以便任意 widget 可以快速查找其坐标。
 */
object LayoutCache {

    // Pack width/height/offsetX/offsetY (each 16 bits) into a Long for zero-allocation cache key.
    // 屏幕尺寸与容器 leftPos/topPos 均为非负且远小于 65535。
    private fun packKey(width: Int, height: Int, offsetX: Int, offsetY: Int): Long =
        ((width.toLong() and 0xFFFFL) shl 48) or
            ((height.toLong() and 0xFFFFL) shl 32) or
            ((offsetX.toLong() and 0xFFFFL) shl 16) or
            (offsetY.toLong() and 0xFFFFL)

    private val cache = IdentityHashMap<IWidget, Pair<Long, LayoutResult>>()
    private val flatIndex = IdentityHashMap<IWidget, LayoutRect>()
    private val contentIndex = IdentityHashMap<IWidget, ContentSize>()

    /**
     * 获取或计算指定根 widget 的布局结果。
     * 仅在尺寸或布局原点变化或缓存失效时重新计算。
     */
    fun getOrCompute(
        root: IWidget,
        width: Int,
        height: Int,
        offsetX: Int = 0,
        offsetY: Int = 0
    ): LayoutResult {
        val key = packKey(width, height, offsetX, offsetY)
        val existing = cache[root]
        if (existing != null && existing.first == key) {
            return existing.second
        }

        return compute(root, key, width, height, offsetX, offsetY)
    }

    private fun compute(root: IWidget, key: Long, width: Int, height: Int, offsetX: Int, offsetY: Int): LayoutResult {
        val result = LayoutEngine.layout(root, width, height, offsetX, offsetY)
        cache.put(root, key to result)?.second?.let(::forget)

        // 更新扁平索引
        result.all().forEach { (widget, rect) ->
            flatIndex[widget] = rect
        }
        contentIndex.putAll(result.allContentSizes())

        return result
    }

    private fun forget(result: LayoutResult) {
        result.all().keys.forEach { flatIndex.remove(it) }
        result.allContentSizes().keys.forEach { contentIndex.remove(it) }
    }

    /**
     * 内容或尺寸覆盖变了：按上次的可用尺寸与原点立即重算，命中检测不会落到没有 rect 的空窗期。
     * 从未布局过的树什么也不做，下次渲染时自然会算。
     */
    fun relayout(root: IWidget) {
        val key = cache[root]?.first ?: return
        compute(root, key, keyWidth(key), keyHeight(key), keyOffsetX(key), keyOffsetY(key))
    }

    /** 字体换过：文字宽度都变了，所有布局过的树按上次的可用尺寸重算 */
    fun relayoutAll() {
        cache.keys.toList().forEach { relayout(it) }
    }

    /** 按上次的可用尺寸与原点算一遍布局但不写入缓存（拖拽前试探尺寸变化会怎样移动组件）。 */
    fun layoutDetached(root: IWidget): LayoutResult? {
        val key = cache[root]?.first ?: return null
        return LayoutEngine.layout(root, keyWidth(key), keyHeight(key), keyOffsetX(key), keyOffsetY(key))
    }

    /** 上次布局时的可用尺寸（屏幕或容器面板），没布局过为 null。 */
    fun availableSize(root: IWidget): Pair<Int, Int>? =
        cache[root]?.first?.let { keyWidth(it) to keyHeight(it) }

    private fun keyWidth(key: Long): Int = ((key ushr 48) and 0xFFFFL).toInt()
    private fun keyHeight(key: Long): Int = ((key ushr 32) and 0xFFFFL).toInt()
    private fun keyOffsetX(key: Long): Int = ((key ushr 16) and 0xFFFFL).toInt()
    private fun keyOffsetY(key: Long): Int = (key and 0xFFFFL).toInt()

    /**
     * 任意 widget 的位置（相对父容器）：父容器滚动过时扣掉它本帧的滚动偏移，渲染、命中、槽位摆放都按这个位置。
     * 布局本身排出来的未平移坐标见 [rawRect]。
     */
    fun findRect(widget: IWidget): LayoutRect? {
        val rect = flatIndex[widget] ?: return null
        val parent = widget.parent as? PanelWidgetImpl ?: return rect
        if (parent.scroll.atOrigin) return rect
        val dx = Scrolling.offsetX(parent)
        val dy = Scrolling.offsetY(parent)
        if (dx == 0 && dy == 0) return rect
        return LayoutRect(rect.x - dx, rect.y - dy, rect.width, rect.height)
    }

    /** 布局排出来的坐标，不扣父容器的滚动偏移。 */
    fun rawRect(widget: IWidget): LayoutRect? = flatIndex[widget]

    /** 滚动容器的内容尺寸；不是滚动容器或还没布局过时为 null。 */
    fun contentSize(panel: IWidget): ContentSize? = contentIndex[panel]

    /**
     * 使指定根 widget 的缓存失效。
     */
    fun invalidate(root: IWidget) {
        cache.remove(root)?.second?.let(::forget)
    }

    /**
     * 清除所有缓存（配置更新或窗口缩放时调用）。
     */
    fun clear() {
        cache.clear()
        flatIndex.clear()
        contentIndex.clear()
    }
}
