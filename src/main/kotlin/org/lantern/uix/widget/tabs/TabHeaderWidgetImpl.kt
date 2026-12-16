package org.lantern.uix.widget.tabs

import org.lantern.uix.event.MouseEvent
import org.lantern.uix.layout.LayoutCache
import org.lantern.uix.layout.LayoutOverrides
import org.lantern.uix.style.StatefulStyle
import org.lantern.uix.style.StyleProperty
import org.lantern.uix.style.StyleRule
import org.lantern.uix.widget.panel.PanelWidgetImpl

/**
 * tab 的标签头（tabs 内部组件，在标签栏里）：子组件是配置写的 header 节点或 `title` 生成的文字。
 * [style] 是 [baseStyle] 叠上当前状态的样式块：hover（未选中且未禁用时）→ selected → disabled。
 */
class TabHeaderWidgetImpl(val tab: TabWidgetImpl) : PanelWidgetImpl("tab-header"), StatefulStyle {

    override var baseStyle: StyleRule = StyleRule.EMPTY
        set(value) {
            field = value
            cached = null
        }

    private var cached: StyleRule? = null
    private var cachedState = -1

    override var style: StyleRule
        get() {
            val state = state()
            cached?.let { if (cachedState == state) return it }
            return compose(state).also {
                cached = it
                cachedState = state
            }
        }
        set(value) {
            baseStyle = value
        }

    /** 先跑挂上来的 click 处理器（脚本 consume 了就不切换），再选中本 tab；禁用时只吞掉点击 */
    override fun dispatchClick(event: MouseEvent) {
        super.dispatchClick(event)
        if (event.consumed || event.button != 0) return
        if (!tab.disabled) tab.tabs?.select(tab, byUser = true)
        event.consume()
    }

    override fun dispatchMouseEnter(event: MouseEvent) {
        super.dispatchMouseEnter(event)
        relayoutIfHoverResizes()
    }

    override fun dispatchMouseLeave(event: MouseEvent) {
        super.dispatchMouseLeave(event)
        relayoutIfHoverResizes()
    }

    private fun state(): Int =
        (if (hovered) HOVER else 0) or (if (tab.isSelected) SELECTED else 0) or (if (tab.disabled) DISABLED else 0)

    private fun compose(state: Int): StyleRule {
        var rule = baseStyle.withoutBlocks()
        if (state and HOVER != 0 && state and (SELECTED or DISABLED) == 0) rule = rule.merge(baseStyle.block("hover").withoutBlocks())
        if (state and SELECTED != 0) rule = rule.merge(baseStyle.block("selected").withoutBlocks())
        if (state and DISABLED != 0) rule = rule.merge(baseStyle.block("disabled").withoutBlocks())
        return rule
    }

    /** hover 块改了尺寸类样式（padding 等）时悬停要重排；只改颜色、背景、描边的不用 */
    private fun relayoutIfHoverResizes() {
        if (baseStyle.block("hover").properties.keys.any { it !in PAINT_ONLY }) {
            LayoutCache.relayout(LayoutOverrides.rootOf(this))
        }
    }

    private companion object {
        const val HOVER = 1
        const val SELECTED = 2
        const val DISABLED = 4

        val PAINT_ONLY = setOf(
            StyleProperty.COLOR,
            StyleProperty.BACKGROUND,
            StyleProperty.BORDER_RADIUS,
            StyleProperty.BORDER_WIDTH,
            StyleProperty.BORDER_COLOR,
            StyleProperty.BACKDROP_FILTER,
            StyleProperty.OPACITY
        )
    }
}
