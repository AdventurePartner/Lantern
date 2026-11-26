package org.lantern.core.animgraph.def

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive

/**
 * YAML 加载结果（SnakeYAML 的 Map / List / 标量）转 json 树。
 * common-core 不依赖 SnakeYAML：服务端自己加载 yml，再交给这里转换
 */
object YamlJson {

    fun toJson(value: Any?): JsonElement = when (value) {
        null -> JsonNull.INSTANCE
        is JsonElement -> value
        is Map<*, *> -> JsonObject().also { obj ->
            for ((k, v) in value) obj.add(k.toString(), toJson(v))
        }
        is Iterable<*> -> JsonArray().also { arr -> value.forEach { arr.add(toJson(it)) } }
        is Array<*> -> JsonArray().also { arr -> value.forEach { arr.add(toJson(it)) } }
        is Boolean -> JsonPrimitive(value)
        is Number -> JsonPrimitive(value)
        is Char -> JsonPrimitive(value.toString())
        else -> JsonPrimitive(value.toString())
    }

    /** 读 common-core 自带的内置定义（lantern/animation/builtin.yml）原文 */
    fun builtinSource(): String {
        val stream = YamlJson::class.java.getResourceAsStream("/lantern/animation/builtin.yml")
            ?: error("缺少内置动画定义 lantern/animation/builtin.yml")
        return stream.use { it.readBytes().toString(Charsets.UTF_8) }
    }
}
