package org.lantern.uix.widget.tabs

import org.lantern.uix.layout.LayoutRect
import org.lantern.uix.style.StyleProperty
import org.lantern.uix.style.StyleRule
import org.lantern.uix.widget.BaseWidget
import kotlin.math.roundToInt

/**
 * 选中标签头下面的指示器。自身只是标签栏里一个绝对定位、零尺寸的子组件（不占位、不接点击），
 * 外观在 [look]（tabs 样式的 indicator 块），位置由渲染器每帧按选中的标签头算，换选中时按 `transition` 滑过去。
 */
class TabIndicatorWidgetImpl(val tabs: TabsWidgetImpl) : BaseWidget() {

    override val widgetType: String = "tab-indicator"

    var look: StyleRule = StyleRule.EMPTY

    private var target: TabHeaderWidgetImpl? = null
    private var from: LayoutRect? = null
    private var to: LayoutRect? = null
    private var startMs = 0L

    init {
        style = StyleRule(mapOf(StyleProperty.POSITION to "absolute"))
    }

    /**
     * 本帧该画的区域：选中换了就从当前位置滑向 [goal]；同一个标签头的位置变了（窗口缩放、内容变化）直接跳到位。
     * 第一次画（刚打开、重新下发）不滑。
     */
    fun frame(header: TabHeaderWidgetImpl, goal: LayoutRect, now: Long, durationMs: Long): LayoutRect {
        if (header !== target) {
            from = if (target != null && durationMs > 0) to?.let { at(now, durationMs) } ?: goal else goal
            to = goal
            target = header
            startMs = now
        } else if (goal != to) {
            from = goal
            to = goal
        }
        return at(now, durationMs)
    }

    /** 没有可画的标签头：下次出现时不滑 */
    fun reset() {
        target = null
        from = null
        to = null
    }

    private fun at(now: Long, durationMs: Long): LayoutRect {
        val end = to!!
        val begin = from ?: return end
        if (durationMs <= 0) return end
        val t = ((now - startMs).toFloat() / durationMs).coerceIn(0f, 1f)
        if (t >= 1f) return end
        // ease-out cubic
        val e = 1f - (1f - t) * (1f - t) * (1f - t)
        return LayoutRect(
            lerp(begin.x, end.x, e),
            lerp(begin.y, end.y, e),
            lerp(begin.width, end.width, e),
            lerp(begin.height, end.height, e)
        )
    }

    private fun lerp(a: Int, b: Int, t: Float): Int = (a + (b - a) * t).roundToInt()
}
