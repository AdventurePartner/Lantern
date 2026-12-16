package org.lantern.uix.widget.tabs

import org.lantern.uix.style.StyleProperty
import org.lantern.uix.style.StyleRule

/** tabs 各部分的默认外观（近似 HeroUI primary 的暗色版），配置写的样式逐项盖在上面。 */
internal object TabStyles {

    val TABS = rule(
        StyleProperty.DISPLAY to "flex",
        StyleProperty.FLEX_DIRECTION to "column",
        StyleProperty.GAP to 4
    )

    /** 标签栏方向与 tabs 相反：tabs 竖排（默认）时标签栏横排在上，tabs 横排时标签栏竖排在侧边。 */
    fun list(vertical: Boolean) = rule(
        StyleProperty.DISPLAY to "flex",
        StyleProperty.FLEX_DIRECTION to if (vertical) "column" else "row",
        StyleProperty.ALIGN_ITEMS to "stretch",
        StyleProperty.GAP to 2,
        StyleProperty.PADDING to 2,
        StyleProperty.BACKGROUND to "#66000000",
        StyleProperty.BORDER_RADIUS to 6
    )

    val HEADER = StyleRule(
        mapOf(
            StyleProperty.DISPLAY to "flex",
            StyleProperty.FLEX_DIRECTION to "row",
            StyleProperty.ALIGN_ITEMS to "center",
            StyleProperty.JUSTIFY_CONTENT to "center",
            StyleProperty.GAP to 3,
            StyleProperty.PADDING_TOP to 3,
            StyleProperty.PADDING_BOTTOM to 3,
            StyleProperty.PADDING_LEFT to 8,
            StyleProperty.PADDING_RIGHT to 8,
            StyleProperty.COLOR to "#A0A0A0"
        ),
        mapOf(
            "hover" to rule(StyleProperty.COLOR to "#E0E0E0"),
            "selected" to rule(StyleProperty.COLOR to "#FFFFFF"),
            "disabled" to rule(StyleProperty.COLOR to "#555555")
        )
    )

    val INDICATOR = rule(
        StyleProperty.BACKGROUND to "#33FFFFFF",
        StyleProperty.BORDER_RADIUS to 4,
        StyleProperty.TRANSITION to "200ms"
    )

    val PANEL = rule(
        StyleProperty.DISPLAY to "flex",
        StyleProperty.FLEX_DIRECTION to "column",
        StyleProperty.GAP to 4
    )

    /** 标题文字跟着标签头的字号与字体（颜色由 TextRenderer 按标签头的当前状态取） */
    private val TITLE_KEYS = setOf(StyleProperty.FONT_SIZE, StyleProperty.FONT_FAMILY)

    private val SHORTHANDS = mapOf(
        StyleProperty.PADDING to listOf(
            StyleProperty.PADDING_TOP, StyleProperty.PADDING_RIGHT, StyleProperty.PADDING_BOTTOM, StyleProperty.PADDING_LEFT
        ),
        StyleProperty.MARGIN to listOf(
            StyleProperty.MARGIN_TOP, StyleProperty.MARGIN_RIGHT, StyleProperty.MARGIN_BOTTOM, StyleProperty.MARGIN_LEFT
        )
    )

    /**
     * 从左到右叠加；后面写了 `padding` / `margin` 简写时，前面的同类分项作废（同 CSS 简写重置分项），
     * 否则默认值里的 `padding-left` 会盖过配置写的 `padding`。
     */
    fun layer(vararg rules: StyleRule): StyleRule = rules.fold(StyleRule.EMPTY) { acc, next ->
        val reset = SHORTHANDS.filterKeys { it in next.properties }.values.flatten()
        val base = if (reset.isEmpty()) acc else acc.copy(properties = acc.properties - reset.toSet())
        base.merge(next)
    }

    fun title(header: StyleRule): StyleRule = StyleRule(header.properties.filterKeys { it in TITLE_KEYS })

    private fun rule(vararg pairs: Pair<StyleProperty, Any>) = StyleRule(mapOf(*pairs))
}
