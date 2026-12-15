package org.lantern.uix.util

import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.Style
import net.minecraft.resources.ResourceLocation
import net.minecraft.util.FormattedCharSequence
import org.lantern.Lantern
import org.lantern.internal.asset.AssetSync
import org.lantern.platform.FontBridge
import org.lantern.platform.IdentifierBridge
import org.lantern.uix.renderer.GuiPose
import org.lantern.uix.style.StyleProperty
import org.lantern.uix.style.StyleRule
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.ceil
import kotlin.math.floor

/**
 * 组件文字的外观：`font-size`（行高，原版 9）与 `font-family`（字体 id）。
 * 量宽、折行、绘制都经它，布局测量与渲染用同一套尺寸。宽度按 GUI 像素向上取整。
 * 没写这两个键时 [plain] 为 true，调用方照旧按字符串画，画面与以前完全一致。
 */
class TextFace private constructor(
    val font: Font,
    val scale: Float,
    private val style: Style
) {

    val plain: Boolean get() = scale == 1f && style === Style.EMPTY

    /** 一行占的高度（GUI 像素） */
    val lineHeight: Int = ceil(font.lineHeight * scale).toInt()

    fun component(text: String): Component =
        if (style === Style.EMPTY) Component.literal(text) else Component.literal(text).withStyle(style)

    fun sequence(text: String): FormattedCharSequence = component(text).visualOrderText

    fun width(text: String): Int =
        if (plain) font.width(text) else scaled(font.splitter.stringWidth(component(text)))

    fun width(line: FormattedCharSequence): Int =
        if (scale == 1f) font.width(line) else scaled(font.splitter.stringWidth(line))

    /** 按宽度折行；[wrapWidth] 为 GUI 像素 */
    fun split(text: String, wrapWidth: Int): List<FormattedCharSequence> =
        font.split(component(text), unscaled(wrapWidth))

    /** [text] 从头开始放得进 [maxWidth] 的最长前缀（输入框的可见部分） */
    fun headByWidth(text: String, maxWidth: Int): String =
        if (plain) font.plainSubstrByWidth(text, maxWidth) else font.splitter.plainHeadByWidth(text, unscaled(maxWidth), style)

    fun draw(graphics: GuiGraphics, text: String, x: Int, y: Int, color: Int) {
        if (plain) {
            graphics.drawString(font, text, x, y, color, false)
        } else {
            draw(graphics, sequence(text), x, y, color)
        }
    }

    fun draw(graphics: GuiGraphics, line: FormattedCharSequence, x: Int, y: Int, color: Int) {
        if (scale == 1f) {
            graphics.drawString(font, line, x, y, color, false)
            return
        }
        GuiPose.push(graphics)
        GuiPose.translate(graphics, x.toFloat(), y.toFloat())
        GuiPose.scale(graphics, scale, scale)
        graphics.drawString(font, line, 0, 0, color, false)
        GuiPose.pop(graphics)
    }

    private fun scaled(width: Float): Int = ceil(width * scale - EPSILON).toInt()

    private fun unscaled(width: Int): Int = if (scale == 1f) width else floor(width / scale + EPSILON).toInt()

    companion object {
        /** 原版字体的行高；`font-size` 写这个值等于不缩放 */
        const val BASE_SIZE = 9f

        private const val EPSILON = 1e-4f

        private val PLAIN = ConcurrentHashMap<Float, TextFace>()
        private val fontIds = ConcurrentHashMap<String, Parsed>()
        private val warnedMissing = ConcurrentHashMap.newKeySet<String>()

        private class Parsed(val id: ResourceLocation?, val style: Style?)

        fun of(style: StyleRule): TextFace {
            val font = Minecraft.getInstance().font
            val scale = scaleOf(style)
            val fontStyle = fontStyle(style.getString(StyleProperty.FONT_FAMILY))
            if (fontStyle === Style.EMPTY) {
                val cached = PLAIN[scale]
                if (cached != null && cached.font === font) return cached
                return TextFace(font, scale, Style.EMPTY).also { PLAIN[scale] = it }
            }
            return TextFace(font, scale, fontStyle)
        }

        /** 字体换过（后台刷新或整包重载）：之前缺的字体可能已经有了，重新检查并告警 */
        fun onFontsReloaded() {
            warnedMissing.clear()
        }

        private fun scaleOf(style: StyleRule): Float {
            val size = when (val raw = style.get(StyleProperty.FONT_SIZE)) {
                is Number -> raw.toFloat()
                is String -> raw.trim().removeSuffix("px").trim().toFloatOrNull()
                else -> null
            } ?: return 1f
            return if (size > 0f) size / BASE_SIZE else 1f
        }

        /** 字体还没加载（资源在后台加载、或配置写错）时用默认字体，避免整段画成缺字方框 */
        private fun fontStyle(raw: String): Style {
            if (raw.isBlank()) return Style.EMPTY
            val parsed = fontIds.getOrPut(raw) {
                val id = try { IdentifierBridge.parse(raw.trim()) } catch (_: Exception) { null }
                if (id == null) Lantern.logger.warn("[Lantern] font-family '{}' 不是合法的字体 id（例如 lantern:smooth）", raw)
                Parsed(id, id?.let { FontBridge.withFont(Style.EMPTY, it) })
            }
            val id = parsed.id ?: return Style.EMPTY
            if (FontBridge.isLoaded(id)) return parsed.style ?: Style.EMPTY
            if (!AssetSync.isLoading && warnedMissing.add(raw)) {
                Lantern.logger.warn(
                    "[Lantern] 字体 '{}' 没有加载（缺 assets/{}/font/{}.json 或其中的字体文件），已改用默认字体",
                    raw, id.namespace, id.path
                )
            }
            return Style.EMPTY
        }
    }
}
