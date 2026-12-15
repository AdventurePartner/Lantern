package org.lantern.uix.style

import com.google.gson.JsonObject

/**
 * Named collection of [StyleRule]s, equivalent to a CSS stylesheet.
 * Rules are looked up by name (e.g. "btn-primary") and can be merged with inline styles.
 */
class StyleSheet(private val rules: Map<String, StyleRule> = emptyMap()) {

    fun get(name: String): StyleRule = rules[name] ?: StyleRule.EMPTY

    /** `style-ref` 的多个名字从左到右叠加，后面的覆盖前面的同名设置；认不出的名字跳过 */
    fun resolve(names: List<String>): StyleRule =
        names.fold(StyleRule.EMPTY) { acc, name -> acc.merge(get(name)) }

    /** 把 [other] 叠在本表上面：同名样式逐项合并，[other] 的设置优先（全局样式 + 界面自己的 styles） */
    fun cascade(other: StyleSheet): StyleSheet {
        if (other.rules.isEmpty()) return this
        if (rules.isEmpty()) return other
        val merged = rules.toMutableMap()
        other.rules.forEach { (name, rule) -> merged[name] = merged[name]?.merge(rule) ?: rule }
        return StyleSheet(merged)
    }

    companion object {
        val EMPTY = StyleSheet()

        fun fromJson(stylesObj: JsonObject): StyleSheet {
            val rules = mutableMapOf<String, StyleRule>()
            stylesObj.entrySet().forEach { (name, value) ->
                if (value.isJsonObject) {
                    rules[name] = StyleRule.fromJson(value.asJsonObject)
                }
            }
            return StyleSheet(rules)
        }
    }
}
