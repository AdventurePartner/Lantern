package org.lantern.uix.renderer

import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphics
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 圆角矩形与描边（`border-radius` / `border-width`），五端共用。
 * 按物理像素画：四个角逐像素算覆盖率（圆角矩形的距离场），边缘像素按覆盖率降低 alpha 来抗锯齿；
 * 直边整块 fill。描边 = 外框减内框，填充 = 内框，两者不重叠，半透明时不会叠深。
 * 算好的色块按尺寸缓存，拖动改尺寸时每帧重算也只涉及四个角。
 */
object RoundedBox {

    /** 物理像素下的一块（相对盒子左上角），[coverage] 乘到颜色的 alpha 上。 */
    private class Span(val x0: Int, val y0: Int, val x1: Int, val y1: Int, val coverage: Float, val border: Boolean)

    private data class Key(val width: Int, val height: Int, val radiusCenti: Int, val border: Int, val hasFill: Boolean)

    private const val CACHE_SIZE = 128

    private val cache = object : LinkedHashMap<Key, List<Span>>(CACHE_SIZE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, List<Span>>?): Boolean = size > CACHE_SIZE
    }

    /**
     * 在 GUI 坐标 (x, y, width, height) 画圆角矩形；[radius]、[borderWidth] 为 GUI 像素（可带小数）。
     * [fill] 为 null 时只画描边，[borderColor] 为 null 或 [borderWidth] <= 0 时只画填充。
     */
    fun paint(
        graphics: GuiGraphics,
        x: Int,
        y: Int,
        width: Int,
        height: Int,
        radius: Float,
        borderWidth: Float,
        fill: Int?,
        borderColor: Int?
    ) {
        if (width <= 0 || height <= 0) return
        val drawBorder = borderColor != null && borderWidth > 0f
        if (fill == null && !drawBorder) return

        val scale = Minecraft.getInstance().window.guiScale.toInt().coerceAtLeast(1)
        val w = width * scale
        val h = height * scale
        val r = (radius * scale).coerceIn(0f, min(w, h) / 2f)
        val b = if (drawBorder) (borderWidth * scale).roundToInt().coerceIn(1, max(1, min(w, h) / 2)) else 0
        val key = Key(w, h, (r * 100f).roundToInt(), b, fill != null)
        val spans = synchronized(cache) { cache.getOrPut(key) { build(w, h, r, b, fill != null) } }

        GuiPose.push(graphics)
        GuiPose.translate(graphics, x.toFloat(), y.toFloat())
        if (scale != 1) GuiPose.scale(graphics, 1f / scale, 1f / scale)
        for (span in spans) {
            val base = (if (span.border) borderColor else fill) ?: continue
            val alpha = ((base ushr 24) * span.coverage).roundToInt()
            if (alpha <= 0) continue
            graphics.fill(span.x0, span.y0, span.x1, span.y1, (alpha shl 24) or (base and 0xFFFFFF))
        }
        GuiPose.pop(graphics)
    }

    /**
     * 外形（不分描边）的色块：物理像素 [w]×[h]、圆角 [r]，逐块给出 (x0, y0, x1, y1, 覆盖率)。
     * 毛玻璃按它取样，圆角与边缘平滑和 [paint] 画出来的一致。
     */
    fun forEachShapeSpan(w: Int, h: Int, r: Float, action: (Int, Int, Int, Int, Float) -> Unit) {
        if (w <= 0 || h <= 0) return
        val radius = r.coerceIn(0f, min(w, h) / 2f)
        val key = Key(w, h, (radius * 100f).roundToInt(), 0, true)
        val spans = synchronized(cache) { cache.getOrPut(key) { build(w, h, radius, 0, true) } }
        for (span in spans) action(span.x0, span.y0, span.x1, span.y1, span.coverage)
    }

    private fun build(w: Int, h: Int, r: Float, b: Int, hasFill: Boolean): List<Span> {
        val spans = ArrayList<Span>()
        val innerR = max(r - b, 0f)
        // 圆角或描边影响到的行列范围；其余部分只有整齐的直边
        val edge = max(ceil(r).toInt(), b)
        val bandH = min(edge, (h + 1) / 2)
        val bandW = min(edge, (w + 1) / 2)

        fun outer(px: Int, py: Int) = coverage(px + 0.5f, py + 0.5f, 0f, 0f, w.toFloat(), h.toFloat(), r)
        fun inner(px: Int, py: Int) =
            coverage(px + 0.5f, py + 0.5f, b.toFloat(), b.toFloat(), (w - b).toFloat(), (h - b).toFloat(), innerR)

        val borderRow = RowRuns(spans, border = true)
        val fillRow = RowRuns(spans, border = false)

        fun pixel(px: Int, py: Int, toX: Int = px + 1) {
            val o = outer(px, py)
            if (o <= 0f) return
            val i = if (b > 0) inner(px, py) else o
            if (b > 0) borderRow.add(px, toX, o - i)
            if (hasFill) fillRow.add(px, toX, i)
        }

        fun bandRow(py: Int) {
            borderRow.begin(py)
            fillRow.begin(py)
            if (bandW * 2 >= w) {
                for (px in 0 until w) pixel(px, py)
            } else {
                for (px in 0 until bandW) pixel(px, py)
                // 两角之间：覆盖率只随行变化，取一个像素代表整段
                pixel(bandW, py, w - bandW)
                for (px in w - bandW until w) pixel(px, py)
            }
            borderRow.end()
            fillRow.end()
        }

        for (py in 0 until bandH) bandRow(py)
        val middleTop = bandH
        val middleBottom = h - bandH
        if (middleBottom > middleTop) {
            // 中间的行：左右描边 + 填充，整块画
            if (b > 0) {
                spans.add(Span(0, middleTop, b, middleBottom, 1f, true))
                spans.add(Span(w - b, middleTop, w, middleBottom, 1f, true))
            }
            if (hasFill && w - 2 * b > 0) spans.add(Span(b, middleTop, w - b, middleBottom, 1f, false))
        }
        for (py in max(middleBottom, bandH) until h) bandRow(py)
        return spans
    }

    /** 圆角矩形 (x0, y0)–(x1, y1) 对像素中心 (px, py) 的覆盖率：0.5 减有符号距离，截到 [0, 1]。 */
    private fun coverage(px: Float, py: Float, x0: Float, y0: Float, x1: Float, y1: Float, r: Float): Float {
        if (x1 <= x0 || y1 <= y0) return 0f
        val hx = (x1 - x0) / 2f
        val hy = (y1 - y0) / 2f
        val radius = min(r, min(hx, hy))
        val qx = abs(px - (x0 + hx)) - (hx - radius)
        val qy = abs(py - (y0 + hy)) - (hy - radius)
        val ox = max(qx, 0f)
        val oy = max(qy, 0f)
        val distance = sqrt(ox * ox + oy * oy) + min(max(qx, qy), 0f) - radius
        return (0.5f - distance).coerceIn(0f, 1f)
    }

    /** 一行里覆盖率相同的相邻像素合成一块。 */
    private class RowRuns(private val out: MutableList<Span>, private val border: Boolean) {
        private var y = 0
        private var start = -1
        private var end = -1
        private var level = 0

        fun begin(row: Int) {
            y = row
            start = -1
        }

        fun add(x0: Int, x1: Int, coverage: Float) {
            val quantized = (coverage * 255f).roundToInt()
            if (quantized <= 0) {
                flush()
                return
            }
            if (start >= 0 && quantized == level && x0 == end) {
                end = x1
                return
            }
            flush()
            start = x0
            end = x1
            level = quantized
        }

        fun end() = flush()

        private fun flush() {
            if (start >= 0 && end > start) out.add(Span(start, y, end, y + 1, level / 255f, border))
            start = -1
        }
    }
}
