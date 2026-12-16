package org.lantern.uix.style

import com.google.gson.JsonObject

/**
 * Immutable set of resolved style properties for a single widget.
 * Use [merge] to layer one rule on top of another (other wins on conflict).
 *
 * [blocks] 是嵌套的样式块（名字见 [BLOCK_NAMES]）：tabs 的各部分（list / header / indicator / panel）
 * 与标签头的状态（hover / selected / disabled），值的写法与普通样式相同。
 */
data class StyleRule(
    val properties: Map<StyleProperty, Any> = emptyMap(),
    val blocks: Map<String, StyleRule> = emptyMap()
) {

    fun get(property: StyleProperty): Any? = properties[property]

    inline fun <reified T> getAs(property: StyleProperty): T? = get(property) as? T

    fun getInt(property: StyleProperty, default: Int = 0): Int =
        (get(property) as? Number)?.toInt() ?: default

    fun getFloat(property: StyleProperty, default: Float = 0f): Float =
        (get(property) as? Number)?.toFloat() ?: default

    fun getString(property: StyleProperty, default: String = ""): String =
        get(property) as? String ?: default

    fun getBoolean(property: StyleProperty, default: Boolean = true): Boolean =
        get(property) as? Boolean ?: default

    /**
     * 长度值：数字按像素，`"50%"` 按 [percentBase] 的百分比；[percentBase] 为 null（父尺寸不确定）时百分比按未设置处理。
     * 未设置、写错或结果不为正时返回 null。
     */
    fun getLength(property: StyleProperty, percentBase: Int?): Int? {
        val resolved = when (val value = get(property) ?: return null) {
            is Number -> value.toInt()
            is String -> {
                val text = value.trim()
                if (text.endsWith("%")) {
                    val percent = text.dropLast(1).trim().toDoubleOrNull() ?: return null
                    (percentBase ?: return null) * percent / 100.0
                } else {
                    text.removeSuffix("px").trim().toDoubleOrNull() ?: return null
                }.toInt()
            }
            else -> return null
        }
        return resolved.takeIf { it > 0 }
    }

    /** 名为 [name] 的样式块，没写时为空规则。 */
    fun block(name: String): StyleRule = blocks[name] ?: EMPTY

    /** 只留本层属性，去掉样式块。 */
    fun withoutBlocks(): StyleRule = if (blocks.isEmpty()) this else StyleRule(properties)

    /** Returns a new rule with [other]'s properties overriding this rule's；同名样式块逐项合并。 */
    fun merge(other: StyleRule): StyleRule {
        if (blocks.isEmpty() && other.blocks.isEmpty()) return StyleRule(properties + other.properties)
        val merged = blocks.toMutableMap()
        other.blocks.forEach { (name, rule) -> merged[name] = merged[name]?.merge(rule) ?: rule }
        return StyleRule(properties + other.properties, merged)
    }

    companion object {
        val EMPTY = StyleRule()

        /** 能写成嵌套对象的样式块名；其他对象值照旧丢弃。 */
        val BLOCK_NAMES = setOf("list", "header", "indicator", "panel", "hover", "selected", "disabled")

        fun fromJson(obj: JsonObject): StyleRule {
            val map = mutableMapOf<StyleProperty, Any>()
            val blocks = mutableMapOf<String, StyleRule>()
            obj.entrySet().forEach { (key, value) ->
                if (value.isJsonObject) {
                    if (key in BLOCK_NAMES) blocks[key] = fromJson(value.asJsonObject)
                    return@forEach
                }
                val prop = StyleProperty.fromKey(key) ?: return@forEach
                val parsed: Any = when {
                    value.isJsonPrimitive -> {
                        val prim = value.asJsonPrimitive
                        when {
                            prim.isBoolean -> prim.asBoolean
                            prim.isNumber -> prim.asDouble
                            else -> prim.asString
                        }
                    }
                    else -> return@forEach
                }
                map[prop] = parsed
            }
            return StyleRule(map, blocks)
        }
    }
}
