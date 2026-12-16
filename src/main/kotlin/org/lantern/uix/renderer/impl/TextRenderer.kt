package org.lantern.uix.renderer.impl

import net.minecraft.client.gui.GuiGraphics
import org.lantern.uix.hud.HudStatTokens
import org.lantern.uix.layout.LayoutCache
import org.lantern.uix.renderer.BackgroundPainter
import org.lantern.uix.renderer.IWidgetRenderer
import org.lantern.uix.style.StyleProperty
import org.lantern.uix.style.StyleRule
import org.lantern.uix.widget.IWidget
import org.lantern.uix.widget.tabs.TabHeaderWidgetImpl
import org.lantern.uix.widget.text.TextWidgetImpl
import org.lantern.uix.util.ColorUtil
import org.lantern.uix.util.TextFace
import org.lantern.uix.util.TextLines

object TextRenderer : IWidgetRenderer<TextWidgetImpl> {

    override fun render(
        widget: TextWidgetImpl,
        style: StyleRule,
        graphics: GuiGraphics,
        mouseX: Int,
        mouseY: Int,
        delta: Float
    ) {
        if (!style.getBoolean(StyleProperty.VISIBLE)) return
        val rect = LayoutCache.findRect(widget)
        val x = rect?.x ?: style.getInt(StyleProperty.X)
        val y = rect?.y ?: style.getInt(StyleProperty.Y)
        val face = TextFace.of(style)
        val text = HudStatTokens.resolve(widget.text)
        val colorHex = style.getString(StyleProperty.COLOR).ifEmpty { inheritedColor(widget) }
        val color = ColorUtil.parseColor(colorHex)
        // 参与布局时按排出来的宽度折行（flex 容器给的宽度或写的 width），与布局测量一致
        val wrapWidth = TextLines.wrapWidth(style, rect?.width)

        if (TextLines.isSingleLine(face, text, wrapWidth)) {
            val w = rect?.width ?: style.getInt(StyleProperty.WIDTH, face.width(text))
            val h = rect?.height ?: style.getInt(StyleProperty.HEIGHT, face.lineHeight)
            BackgroundPainter.paint(graphics, style, x, y, w, h)
            face.draw(graphics, text, x, y, color)
            return
        }

        val lines = TextLines.layout(face, text, wrapWidth)
        val w = rect?.width ?: style.getInt(StyleProperty.WIDTH, TextLines.width(face, lines))
        val h = rect?.height ?: style.getInt(StyleProperty.HEIGHT, lines.size * face.lineHeight)
        BackgroundPainter.paint(graphics, style, x, y, w, h)
        lines.forEachIndexed { index, line ->
            face.draw(graphics, line, x, y + index * face.lineHeight, color)
        }
    }

    /** 没写 color 的文字：在 tabs 标签头里跟着标签头当前状态的颜色（选中、悬停、禁用），其余为白色 */
    private fun inheritedColor(widget: IWidget): String {
        var current = widget.parent as? IWidget
        while (current != null) {
            if (current is TabHeaderWidgetImpl) return current.style.getString(StyleProperty.COLOR, DEFAULT_COLOR)
            current = current.parent as? IWidget
        }
        return DEFAULT_COLOR
    }

    private const val DEFAULT_COLOR = "#ffffff"
}
