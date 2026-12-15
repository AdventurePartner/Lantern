package org.lantern.uix.backdrop

import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphics
import org.lantern.uix.renderer.GuiPose
import org.lantern.uix.renderer.RoundedBox
import org.lantern.uix.style.StyleRule

/**
 * 毛玻璃（`backdrop-filter: blur(N)`）的绘制，五端共用，由 BackgroundPainter 在背景与描边之前调用。
 * 形状取 [RoundedBox] 的外形色块（圆角、边缘平滑与背景一致），每块按它在屏幕上的位置
 * 从模糊后的世界画面取样，alpha 乘覆盖率。模糊画面由 [BackdropRenderer]（各版本一份同 FQN 实现）
 * 在画界面之前准备；只含世界与手持物，先画的 HUD、其他面板透不出来。没准备好的帧只画背景。
 */
object BackdropGlass {

    /**
     * gui 界面的纯色遮罩（GuiCanvas 渲染组件期间设置）。玻璃取样的是遮罩之前的世界画面，
     * 在玻璃上按同一形状补画遮罩，才和周围一样暗。
     */
    @JvmStatic
    var canvasTint: Int? = null

    private val quads = GlassQuads()

    /** [radius] 为背景圆角（GUI 像素，已按组件尺寸截过）。 */
    fun paint(graphics: GuiGraphics, style: StyleRule, x: Int, y: Int, width: Int, height: Int, radius: Float) {
        val blur = BackdropFilter.radius(style)
        if (blur <= 0f) return
        val window = Minecraft.getInstance().window
        val scale = window.guiScale.toInt().coerceAtLeast(1)
        val level = BackdropFilter.level(blur * scale)
        BackdropFilter.request(level)
        if (BackdropRenderer.isReady()) {
            val w = width * scale
            val h = height * scale
            val a = GuiPose.toScreen(graphics, x.toFloat(), y.toFloat())
            val b = GuiPose.toScreen(graphics, (x + width).toFloat(), (y + height).toFloat())
            // 盒内物理像素 → 屏幕 GUI 坐标 → 帧缓冲纹理坐标（纹理自下而上，v 翻转）
            val stepX = (b.x - a.x) / w
            val stepY = (b.y - a.y) / h
            val toU = window.guiScale.toFloat() / window.width
            val toV = window.guiScale.toFloat() / window.height
            quads.clear()
            RoundedBox.forEachShapeSpan(w, h, radius * scale) { x0, y0, x1, y1, coverage ->
                quads.add(
                    x0, y0, x1, y1,
                    (a.x + x0 * stepX) * toU, 1f - (a.y + y0 * stepY) * toV,
                    (a.x + x1 * stepX) * toU, 1f - (a.y + y1 * stepY) * toV,
                    coverage
                )
            }
            GuiPose.push(graphics)
            GuiPose.translate(graphics, x.toFloat(), y.toFloat())
            if (scale != 1) GuiPose.scale(graphics, 1f / scale, 1f / scale)
            BackdropRenderer.draw(graphics, level, quads)
            GuiPose.pop(graphics)
        }
        canvasTint?.let { RoundedBox.paint(graphics, x, y, width, height, radius, 0f, it, null) }
    }

    /**
     * 要画的取样块，每块 [STRIDE] 个数：x0, y0, x1, y1（缩放到物理像素后的局部坐标），
     * u0, v0, u1, v1（模糊画面的纹理坐标），alpha（覆盖率）。渲染线程复用同一个实例。
     */
    class GlassQuads {
        var data = FloatArray(STRIDE * 64)
            private set
        var count = 0
            private set

        fun clear() {
            count = 0
        }

        fun add(x0: Int, y0: Int, x1: Int, y1: Int, u0: Float, v0: Float, u1: Float, v1: Float, alpha: Float) {
            if ((count + 1) * STRIDE > data.size) data = data.copyOf(data.size * 2)
            val o = count * STRIDE
            data[o] = x0.toFloat()
            data[o + 1] = y0.toFloat()
            data[o + 2] = x1.toFloat()
            data[o + 3] = y1.toFloat()
            data[o + 4] = u0
            data[o + 5] = v0
            data[o + 6] = u1
            data[o + 7] = v1
            data[o + 8] = alpha
            count++
        }

        companion object {
            const val STRIDE = 9
        }
    }
}
