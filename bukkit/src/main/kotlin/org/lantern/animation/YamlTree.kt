package org.lantern.animation

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import java.io.File
import java.io.StringReader
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.nodes.MappingNode
import org.yaml.snakeyaml.nodes.Node
import org.yaml.snakeyaml.nodes.ScalarNode
import org.yaml.snakeyaml.nodes.SequenceNode
import org.yaml.snakeyaml.nodes.Tag

/**
 * 动画定义 yml 的加载：直接走 SnakeYAML 的节点树而不是 YamlConfiguration——
 * 要保留每个字段的行号（校验报错精确到 文件:行），也不让 Bukkit 把键名 on / off 读成 true / false
 */
object YamlTree {

    class Loaded(val json: JsonObject, private val lines: Map<String, Int>) {
        /** 路径对应的行号；路径更深的部分找不到就退到最长的已知前缀 */
        fun lineOf(path: String): Int? {
            var p = path
            while (p.isNotEmpty()) {
                lines[p]?.let { return it }
                val cut = maxOf(p.lastIndexOf('.'), p.lastIndexOf('['))
                if (cut <= 0) break
                p = p.substring(0, cut)
            }
            return lines[p]
        }
    }

    class YamlError(message: String) : RuntimeException(message)

    fun load(file: File): Loaded = load(file.readText(Charsets.UTF_8), file.name)

    fun load(text: String, name: String = "<yml>"): Loaded {
        val node = try {
            Yaml().compose(StringReader(text))
        } catch (e: Exception) {
            throw YamlError("$name 不是合法的 YAML：${e.message?.lineSequence()?.take(4)?.joinToString(" ")}")
        } ?: return Loaded(JsonObject(), emptyMap())
        val lines = HashMap<String, Int>()
        val json = convert(node, "", lines)
        if (!json.isJsonObject) throw YamlError("$name 的顶层应为键值段")
        return Loaded(json.asJsonObject, lines)
    }

    private fun convert(node: Node, path: String, lines: MutableMap<String, Int>): JsonElement = when (node) {
        is MappingNode -> {
            val obj = JsonObject()
            for (tuple in node.value) {
                val keyNode = tuple.keyNode
                // 合并键 <<: *anchor —— 显式写的键优先
                if (keyNode.tag == Tag.MERGE) {
                    val merged = convert(tuple.valueNode, path, HashMap())
                    val sources = if (merged.isJsonArray) merged.asJsonArray.toList() else listOf(merged)
                    for (src in sources) {
                        if (!src.isJsonObject) continue
                        for ((k, v) in src.asJsonObject.entrySet()) if (!obj.has(k)) obj.add(k, v)
                    }
                    continue
                }
                val key = (keyNode as? ScalarNode)?.value ?: continue
                val child = if (path.isEmpty()) key else "$path.$key"
                lines[child] = keyNode.startMark.line + 1
                obj.add(key, convert(tuple.valueNode, child, lines))
            }
            obj
        }
        is SequenceNode -> {
            val arr = JsonArray()
            node.value.forEachIndexed { i, item ->
                val indexPath = "$path[$i]"
                lines[indexPath] = item.startMark.line + 1
                // 带 name 的条目（层）在报错路径里按名字出现
                val named = (item as? MappingNode)?.value
                    ?.firstOrNull { (it.keyNode as? ScalarNode)?.value == "name" }
                    ?.let { (it.valueNode as? ScalarNode)?.value }
                val childPath = if (named != null) "$path.$named" else indexPath
                if (named != null) lines[childPath] = item.startMark.line + 1
                arr.add(convert(item, childPath, lines))
            }
            arr
        }
        is ScalarNode -> scalar(node)
        else -> JsonNull.INSTANCE
    }

    private fun scalar(node: ScalarNode): JsonElement {
        val v = node.value
        return when (node.tag) {
            Tag.NULL -> JsonNull.INSTANCE
            Tag.BOOL -> JsonPrimitive(v.lowercase() in setOf("true", "yes", "on", "y"))
            Tag.INT -> v.replace("_", "").let { s -> s.toLongOrNull()?.let { JsonPrimitive(it) } ?: JsonPrimitive(s) }
            Tag.FLOAT -> v.replace("_", "").toDoubleOrNull()?.let { JsonPrimitive(it) } ?: JsonPrimitive(v)
            else -> JsonPrimitive(v)
        }
    }
}
