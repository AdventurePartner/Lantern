package org.lantern.worldimage

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import java.util.UUID

/**
 * 挂载实例（opcode 23 spawn 的一项）的组装与取字段，纯函数、不碰 Bukkit 运行时。
 *
 * 实例 = 覆盖项 + id + template + bind.entity，客户端按「实例 > 模板 > 默认」逐项合并；
 * 不写 age，客户端把绑定实体的无寿命实例当常驻（由 [AttachedImages] 负责撤下）。
 */
object AttachedImageJson {

    /** 登记表自己管的键，覆盖项里写了也会被忽略 */
    val RESERVED: Set<String> = setOf("id", "template", "bind", "age")

    fun id(entity: UUID, slot: String): String = "attach-$entity-$slot"

    fun instance(entity: UUID, slot: String, template: String, overrides: JsonObject?): JsonObject {
        val json = JsonObject()
        overrides?.entrySet()?.forEach { (key, value) ->
            if (key !in RESERVED) json.add(key, value.deepCopy())
        }
        json.addProperty("id", id(entity, slot))
        json.addProperty("template", template)
        val bind = JsonObject()
        bind.addProperty("entity", entity.toString())
        json.add("bind", bind)
        return json
    }

    /** 实际显示的文字：实例覆盖 > 模板 */
    fun text(instance: JsonObject, template: JsonObject?): String? =
        primitive(instance, "text") ?: template?.let { primitive(it, "text") }

    /**
     * 接口传进来的覆盖项转 JSON：字符串、数字、布尔原样；集合与数组转 JSON 数组（offset、rot 用）；
     * null 跳过；其余类型按 toString 当字符串
     */
    fun overrides(values: Map<String, Any?>): JsonObject {
        val json = JsonObject()
        values.forEach { (key, value) -> toJson(value)?.let { json.add(key, it) } }
        return json
    }

    private fun toJson(value: Any?): JsonElement? = when (value) {
        null -> null
        is JsonElement -> value.deepCopy()
        is String -> JsonPrimitive(value)
        is Number -> JsonPrimitive(value)
        is Boolean -> JsonPrimitive(value)
        is DoubleArray -> JsonArray().also { array -> value.forEach(array::add) }
        is FloatArray -> JsonArray().also { array -> value.forEach(array::add) }
        is IntArray -> JsonArray().also { array -> value.forEach(array::add) }
        is Array<*> -> JsonArray().also { array -> value.forEach { item -> toJson(item)?.let(array::add) } }
        is Iterable<*> -> JsonArray().also { array -> value.forEach { item -> toJson(item)?.let(array::add) } }
        else -> JsonPrimitive(value.toString())
    }

    private fun primitive(obj: JsonObject, key: String): String? =
        obj.get(key)?.takeIf { it.isJsonPrimitive }?.asString
}
