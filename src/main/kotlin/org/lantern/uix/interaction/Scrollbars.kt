package org.lantern.uix.interaction

import net.minecraft.client.gui.GuiGraphics
import org.lantern.uix.enums.ResizeMode
import org.lantern.uix.layout.LayoutCache
import org.lantern.uix.layout.LayoutRect
import org.lantern.uix.layout.Overflow
import org.lantern.uix.layout.Scrolling
import org.lantern.uix.renderer.RoundedBox
import org.lantern.uix.renderer.UixRenderContext
import org.lantern.uix.style.Display
import org.lantern.uix.style.StyleProperty
import org.lantern.uix.util.ColorUtil
import org.lantern.uix.widget.panel.PanelWidgetImpl
import kotlin.math.roundToInt

/**
 * 滚动容器的滚动条：贴着容器内侧的右边（竖）和下边（横），浮在内容之上、不占布局空间。
 * `overflow: auto` 内容超出才画，`scroll` 一直画；`scrollbar-width: none` 不画但照样能滚。
 * 按住滑块拖动直接跳到对应位置（不走滚轮的缓动），点在轨道空白处先让滑块中心跳到点击处再接着拖。
 * 两条都画或开了 resize 时，右下角留给另一条与 resize 把手。
 */
object Scrollbars {

    private const val DEFAULT_WIDTH = 4
    private const val THIN_WIDTH = 2
    private const val MIN_THUMB = 8
    private const val INSET = 1

    /** 太细的滚动条也至少有这么宽能按住 */
    private const val MIN_HIT = 4
    private const val DEFAULT_THUMB = 0x80FFFFFF.toInt()
    private const val DEFAULT_TRACK = 0x1AFFFFFF

    class Drag internal constructor(
        val panel: PanelWidgetImpl,
        internal val vertical: Boolean,
        internal val startMouse: Int,
        internal val startScroll: Int,
        /** 鼠标每动 1 像素滚动多少 */
        internal val ratio: Float
    )

    /** 正在拖的滚动条，滑块保持高亮。 */
    private var active: Drag? = null

    /** 一条滚动条：轨道（父容器坐标）与滑块在轨道上的位置。 */
    private class Bar(
        val vertical: Boolean,
        val x: Int,
        val y: Int,
        val width: Int,
        val height: Int,
        val thumbStart: Int,
        val thumbLength: Int,
        val max: Int
    ) {
        val trackStart: Int get() = if (vertical) y else x
        val trackLength: Int get() = if (vertical) height else width

        /** 按住范围：太细时往容器里面加宽 */
        fun contains(px: Int, py: Int): Boolean = if (vertical) {
            px in x + width - maxOf(width, MIN_HIT) until x + width && py in y until y + height
        } else {
            px in x until x + width && py in y + height - maxOf(height, MIN_HIT) until y + height
        }

        fun thumbContains(along: Int): Boolean = along in thumbStart until thumbStart + thumbLength
    }

    /**
     * 按下点在 [panel] 的滚动条上就开始拖。[box]/[localX]/[localY] 是父容器坐标，[mouseX]/[mouseY] 是屏幕坐标。
     * 内容没超出（`scroll` 画出来的空条）也接住点击，免得点穿到下面的内容。
     */
    internal fun begin(panel: PanelWidgetImpl, box: LayoutRect, localX: Int, localY: Int, mouseX: Int, mouseY: Int): Drag? {
        if (Display.isHidden(panel)) return null
        val bar = bars(panel, box).firstOrNull { it.contains(localX, localY) } ?: return null
        val along = if (bar.vertical) localY else localX
        val travel = bar.trackLength - bar.thumbLength
        if (bar.max > 0 && travel > 0 && !bar.thumbContains(along)) {
            val position = ((along - bar.trackStart - bar.thumbLength / 2f) / travel * bar.max).roundToInt()
            scrollAxis(panel, bar.vertical, position)
        }
        val drag = Drag(
            panel = panel,
            vertical = bar.vertical,
            startMouse = if (bar.vertical) mouseY else mouseX,
            startScroll = if (bar.vertical) Scrolling.targetY(panel) else Scrolling.targetX(panel),
            ratio = if (bar.max > 0 && travel > 0) bar.max.toFloat() / travel else 0f
        )
        active = drag
        return drag
    }

    internal fun drag(drag: Drag, mouseX: Int, mouseY: Int) {
        val mouse = if (drag.vertical) mouseY else mouseX
        scrollAxis(drag.panel, drag.vertical, (drag.startScroll + (mouse - drag.startMouse) * drag.ratio).roundToInt())
    }

    internal fun end(drag: Drag) {
        if (active === drag) active = null
    }

    /** 跳到 [position]（会夹在可滚范围里），位置真的变了才发 scroll。 */
    private fun scrollAxis(panel: PanelWidgetImpl, vertical: Boolean, position: Int) {
        val oldX = Scrolling.targetX(panel)
        val oldY = Scrolling.targetY(panel)
        if (vertical) Scrolling.scrollTo(panel, oldX, position) else Scrolling.scrollTo(panel, position, oldY)
        if (Scrolling.targetX(panel) != oldX || Scrolling.targetY(panel) != oldY) panel.emit(PanelWidgetImpl.SCROLL, Unit)
    }

