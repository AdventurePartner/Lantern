package org.lantern.uix.widget.tabs

import org.lantern.uix.style.StyleRule
import org.lantern.uix.widget.panel.PanelWidgetImpl
import org.lantern.uix.widget.text.TextWidgetImpl

/**
 * 一个选项卡：自身就是面板（`children` 是面板内容），没选中时按 `display: none` 处理；
 * 标签头 [header] 放在所属 tabs 的标签栏里。
 */
class TabWidgetImpl : PanelWidgetImpl("tab") {

    /** 节点自己的样式：顶层属性作用于面板，header 块只作用于本标签头；放进 tabs 时与 tabs 的样式合成 */
    var rule: StyleRule = StyleRule.EMPTY

    val header = TabHeaderWidgetImpl(this)

    /** `title` 生成的标签头文字；字号、字体跟着标签头样式走 */
    internal var titleText: TextWidgetImpl? = null

    var disabled: Boolean = false

    val tabs: TabsWidgetImpl? get() = parent as? TabsWidgetImpl

    val isSelected: Boolean get() = tabs?.selectedTab === this

    /** 没写 header 节点时用一段文字当标签头 */
    fun setTitle(text: String) {
        val title = TextWidgetImpl(text = text)
        title.parent = header
        header.children.add(title)
        titleText = title
    }
}
