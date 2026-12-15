package org.lantern.uix.renderer.impl

import net.minecraft.client.gui.GuiGraphics
import org.lantern.uix.layout.LayoutCache
import org.lantern.uix.layout.LayoutEngine
import org.lantern.uix.renderer.BackgroundPainter
import org.lantern.uix.renderer.IWidgetRenderer
import org.lantern.uix.style.Background
import org.lantern.uix.style.StyleProperty
import org.lantern.uix.style.StyleRule
import org.lantern.uix.widget.button.ButtonWidgetImpl
import org.lantern.uix.util.ColorUtil
import org.lantern.uix.util.TextFace
import org.lantern.uix.util.TextLines

object ButtonRenderer : IWidgetRenderer<ButtonWidgetImpl> {

    private val DEFAULT_BACKGROUND = Background.Color(0xFF333333.toInt())

    override fun render(
        widget: ButtonWidgetImpl,
        style: StyleRule,
        graphics: GuiGraphics,
        mouseX: Int,
        mouseY: Int,
        delta: Float
    ) {
        if (!style.getBoolean(StyleProperty.VISIBLE)) return
        val face = TextFace.of(style)
        val rect = LayoutCache.findRect(widget)
        val x = rect?.x ?: style.getInt(StyleProperty.X)
        val y = rect?.y ?: style.getInt(StyleProperty.Y)
        val w = rect?.width ?: style.getInt(StyleProperty.WIDTH, LayoutEngine.DEFAULT_BUTTON_WIDTH)
        val h = rect?.height ?: style.getInt(StyleProperty.HEIGHT, LayoutEngine.controlHeight(face))

        BackgroundPainter.paint(graphics, style, x, y, w, h, DEFAULT_BACKGROUND)

        val colorHex = style.getString(StyleProperty.COLOR, "#ffffff")
        val color = ColorUtil.parseColor(colorHex, 0xFFFFFFFF.toInt())
        if (TextLines.isSingleLine(face, widget.text, 0)) {
            val textX = x + (w - face.width(widget.text)) / 2
            val textY = y + (h - face.lineHeight) / 2
            face.draw(graphics, widget.text, textX, textY, color)
            return
        }

        // 只认换行符、不按宽度折行（按钮默认宽 80，折行会改掉现有长按钮文字）；整块垂直居中，每行水平居中
        val lines = TextLines.layout(face, widget.text, 0)
        val top = y + (h - lines.size * face.lineHeight) / 2
        lines.forEachIndexed { index, line ->
            val lineX = x + (w - face.width(line)) / 2
            face.draw(graphics, line, lineX, top + index * face.lineHeight, color)
        }
    }
}