    /** 在容器与子组件画完之后画（父容器坐标、仍在容器的裁切里）。 */
    fun render(panel: PanelWidgetImpl, box: LayoutRect, graphics: GuiGraphics, mouseX: Int, mouseY: Int) {
        if (!Overflow.scrolls(panel)) return
        val bars = bars(panel, box)
        if (bars.isEmpty()) return
        val style = panel.style
        val (thumbColor, trackColor) = colors(style.getString(StyleProperty.SCROLLBAR_COLOR))
        val dragging = active?.takeIf { it.panel === panel }
        for (bar in bars) {
            val thickness = if (bar.vertical) bar.width else bar.height
            val radius = style.getFloat(StyleProperty.SCROLLBAR_RADIUS, thickness / 2f).coerceAtLeast(0f)
            fill(graphics, bar.x, bar.y, bar.width, bar.height, radius, trackColor)
            val hot = dragging?.vertical == bar.vertical ||
                (UixRenderContext.interactive && dragging == null && bar.contains(mouseX, mouseY))
            val color = if (hot) brighten(thumbColor) else thumbColor
            if (bar.vertical) {
                fill(graphics, bar.x, bar.thumbStart, bar.width, bar.thumbLength, radius, color)
            } else {
                fill(graphics, bar.thumbStart, bar.y, bar.thumbLength, bar.height, radius, color)
            }
        }
    }

    private fun fill(graphics: GuiGraphics, x: Int, y: Int, width: Int, height: Int, radius: Float, color: Int) {
        if ((color ushr 24) == 0 || width <= 0 || height <= 0) return
        if (radius <= 0f) {
            graphics.fill(x, y, x + width, y + height, color)
        } else {
            RoundedBox.paint(graphics, x, y, width, height, radius, 0f, color, null)
        }
    }

    /** 要画的滚动条（竖在前）；滑块位置按本帧的偏移，滚轮缓动时跟着动。 */
    private fun bars(panel: PanelWidgetImpl, box: LayoutRect): List<Bar> {
        val thickness = thickness(panel.style.get(StyleProperty.SCROLLBAR_WIDTH))
        if (thickness <= 0) return emptyList()
        val content = LayoutCache.contentSize(panel) ?: return emptyList()
        val maxX = Scrolling.maxX(panel)
        val maxY = Scrolling.maxY(panel)
        val showY = Overflow.scrollsY(panel) && (maxY > 0 || Overflow.alwaysShowsBarY(panel))
        val showX = Overflow.scrollsX(panel) && (maxX > 0 || Overflow.alwaysShowsBarX(panel))
        if (!showX && !showY) return emptyList()

        // 右下角：另一条滚动条或 resize 把手占着
        val grip = if (ResizeMode.of(panel.style) != ResizeMode.NONE) ResizeHandles.GRIP_SIZE else 0
        val corner = maxOf(if (showX && showY) thickness else 0, grip)
        val result = ArrayList<Bar>(2)
        if (showY) {
            val length = box.height - INSET * 2 - corner
            val x = box.x + box.width - INSET - thickness
            val y = box.y + INSET
            result.add(bar(true, x, y, thickness, length, y, content.height, box.height, Scrolling.offsetY(panel), maxY))
        }
        if (showX) {
            val length = box.width - INSET * 2 - corner
            val x = box.x + INSET
            val y = box.y + box.height - INSET - thickness
            result.add(bar(false, x, y, length, thickness, x, content.width, box.width, Scrolling.offsetX(panel), maxX))
        }
        return result.filter { it.trackLength >= MIN_THUMB }
    }

    private fun bar(
        vertical: Boolean,
        x: Int,
        y: Int,
        width: Int,
        height: Int,
        trackStart: Int,
        content: Int,
        client: Int,
        offset: Int,
        max: Int
    ): Bar {
        val trackLength = if (vertical) height else width
        val thumbLength = if (max <= 0 || content <= 0) {
            trackLength
        } else {
            (trackLength.toLong() * client / content).toInt().coerceIn(minOf(MIN_THUMB, trackLength), trackLength)
        }
        val thumbStart = if (max <= 0) trackStart else trackStart + (trackLength - thumbLength) * offset.coerceIn(0, max) / max
        return Bar(vertical, x, y, width, height, thumbStart, thumbLength, max)
    }

    /** `scrollbar-width`：数字（可带 px）、`thin`、`none`；没写或写错按默认宽度。 */
    private fun thickness(value: Any?): Int = when (value) {
        is Number -> value.toInt()
        is String -> when (val text = value.trim().lowercase()) {
            "none" -> 0
            "thin" -> THIN_WIDTH
            else -> text.removeSuffix("px").trim().toDoubleOrNull()?.toInt() ?: DEFAULT_WIDTH
        }
        else -> DEFAULT_WIDTH
    }

    /** `scrollbar-color: 滑块 [轨道]`（同 CSS 的顺序），没写或写错的一项用默认色。 */
    private fun colors(value: String): Pair<Int, Int> {
        val parts = value.trim().split(Regex("\\s+"))
        val thumb = parts.getOrNull(0)?.let(ColorUtil::tryParseColor) ?: DEFAULT_THUMB
        val track = parts.getOrNull(1)?.let(ColorUtil::tryParseColor) ?: DEFAULT_TRACK
        return thumb to track
    }

    /** 悬停或拖动时滑块更不透明 */
    private fun brighten(color: Int): Int {
        val alpha = color ushr 24
        return ((alpha + (255 - alpha) / 2) shl 24) or (color and 0xFFFFFF)
    }
}
