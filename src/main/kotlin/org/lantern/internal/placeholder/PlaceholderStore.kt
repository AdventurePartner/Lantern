package org.lantern.internal.placeholder

import org.lantern.uix.layout.LayoutCache
import org.lantern.uix.widget.ITextHolder
import org.lantern.uix.widget.entity.EntityWidgetImpl
import org.lantern.uix.widget.IWidget
import org.lantern.uix.IComponent

/**
 * Client-side store that manages PlaceholderAPI text replacement for UI screens.
 *
 * On the first [update] call for a given screen, the widget tree is traversed
 * to discover all [ITextHolder] texts, widget tooltips and entity-widget sources that contain `%`
 * characters. Each original string is captured as a *template*. Subsequent
 * updates simply perform string replacement against these templates.
 *
 * Thread safety: all calls happen on the render thread (via NetworkParser),
 * and the renderers read `widget.text` / `widget.tooltip` on the same thread — no races.
 */
object PlaceholderStore {

    /** screenId → list of (templateText, setter) */
    private val bindings = mutableMapOf<String, MutableList<Binding>>()

    /** screenId → 最近一次下发的取值（界面脚本 `ui.placeholder` 读它） */
    private val latest = mutableMapOf<String, Map<String, String>>()

    private class Binding(val owner: IWidget, val template: String, val apply: (String) -> Unit)

    /**
     * Apply placeholder values to all text / button texts and tooltips in the given screen.
     *
     * @param screenId   the screen identifier (from YAML `id` field)
     * @param rootWidget the root widget of the screen's widget tree
     * @param values     resolved placeholder map, e.g. {"%player_name%" → "Steve"}
     */
    fun update(screenId: String, rootWidget: IWidget, values: Map<String, String>) {
        latest[screenId] = HashMap(values)
        val holders = bindings.getOrPut(screenId) {
            mutableListOf<Binding>().also { list ->
                collectBindings(rootWidget, list)
            }
        }

        for (binding in holders) {
            var resolved = binding.template
            for ((key, value) in values) {
                resolved = resolved.replace(key, value)
            }
            binding.apply(resolved)
        }
        // 文字长短变了：折行与 flex 排列跟着重算，后面的兄弟组件随之挪动
        if (holders.isNotEmpty()) LayoutCache.relayout(rootWidget)
    }

    /** 界面最近一次收到的变量值；没声明或还没刷新过时为 null。 */
    fun valueOf(screenId: String, key: String): String? = latest[screenId]?.get(key)

    /**
     * 界面脚本改了 [widget] 的文字或提示：它不再按模板刷新，否则下一次变量刷新会把脚本写的内容盖掉。
     * 还没收到过变量的界面没有模板，不用处理（首次刷新时按脚本改过的内容建模板）。
     */
    fun release(widget: IWidget) {
        bindings.values.forEach { list -> list.removeAll { it.owner === widget } }
    }

    private fun collectBindings(component: IComponent, out: MutableList<Binding>) {
        if (component is IWidget && component is ITextHolder && component.text.contains('%')) {
            out.add(Binding(component, component.text) { component.text = it })
        }
        if (component is IWidget && component.tooltip.contains('%')) {
            out.add(Binding(component, component.tooltip) { component.tooltip = it })
        }
        // 纸娃娃的 entity 也能写变量（目标玩家的 UUID 或名字）
        if (component is EntityWidgetImpl && component.source.contains('%')) {
            out.add(Binding(component, component.source) { component.source = it })
        }
        for (child in component.getChildren()) {
            collectBindings(child, out)
        }
    }

    /**
     * Clear all cached bindings. Must be called when screens are re-parsed
     * (e.g. on Packet 5 re-delivery after /lantern reload).
     */
    fun clear() {
        bindings.clear()
        latest.clear()
    }
}
