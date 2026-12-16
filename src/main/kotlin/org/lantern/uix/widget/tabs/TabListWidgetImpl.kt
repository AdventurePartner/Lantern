package org.lantern.uix.widget.tabs

import org.lantern.uix.style.StyleProperty
import org.lantern.uix.widget.panel.PanelWidgetImpl

/** tabs 内部的标签栏：第一个子组件是指示器（先画，压在标签头下面），其后是各 tab 的标签头。 */
class TabListWidgetImpl(val tabs: TabsWidgetImpl) : PanelWidgetImpl("tab-list") {

    val indicator = TabIndicatorWidgetImpl(tabs)

    init {
        indicator.parent = this
        children.add(indicator)
    }

    /** 标签栏竖排：方向键用 ↑/↓ */
    val vertical: Boolean get() = style.getString(StyleProperty.FLEX_DIRECTION, "column") == "column"
}
