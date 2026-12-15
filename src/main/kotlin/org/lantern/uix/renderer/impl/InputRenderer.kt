package org.lantern.uix.renderer.impl

import net.minecraft.client.gui.GuiGraphics
import org.lantern.uix.layout.LayoutCache
import org.lantern.uix.layout.LayoutEngine
import org.lantern.uix.renderer.BackgroundPainter
import org.lantern.uix.renderer.IWidgetRenderer
import org.lantern.uix.style.Background
import org.lantern.uix.style.StyleProperty
import org.lantern.uix.style.StyleRule
import org.lantern.uix.widget.input.InputWidgetImpl
import org.lantern.uix.util.ColorUtil
import org.lantern.uix.util.TextFace

object InputRenderer : IWidgetRenderer<InputWidgetImpl> {

    private const val PADDING = 4
    private const val MASK_CHAR = '*'
    private val DEFAULT_BACKGROUND = Background.Color(0xFF1A1A1A.toInt())

    // 默认 1px 边框，聚焦时变蓝；写了 border-color 时两种状态都用它
    private val BORDER_FOCUSED = BackgroundPainter.Border(1f, 0xFF5588FF.toInt())
    private val BORDER_IDLE = BackgroundPainter.Border(1f, 0xFF555555.toInt())

    override fun render(
        widget: InputWidgetImpl,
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
        val w = rect?.width ?: style.getInt(StyleProperty.WIDTH, LayoutEngine.DEFAULT_INPUT_WIDTH)
        val h = rect?.height ?: style.getInt(StyleProperty.HEIGHT, LayoutEngine.controlHeight(face))

        val border = if (widget.focused) BORDER_FOCUSED else BORDER_IDLE
        BackgroundPainter.paint(graphics, style, x, y, w, h, DEFAULT_BACKGROUND, border)

        val textY = y + (h - face.lineHeight) / 2
        val maxTextWidth = w - PADDING * 2

        if (widget.value.isEmpty() && !widget.focused) {
            val phHex = style.getString(StyleProperty.PLACEHOLDER_COLOR, "#888888")
            val phColor = ColorUtil.parseColor(phHex, 0xFF888888.toInt())
            val ph = face.headByWidth(widget.placeholder, maxTextWidth)
            face.draw(graphics, ph, x + PADDING, textY, phColor)
        } else {
            // 遮罩与原文逐字对应，光标与滚动位置不用换算
            val shown = if (widget.password) MASK_CHAR.toString().repeat(widget.value.length) else widget.value
            syncViewStart(widget, shown, face, maxTextWidth)

            val displayText = face.headByWidth(shown.substring(widget.viewStart), maxTextWidth)
            val colorHex = style.getString(StyleProperty.COLOR, "#ffffff")
            val color = ColorUtil.parseColor(colorHex, 0xFFFFFFFF.toInt())
            face.draw(graphics, displayText, x + PADDING, textY, color)

            // Blinking cursor when focused
            if (widget.focused && (System.currentTimeMillis() / 500) % 2 == 0L) {
                val visibleCursor = (widget.cursorPos - widget.viewStart).coerceIn(0, displayText.length)
                val cursorX = x + PADDING + face.width(displayText.substring(0, visibleCursor))
                graphics.fill(cursorX, textY - 1, cursorX + 1, textY + face.lineHeight + 1, color)
            }
        }
    }

    /**
     * Adjusts [widget.viewStart] so the cursor always stays within the visible text area.
     */
    private fun syncViewStart(widget: InputWidgetImpl, shown: String, face: TextFace, maxWidth: Int) {
        if (widget.cursorPos < widget.viewStart) {
            widget.viewStart = widget.cursorPos
        }
        while (widget.viewStart < widget.cursorPos) {
            val visible = face.headByWidth(shown.substring(widget.viewStart), maxWidth)
            if (widget.cursorPos <= widget.viewStart + visible.length) break
            widget.viewStart++
        }
    }
}
