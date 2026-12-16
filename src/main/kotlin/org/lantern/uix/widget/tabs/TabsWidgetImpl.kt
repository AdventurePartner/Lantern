package org.lantern.uix.widget.tabs

import org.lantern.uix.event.EventType
import org.lantern.uix.event.UiEvents
import org.lantern.uix.layout.LayoutCache
import org.lantern.uix.layout.LayoutOverrides
import org.lantern.uix.style.StyleProperty
import org.lantern.uix.style.StyleRule
import org.lantern.uix.widget.panel.PanelWidgetImpl
import java.lang.ref.WeakReference

/**
 * 选项卡容器：第一个子组件是内部的标签栏 [list]，其后每个子组件是一个 tab（面板），只显示选中的那个。
 * 外观来自 [rule]（含 list / header / indicator / panel 样式块），各部分的样式都由它与默认值合成。
 */
class TabsWidgetImpl : PanelWidgetImpl("tabs") {

    /** 节点解析出的整套样式；换了就重新合成各部分 */
    var rule: StyleRule = StyleRule.EMPTY
        set(value) {
            field = value
            restyle()
        }

    val list = TabListWidgetImpl(this)

    var selectedTab: TabWidgetImpl? = null
        private set

    override val events: List<EventType<*>>
        get() = EVENTS

    init {
        list.parent = this
        children.add(list)
        restyle()
    }

    val tabs: List<TabWidgetImpl> get() = children.filterIsInstance<TabWidgetImpl>()

    /** 选中键：tab 的 id，没写 id 时用序号（0 起） */
    fun keyOf(tab: TabWidgetImpl): String = tab.id.ifEmpty { tabs.indexOf(tab).toString() }

    fun find(key: String): TabWidgetImpl? = tabs.firstOrNull { keyOf(it) == key }

    /** 放到第 [index] 个 tab 的位置（null 或越界时放最后），标签头一起放进标签栏；还没有选中时选中它 */
    fun addTab(tab: TabWidgetImpl, index: Int? = null) {
        val previous = tab.parent as? TabsWidgetImpl
        // 同一个 tabs 里挪位置：保持选中
        val keepSelected = previous === this && selectedTab === tab
        previous?.removeTab(tab)
        val count = tabs.size
        val at = if (index == null || index !in 0..count) count else index
        tab.parent = this
        children.add(1 + at, tab)
        tab.header.parent = list
        list.children.add(1 + at, tab.header)
        applyStyles(tab)
        if (keepSelected || (selectedTab == null && !tab.disabled)) selectedTab = tab
    }

    /** 摘下 [tab] 与它的标签头；删的是选中的就改选相邻且没禁用的（不触发 change） */
    fun removeTab(tab: TabWidgetImpl) {
        val index = tabs.indexOf(tab)
        if (index < 0) return
        children.remove(tab)
        tab.parent = null
        list.children.remove(tab.header)
        tab.header.parent = null
        if (selectedTab === tab) {
            val rest = tabs
            selectedTab = rest.drop(index).firstOrNull { !it.disabled } ?: rest.take(index).lastOrNull { !it.disabled }
        }
    }

    /**
     * 选中 [tab]；[byUser] 为 true（点击、方向键）时通知 change，脚本写 `selected` 不通知，免得来回触发。
     * 返回选中是否变了。
     */
    fun select(tab: TabWidgetImpl, byUser: Boolean): Boolean {
        if (tab.parent !== this) return false
        if (byUser) lastUsed = WeakReference(this)
        if (tab === selectedTab) return false
        selectedTab = tab
        // 面板换了、标签头状态样式也换了
        LayoutCache.relayout(LayoutOverrides.rootOf(this))
        if (byUser) emit(CHANGE, keyOf(tab))
        return true
    }

    /** 配置里的 `selected`：对不上任何 tab 时选第一个没禁用的 */
    fun selectInitial(key: String?) {
        selectedTab = key?.let { find(it) } ?: tabs.firstOrNull { !it.disabled }
    }

    /** 方向键：从当前选中往 [step] 方向找下一个没禁用的，到头循环 */
    fun move(step: Int): Boolean {
        val all = tabs
        if (all.isEmpty()) return false
        val start = all.indexOf(selectedTab).takeIf { it >= 0 } ?: if (step > 0) -1 else all.size
        for (offset in 1..all.size) {
            val candidate = all[Math.floorMod(start + step * offset, all.size)]
            if (!candidate.disabled) return select(candidate, byUser = true)
        }
        return false
    }

    /** Home / End：第一个或最后一个没禁用的 */
    fun selectEdge(last: Boolean): Boolean {
        val all = if (last) tabs.asReversed() else tabs
        val target = all.firstOrNull { !it.disabled } ?: return false
        return select(target, byUser = true)
    }

    private fun restyle() {
        style = TabStyles.layer(TabStyles.TABS, rule.withoutBlocks())
        // tabs 横排（row）时标签栏竖在侧边
        val vertical = style.getString(StyleProperty.FLEX_DIRECTION, "column") == "row"
        list.style = TabStyles.layer(TabStyles.list(vertical), rule.block("list"))
        list.indicator.look = TabStyles.layer(TabStyles.INDICATOR, rule.block("indicator"))
        tabs.forEach { applyStyles(it) }
    }

    /** 面板 = 默认 ⊕ tabs 的 panel 块 ⊕ tab 自己的样式；标签头 = 默认 ⊕ tabs 的 header 块 ⊕ tab 的 header 块 */
    private fun applyStyles(tab: TabWidgetImpl) {
        tab.style = TabStyles.layer(TabStyles.PANEL, rule.block("panel"), tab.rule.withoutBlocks())
        tab.header.baseStyle = TabStyles.layer(TabStyles.HEADER, rule.block("header"), tab.rule.block("header"))
        tab.titleText?.style = TabStyles.title(tab.header.baseStyle)
    }

    companion object {
        /** gui 里方向键切换的对象：最近一次被点过（或用方向键切过）的 tabs */
        internal var lastUsed: WeakReference<TabsWidgetImpl>? = null

        /** 玩家切换了选中的 tab（点标签头、方向键；脚本写 `selected` 不触发），载荷是新 tab 的键 */
        val CHANGE = EventType<String>("change")

        private val EVENTS: List<EventType<*>> = UiEvents.BASE + CHANGE
    }
}
