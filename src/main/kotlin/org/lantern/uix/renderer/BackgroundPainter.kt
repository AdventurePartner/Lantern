package org.lantern.uix.renderer

import net.minecraft.client.gui.GuiGraphics
import org.lantern.uix.backdrop.BackdropGlass
import org.lantern.uix.renderer.impl.ImageRenderer
import org.lantern.uix.style.Background
import org.lantern.uix.style.StyleProperty
import org.lantern.uix.style.StyleRule
import org.lantern.uix.util.ColorUtil

object BackgroundPainter {

    /** 组件自带的描边（如 input 的 1px 边框）；style 写了 `border-width` / `border-color` 时逐项覆盖。 */
    data class Border(val width: Float, val color: Int)

    private const val DEFAULT_BORDER_COLOR = 0xFFFFFFFF.toInt()

    /**
     * 按 style 画组件背景与描边：`background` 未配置时画该组件的 [default]；
     * `border-radius` 只对纯色背景与描边生效，贴图背景和组件自带外观仍是直角。
     * 写了 `backdrop-filter` 时先按同一圆角垫一层毛玻璃。
     */
    fun paint(
        graphics: GuiGraphics,
        style: StyleRule,
        x: Int,
        y: Int,
        width: Int,
        height: Int,
        default: Background = Background.None,
        defaultBorder: Border? = null
    ) {
        if (width <= 0 || height <= 0) return
        val background = Background.resolve(style, default)
        val radius = radius(style, width, height)
        val border = border(style, defaultBorder)
        BackdropGlass.paint(graphics, style, x, y, width, height, radius)
        if (radius <= 0f && border == null) {
            paint(graphics, background, x, y, width, height)
            return
        }
        val fill = (background as? Background.Color)?.argb
        if (fill == null) paint(graphics, background, x, y, width, height)
        RoundedBox.paint(graphics, x, y, width, height, radius, border?.width ?: 0f, fill, border?.color)
    }

    fun paint(graphics: GuiGraphics, background: Background, x: Int, y: Int, width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        when (background) {
            Background.None -> Unit
            is Background.Color -> graphics.fill(x, y, x + width, y + height, background.argb)
            is Background.Image -> ImageRenderer.drawTexture(graphics, background.texture, x, y, width, height)
            is Background.Custom -> background.draw(graphics, x, y, width, height)
        }
    }

    /** `border-radius`：GUI 像素，或 `"50%"`（按短边算）；超过短边一半时按一半画。 */
    private fun radius(style: StyleRule, width: Int, height: Int): Float {
        val raw = style.get(StyleProperty.BORDER_RADIUS) ?: return 0f
        val shorter = minOf(width, height)
        val value = when (raw) {
            is Number -> raw.toFloat()
            is String -> {
                val text = raw.trim()
                if (text.endsWith("%")) {
                    (text.dropLast(1).trim().toFloatOrNull() ?: return 0f) * shorter / 100f
                } else {
                    text.removeSuffix("px").trim().toFloatOrNull() ?: return 0f
                }
            }
            else -> return 0f
        }
        return value.coerceIn(0f, shorter / 2f)
    }

    /**
     * 宽度：写了 `border-width` 用它，否则用组件自带描边的宽度，再否则写了 `border-color` 时为 1。
     * 颜色：写了有效的 `border-color` 用它，否则用组件自带颜色，再否则白色。宽度为 0 时不画。
     */
    private fun border(style: StyleRule, default: Border?): Border? {
        val color = style.getString(StyleProperty.BORDER_COLOR).takeIf { it.isNotBlank() }
            ?.let { ColorUtil.tryParseColor(it) }
        val width = when (val raw = style.get(StyleProperty.BORDER_WIDTH)) {
            is Number -> raw.toFloat()
            is String -> raw.trim().removeSuffix("px").trim().toFloatOrNull()
            else -> null
        } ?: default?.width ?: if (color != null) 1f else 0f
        if (width <= 0f) return null
        return Border(width, color ?: default?.color ?: DEFAULT_BORDER_COLOR)
    }
}
