package org.lantern.cache

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import org.bukkit.configuration.ConfigurationSection
import org.bukkit.configuration.file.YamlConfiguration

/**
 * worldImages.yml 的解析产物：模板表（下发 opcode 22 的 images 段）、
 * 服主自定义动画（yml 原样转 JSON 的 animations 段）与伤害数值配置。
 */
class WorldImageCache(data: YamlConfiguration) {

    /** 模板名 -> 模板字段（与协议 spawn 载荷同构，客户端逐字段解析）。 */
    val images: Map<String, JsonObject>

    /** 动画名 -> 动画定义（duration/loop/tracks 结构原样透传）。 */
    val animations: JsonObject

    val damage: Damage = Damage(data.getConfigurationSection("damage"))

    init {
        // getValues 直取直接子层：get/getConfigurationSection 按 '.' 拆路径，
        // 模板名或动画名带点的条目会静默取不到
        val imageMap = LinkedHashMap<String, JsonObject>()
        data.getConfigurationSection("images")?.getValues(false)?.forEach { (name, value) ->
            if (value is ConfigurationSection) imageMap[name] = sectionToJson(value)
        }
        images = imageMap

        val animObj = JsonObject()
        data.getConfigurationSection("animations")?.getValues(false)?.forEach { (name, value) ->
            anyToJson(value)?.let { animObj.add(name, it) }
        }
        animations = animObj
    }

    /**
     * 伤害数值（默认值与 worldImages.yml 出厂模板一致，模板节被删也能工作）。
     * 顶层设置就是 normal 样式（内置监听用它）；styles 里的样式逐项继承顶层、只写想改的项。
     * enabled 只管内置监听，经接口显示的数字不受影响
     */
    class Damage(section: ConfigurationSection?) {
        val enabled: Boolean = section?.getBoolean("enabled", true) ?: true

        /** 样式名 -> 样式，一定含 normal；styles 里另写 normal 等于在顶层上再改 */
        val styles: Map<String, DamageStyle>

        val normal: DamageStyle

        init {
            val base = DamageStyle("damage", section, null)
            val map = LinkedHashMap<String, DamageStyle>()
            map[NORMAL] = base
            // getValues 直取直接子层：样式名带点也能取到（同 images 段）
            section?.getConfigurationSection("styles")?.getValues(false)?.forEach { (name, value) ->
                if (value is ConfigurationSection) map[name] = DamageStyle("damage.styles.$name", value, base)
            }
            styles = map
            normal = map.getValue(NORMAL)
        }

        companion object {
            const val NORMAL = "normal"
        }
    }

    /** 一种伤害数字的样子。base 不为空时，section 里没写的项取 base 的值 */
    class DamageStyle(path: String, section: ConfigurationSection?, base: DamageStyle?) {

        /** 装载时试格式化一次：非法格式串不生效并告警，否则每次显示都抛异常刷日志 */
        val format: String = section?.stringOrNull("format")?.let { raw ->
            try {
                String.format(java.util.Locale.ROOT, raw, 1.0)
                raw
            } catch (e: Exception) {
                warn("$path.format '$raw' 不是合法的数值格式（${e.message}），这一项不生效")
                null
            }
        } ?: base?.format ?: "%.0f"

        /**
         * 把数字换成 characters.yml 登记的字符图标：依次对应 [DIGIT_SOURCE]，写 10 个时
         * 小数点保持原样；空 = 原版字体。长度不对整项作废并告警——错位映射会把 3 画成 4
         */
        val digits: String = section?.stringOrNull("digits")?.let { raw ->
            if (raw.isEmpty() || raw.length == 10 || raw.length == 11) {
                raw
            } else {
                warn("$path.digits 要写 10 个字符（0-9）或 11 个（0-9 加小数点），实际 ${raw.length} 个，这一项不生效")
                null
            }
        } ?: base?.digits ?: ""

        val color: String = section?.stringOrNull("color") ?: base?.color ?: "#FF5555"
        val shadow: Boolean = section?.takeIf { it.contains("shadow") }?.getBoolean("shadow") ?: base?.shadow ?: true
        val minDamage: Double = section?.doubleOrNull("min-damage") ?: base?.minDamage ?: 0.5
        val mergeMs: Long = section?.takeIf { it.contains("merge-ms") }?.getLong("merge-ms") ?: base?.mergeMs ?: 250L
        val radius: Double = section?.doubleOrNull("radius") ?: base?.radius ?: 48.0
        val firstPerson: Boolean = section?.takeIf { it.contains("first-person") }?.getBoolean("first-person")
            ?: base?.firstPerson ?: false
        val scale: Double = section?.doubleOrNull("scale") ?: base?.scale ?: 1.0
        val size: Double = section?.doubleOrNull("size") ?: base?.size ?: 0.4
        val animation: String = section?.stringOrNull("animation") ?: base?.animation ?: "damage_pop"

        /** 按 format 格式化，再按 digits 换字 */
        fun text(amount: Double): String {
            val formatted = String.format(java.util.Locale.ROOT, format, amount)
            if (digits.isEmpty()) return formatted
            val out = StringBuilder(formatted.length)
            for (c in formatted) {
                val index = DIGIT_SOURCE.indexOf(c)
                out.append(if (index in digits.indices) digits[index] else c)
            }
            return out.toString()
        }

        private companion object {
            const val DIGIT_SOURCE = "0123456789."

            fun ConfigurationSection.stringOrNull(key: String): String? =
                if (contains(key)) getString(key) else null

            fun ConfigurationSection.doubleOrNull(key: String): Double? =
                if (contains(key)) getDouble(key) else null

            // 不走 LanternPlugin.instance：解析时机可能早于插件实例就绪，且解耦后可纯 JVM 测试
            fun warn(message: String) {
                java.util.logging.Logger.getLogger("Lantern").warning("[Lantern] worldImages.yml $message")
            }
        }
    }

    companion object {
        /** yml 配置节 -> JsonObject：递归处理子节、列表（动画关键帧是 map 列表）与标量。 */
        private fun sectionToJson(section: ConfigurationSection): JsonObject {
            val obj = JsonObject()
            section.getValues(false).forEach { (key, value) ->
                anyToJson(value)?.let { obj.add(key, it) }
            }
            return obj
        }

        private fun anyToJson(value: Any?): JsonElement? = when (value) {
            is ConfigurationSection -> sectionToJson(value)
            is Map<*, *> -> JsonObject().apply {
                value.forEach { (k, v) -> anyToJson(v)?.let { add(k.toString(), it) } }
            }
            is List<*> -> com.google.gson.JsonArray().apply {
                value.forEach { v -> anyToJson(v)?.let(::add) }
            }
            is Number -> JsonPrimitive(value)
            is Boolean -> JsonPrimitive(value)
            is String -> JsonPrimitive(value)
            is Char -> JsonPrimitive(value)
            else -> null
        }
    }
}
