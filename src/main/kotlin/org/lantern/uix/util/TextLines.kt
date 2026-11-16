package org.lantern.uix.util

import net.minecraft.client.gui.Font
import net.minecraft.network.chat.Component
import net.minecraft.util.FormattedCharSequence
import org.lantern.uix.style.StyleProperty
import org.lantern.uix.style.StyleRule

/**
 * 多行文字（text、button、tooltip 共用）：`\n` 是硬换行，配置里的 `|` 块和列表写法到客户端都是 `\n`。
 * 每个硬换行段的格式互不影响，`§` 颜色不跨行延续（同物品 lore）；按宽度折出来的行延续所在段的格式。
 */
object TextLines {

    private val LINE_BREAK = Regex("\r?\n")

    fun split(text: String): List<String> = text.split(LINE_BREAK)

    /** tooltip 的各行。 */
    fun components(text: String): List<Component> = split(text).map { Component.literal(it) }

    fun isNoWrap(style: StyleRule): Boolean = style.getString(StyleProperty.WHITE_SPACE) == "nowrap"

    /**
     * text 的折行宽度：`white-space: nowrap` 时为 0（只认硬换行）；否则取 [width]（布局给出的宽度），
     * 没参与布局时取样式的 width，都没有时为 0。
     */
    fun wrapWidth(style: StyleRule, width: Int? = null): Int {
        if (isNoWrap(style)) return 0
        return (width ?: style.getInt(StyleProperty.WIDTH)).coerceAtLeast(0)
    }

    /** 没有硬换行、也不用折行：调用方照旧按字符串画一行，单行文字的绘制与以前完全一致。 */
    fun isSingleLine(font: Font, text: String, wrapWidth: Int): Boolean =
        text.indexOf('\n') < 0 && (wrapWidth <= 0 || font.width(text) <= wrapWidth)

    /** 按硬换行拆段，[wrapWidth] > 0 时每段再按宽度折行；空段保留为空行。 */
    fun layout(font: Font, text: String, wrapWidth: Int): List<FormattedCharSequence> =
        split(text).flatMap { line ->
            when {
                line.isEmpty() -> listOf(FormattedCharSequence.EMPTY)
                wrapWidth > 0 -> font.split(Component.literal(line), wrapWidth).ifEmpty { listOf(FormattedCharSequence.EMPTY) }
                else -> listOf(Component.literal(line).visualOrderText)
            }
        }

    fun width(font: Font, lines: List<FormattedCharSequence>): Int = lines.maxOfOrNull { font.width(it) } ?: 0

    /**
     * 文字最窄能压到多宽（flex 横排压缩的下限）：空格隔开的词不拆开，中日韩文字逐字可断。
     * 比这还窄时原版折行也会把词逐字断开，只是不好看，所以不往下压。
     */
    fun minContentWidth(font: Font, text: String): Int {
        var widest = 0
        for (line in split(text)) {
            for (word in line.split(' ')) {
                var segmentStart = 0
                var i = 0
                while (i < word.length) {
                    val codePoint = word.codePointAt(i)
                    val next = i + Character.charCount(codePoint)
                    if (isBreakableChar(codePoint)) {
                        if (i > segmentStart) widest = maxOf(widest, font.width(word.substring(segmentStart, i)))
                        widest = maxOf(widest, font.width(word.substring(i, next)))
                        segmentStart = next
                    }
                    i = next
                }
                if (segmentStart < word.length) widest = maxOf(widest, font.width(word.substring(segmentStart)))
            }
        }
        return widest
    }

    private fun isBreakableChar(codePoint: Int): Boolean {
        if (Character.isIdeographic(codePoint)) return true
        return when (Character.UnicodeScript.of(codePoint)) {
            Character.UnicodeScript.HIRAGANA,
            Character.UnicodeScript.KATAKANA,
            Character.UnicodeScript.HANGUL -> true
            else -> when (Character.UnicodeBlock.of(codePoint)) {
                Character.UnicodeBlock.CJK_SYMBOLS_AND_PUNCTUATION,
                Character.UnicodeBlock.HALFWIDTH_AND_FULLWIDTH_FORMS -> true
                else -> false
            }
        }
    }
}
