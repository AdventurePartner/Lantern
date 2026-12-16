package org.lantern.uix.layout

import net.minecraft.Util
import org.lantern.uix.style.StyleProperty
import org.lantern.uix.widget.IWidget
import org.lantern.uix.widget.panel.PanelWidgetImpl
import org.lwjgl.glfw.GLFW
import kotlin.math.roundToInt

/**
 * `overflow: auto / scroll` 容器的滚动：布局照常按完整内容排（子组件 rect 不变），
 * [LayoutCache.findRect] 给子组件扣掉父容器本帧的偏移，渲染、命中、悬停、tooltip、槽位摆放都跟着走，各版本的渲染器副本不用改。
 * 可滚动的范围 = 内容尺寸（[LayoutCache.contentSize]）- 容器尺寸，读取时现夹，内容变少后自动落回边界。
 */
object Scrolling {

    const val DEFAULT_STEP = 20
    private const val WHEEL_ANIMATION_MS = 120L

    /** 子组件要扣掉的横向偏移（[panel] 是父容器）：不能横滚或没滚过时为 0。 */
    fun offsetX(panel: PanelWidgetImpl): Int {
        val state = panel.scroll
        if (state.atOrigin || !Overflow.scrollsX(panel)) return 0
        normalize(panel)
        return state.currentX(Util.getMillis())
    }

    fun offsetY(panel: PanelWidgetImpl): Int {
        val state = panel.scroll
        if (state.atOrigin || !Overflow.scrollsY(panel)) return 0
        normalize(panel)
        return state.currentY(Util.getMillis())
    }

    /** 能滚动的最大偏移；还没布局过时为 0。 */
    fun maxX(panel: PanelWidgetImpl): Int {
        val rect = LayoutCache.rawRect(panel) ?: return 0
        val content = LayoutCache.contentSize(panel) ?: return 0
        return (content.width - rect.width).coerceAtLeast(0)
    }

    fun maxY(panel: PanelWidgetImpl): Int {
        val rect = LayoutCache.rawRect(panel) ?: return 0
        val content = LayoutCache.contentSize(panel) ?: return 0
        return (content.height - rect.height).coerceAtLeast(0)
    }

    /** 目标位置（脚本的 scrollLeft / scrollTop）：滚轮缓动途中也读到终点。 */
    fun targetX(panel: PanelWidgetImpl): Int {
        normalize(panel)
        return panel.scroll.x
    }

    fun targetY(panel: PanelWidgetImpl): Int {
        normalize(panel)
        return panel.scroll.y
    }

    /** 直接跳到位置（脚本、拖滚动条）；超出的部分在知道内容尺寸后夹住，所以布局前写个很大的数也能滚到底。 */
    fun scrollTo(panel: PanelWidgetImpl, x: Int, y: Int) {
        panel.scroll.jumpTo(x, y)
        normalize(panel)
    }

    /**
     * 滚轮（[scrollX]/[scrollY] 向上、向左为正，一格为 1）：竖滚 `scrollY`；按住 Shift 或容器只能横滚时 `scrollY` 改滚横向，
     * `scrollX`（触控板）滚横向。能往这个方向滚就缓动过去并返回 true；已经到头或这个方向不能滚返回 false，交给外层容器或原版。
     */
    fun wheel(panel: PanelWidgetImpl, scrollX: Double, scrollY: Double): Boolean {
        val canX = Overflow.scrollsX(panel)
        val canY = Overflow.scrollsY(panel)
        var dx = -scrollX
        var dy = 0.0
        if (canY && !isShiftDown()) dy = -scrollY else dx -= scrollY
        val step = panel.style.getInt(StyleProperty.SCROLL_STEP, DEFAULT_STEP).takeIf { it > 0 } ?: DEFAULT_STEP

        normalize(panel)
        val state = panel.scroll
        val x = if (canX) (state.x + (dx * step).roundToInt()).coerceIn(0, maxX(panel)) else state.x
        val y = if (canY) (state.y + (dy * step).roundToInt()).coerceIn(0, maxY(panel)) else state.y
        if (x == state.x && y == state.y) return false
        state.animateTo(x, y, Util.getMillis(), WHEEL_ANIMATION_MS)
        return true
    }

    /**
     * 让 [widget] 完整出现在每一层可滚动的祖先里（同 CSS 的 scrollIntoView 就近对齐）：从最近的一层往外，
     * 已经完整可见的不动，在上方就让它贴顶、在下方就让它贴底，比容器还大时贴顶。直接跳到位。
     */
    fun scrollIntoView(widget: IWidget) {
        var ancestor = widget.parent as? IWidget
        while (ancestor != null) {
            if (ancestor is PanelWidgetImpl && Overflow.scrolls(ancestor)) reveal(ancestor, widget)
            ancestor = ancestor.parent as? IWidget
        }
    }

    private fun reveal(panel: PanelWidgetImpl, widget: IWidget) {
        val box = WidgetGeometry.box(widget)
        val client = LayoutCache.rawRect(panel) ?: return
        // 在容器内容里的位置 = 相对容器的屏幕位置 + 容器本帧的偏移
        val left = WidgetGeometry.absoluteX(widget) - WidgetGeometry.absoluteX(panel) + offsetX(panel)
        val top = WidgetGeometry.absoluteY(widget) - WidgetGeometry.absoluteY(panel) + offsetY(panel)
        val state = panel.scroll
        val x = if (Overflow.scrollsX(panel)) nearest(state.x, left, box.width, client.width) else state.x
        val y = if (Overflow.scrollsY(panel)) nearest(state.y, top, box.height, client.height) else state.y
        scrollTo(panel, x, y)
    }

    private fun nearest(current: Int, start: Int, size: Int, client: Int): Int = when {
        start < current || size > client -> start
        start + size > current + client -> start + size - client
        else -> current
    }

    private fun normalize(panel: PanelWidgetImpl) {
        if (LayoutCache.contentSize(panel) == null) return
        panel.scroll.clamp(maxX(panel), maxY(panel))
    }

    private fun isShiftDown(): Boolean {
        val window = GLFW.glfwGetCurrentContext()
        if (window == 0L) return false
        return GLFW.glfwGetKey(window, GLFW.GLFW_KEY_LEFT_SHIFT) == GLFW.GLFW_PRESS ||
            GLFW.glfwGetKey(window, GLFW.GLFW_KEY_RIGHT_SHIFT) == GLFW.GLFW_PRESS
    }
}
