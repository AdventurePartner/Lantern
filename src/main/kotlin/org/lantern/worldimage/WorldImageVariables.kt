package org.lantern.worldimage

import com.google.gson.JsonObject
import org.lantern.Lantern
import java.util.UUID

/**
 * 实体变量表（opcode 31）：挂在实体上的世界图片文字里 `%键%` 的取值，按实体 UUID 分表。
 *
 * 变量与图片各自下发、互不依赖先后：文字每帧现替换，先到的变量等图片到了自然生效，
 * 只改变量也不用重发图片（称号的循环动画不会重播）。实体离场不清——它还可能走回来，
 * 而服务端对已同步过的观察者不会重发；断线时随 [WorldImageManager.clear] 一起清空。
 * 收包已调度到主线程，渲染也在主线程，不需要并发容器。
 */
object WorldImageVariables {

    private val tables = HashMap<UUID, HashMap<String, String>>()

    fun handle(obj: JsonObject) {
        val raw = obj.get("uuid")?.takeIf { it.isJsonPrimitive }?.asString
        val uuid = raw?.let { runCatching { UUID.fromString(it) }.getOrNull() }
        if (uuid == null) {
            Lantern.logger.warn("[Lantern] world image variables: uuid 缺失或非法 '{}'，丢弃", raw)
            return
        }
        if (obj.get("reset")?.takeIf { it.isJsonPrimitive }?.asBoolean == true) tables.remove(uuid)
        obj.get("clear")?.takeIf { it.isJsonArray }?.asJsonArray?.forEach { key ->
            if (key.isJsonPrimitive) tables[uuid]?.remove(key.asString)
        }
        obj.get("values")?.takeIf { it.isJsonObject }?.asJsonObject?.entrySet()?.forEach { (key, value) ->
            if (!value.isJsonPrimitive) return@forEach
            tables.getOrPut(uuid) { HashMap() }[key] = value.asString
        }
        if (tables[uuid]?.isEmpty() == true) tables.remove(uuid)
    }

    fun get(uuid: UUID, key: String): String? = tables[uuid]?.get(key)

    fun clear() {
        tables.clear()
    }
}
