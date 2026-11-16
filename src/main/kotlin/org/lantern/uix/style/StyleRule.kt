package org.lantern.uix.style

import com.google.gson.JsonObject

/**
 * Immutable set of resolved style properties for a single widget.
 * Use [merge] to layer one rule on top of another (other wins on conflict).
 */
data class StyleRule(val properties: Map<StyleProperty, Any> = emptyMap()) {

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

    /** Returns a new rule with [other]'s properties overriding this rule's. */
    fun merge(other: StyleRule): StyleRule =
        StyleRule(properties + other.properties)

    companion object {
        val EMPTY = StyleRule()

        fun fromJson(obj: JsonObject): StyleRule {
            val map = mutableMapOf<StyleProperty, Any>()
            obj.entrySet().forEach { (key, value) ->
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
            return StyleRule(map)
        }
    }
}
