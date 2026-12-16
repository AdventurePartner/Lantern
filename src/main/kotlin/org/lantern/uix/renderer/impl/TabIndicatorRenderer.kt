package org.lantern.uix.renderer.impl

import net.minecraft.Util
import net.minecraft.client.gui.GuiGraphics
import org.lantern.uix.layout.LayoutCache
import org.lantern.uix.layout.LayoutEngine
import org.lantern.uix.layout.LayoutRect
import org.lantern.uix.renderer.BackgroundPainter
import org.lantern.uix.renderer.IWidgetRenderer
import org.lantern.uix.style.Display
import org.lantern.uix.style.StyleProperty
import org.lantern.uix.style.StyleRule
import org.lantern.uix.widget.tabs.TabIndicatorWidgetImpl

/**
 * tabs 的指示器：区域默认等于选中标签头，`width` / `height`（像素或按标签头的百分比）、`anchor` 与 margin
 * 决定它在标签头里的位置（下划线 = `height: 2` + `anchor: bottom-left`）。坐标与标签头一样相对标签栏，
 * 只经 BackgroundPainter 画，各版本共用。
 */
object TabIndicatorRenderer : IWidgetRenderer<TabIndicatorWidgetImpl> {

    override fun render(
        widget: TabIndicatorWidgetImpl,
        style: StyleRule,
        graphics: GuiGraphics,
        mouseX: Int,
        mouseY: Int,
        delta: Float
    ) {
        val header = widget.tabs.selectedTab?.header
        if (header == null || header.parent !== widget.parent || Display.isHidden(header)) {
            widget.reset()
            return
        }
        val rect = LayoutCache.findRect(header) ?: return
        val look = widget.look
        val w = look.getLength(StyleProperty.WIDTH, rect.width) ?: rect.width
        val h = look.getLength(StyleProperty.HEIGHT, rect.height) ?: rect.height
        val (dx, dy) = LayoutEngine.resolveAnchoredPosition(look, rect.width, rect.height, w, h)
        val goal = LayoutRect(rect.x + dx, rect.y + dy, w, h)
        val shown = widget.frame(header, goal, Util.getMillis(), durationMs(look))
        BackgroundPainter.paint(graphics, look, shown.x, shown.y, shown.width, shown.height)
    }

    /** `transition`：毫秒数、`200ms`、`0.2s`；`none` 或写错按 0（不滑动） */
    private fun durationMs(look: StyleRule): Long {
        val millis = when (val value = look.get(StyleProperty.TRANSITION)) {
            is Number -> value.toDouble()
            is String -> {
                val text = value.trim().lowercase()
                when {
                    text.endsWith("ms") -> text.dropLast(2).trim().toDoubleOrNull()
                    text.endsWith("s") -> text.dropLast(1).trim().toDoubleOrNull()?.times(1000)
                    else -> text.toDoubleOrNull()
                }
            }
            else -> null
        }
        return millis?.toLong()?.coerceAtLeast(0L) ?: 0L
    }
}
