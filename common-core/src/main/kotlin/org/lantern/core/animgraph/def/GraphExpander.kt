package org.lantern.core.animgraph.def

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject

/**
 * 展开图的 extends / override，产出可直接解析的扁平 json（服务端在下发前做，客户端不感知继承）。
 *
 * 合并规则（子覆盖父）：
 * - rig、clipset：子写了就整体替换
 * - clipsets、params、nodes：按键合并；同名剪辑集深合并（clips 按键合并、library 覆盖），参数与节点整体替换
 * - layers：按 name 合并，同名就地替换，新名追加在后
 * - actions：父列表在前、子列表在后拼接（`-名字` 移除、`+名字` 添加）
 * - override：`路径: 新值` 就地替换，路径按点分段；首段不是图的顶层字段时视为 nodes 下的节点名，
 *   遇到列表按元素的 name 匹配（也可写下标）
 */
object GraphExpander {

    private val TOP_LEVEL = setOf("rig", "clipsets", "clipset", "params", "nodes", "layers", "actions")

    fun expand(graphs: Map<String, JsonObject>, issues: DefIssues): Map<String, JsonObject> {
        val out = LinkedHashMap<String, JsonObject>()
        for (id in graphs.keys) {
            resolve(id, graphs, out, issues, ArrayList())?.let { out[id] = it }
        }
        return out
    }

    private fun resolve(
        id: String,
        graphs: Map<String, JsonObject>,
        done: MutableMap<String, JsonObject>,
        issues: DefIssues,
        stack: MutableList<String>
    ): JsonObject? {
        done[id]?.let { return it }
        val src = graphs[id] ?: return null
        if (id in stack) {
            issues.error("graphs.$id.extends", "继承成环：${(stack + id).joinToString(" → ")}")
            return null
        }
        stack += id
        val parentId = src.get("extends")?.takeIf { it.isJsonPrimitive }?.asString
        val base = if (parentId != null) {
            val parent = resolve(parentId, graphs, done, issues, stack)
            if (parent == null) {
                issues.error("graphs.$id.extends", "父图 '$parentId' 不存在" + DefParser.hint(parentId, graphs.keys))
                JsonObject()
            } else parent.deepCopy()
        } else JsonObject()
        stack.removeAt(stack.size - 1)

        val merged = base
        for ((key, value) in src.entrySet()) {
            when (key) {
                "extends", "override" -> {}
                "clipsets" -> mergeClipsets(merged, value)
                "params", "nodes" -> mergeByKey(merged, key, value)
                "layers" -> mergeLayers(merged, value)
                "actions" -> mergeActions(merged, value)
                else -> merged.add(key, value.deepCopy())
            }
        }
        src.get("override")?.takeIf { it.isJsonObject }?.asJsonObject?.let { overrides ->
            for ((path, value) in overrides.entrySet()) {
                applyOverride(merged, path, value.deepCopy(), "graphs.$id.override.$path", issues)
            }
        }
        done[id] = merged
        return merged
    }

    private fun mergeByKey(target: JsonObject, key: String, value: JsonElement) {
        if (!value.isJsonObject) {
            target.add(key, value.deepCopy())
            return
        }
        val existing = target.get(key)?.takeIf { it.isJsonObject }?.asJsonObject ?: JsonObject().also { target.add(key, it) }
        for ((k, v) in value.asJsonObject.entrySet()) existing.add(k, v.deepCopy())
    }

    private fun mergeClipsets(target: JsonObject, value: JsonElement) {
        if (!value.isJsonObject) {
            target.add("clipsets", value.deepCopy())
            return
        }
        val existing = target.get("clipsets")?.takeIf { it.isJsonObject }?.asJsonObject ?: JsonObject().also { target.add("clipsets", it) }
        for ((name, set) in value.asJsonObject.entrySet()) {
            val old = existing.get(name)
            if (old == null || !old.isJsonObject || !set.isJsonObject) {
                existing.add(name, set.deepCopy())
                continue
            }
            val merged = old.asJsonObject
            for ((k, v) in set.asJsonObject.entrySet()) {
                if (k == "clips" && v.isJsonObject && merged.get("clips")?.isJsonObject == true) {
                    val clips = merged.getAsJsonObject("clips")
                    for ((ck, cv) in v.asJsonObject.entrySet()) clips.add(ck, cv.deepCopy())
                } else {
                    merged.add(k, v.deepCopy())
                }
            }
        }
    }

    private fun mergeLayers(target: JsonObject, value: JsonElement) {
        val existing = target.get("layers")?.takeIf { it.isJsonArray }?.asJsonArray
        if (existing == null || !value.isJsonArray) {
            target.add("layers", value.deepCopy())
            return
        }
        for (layer in value.asJsonArray) {
            val name = layer.takeIf { it.isJsonObject }?.asJsonObject?.get("name")?.asString
            val index = if (name == null) -1 else existing.indexOfFirst {
                it.isJsonObject && it.asJsonObject.get("name")?.asString == name
            }
            if (index >= 0) existing.set(index, layer.deepCopy()) else existing.add(layer.deepCopy())
        }
    }

    private fun mergeActions(target: JsonObject, value: JsonElement) {
        val merged = JsonArray()
        target.get("actions")?.let { old ->
            if (old.isJsonArray) old.asJsonArray.forEach { merged.add(it) } else merged.add(old)
        }
        if (value.isJsonArray) value.asJsonArray.forEach { merged.add(it.deepCopy()) } else merged.add(value.deepCopy())
        target.add("actions", merged)
    }

    private fun applyOverride(root: JsonObject, path: String, value: JsonElement, issuePath: String, issues: DefIssues) {
        var segments = path.split('.').filter { it.isNotEmpty() }
        if (segments.isEmpty()) {
            issues.error(issuePath, "路径为空")
            return
        }
        if (segments[0] !in TOP_LEVEL) segments = listOf("nodes") + segments
        var cur: JsonElement = root
        for (i in 0 until segments.size - 1) {
            cur = step(cur, segments[i]) ?: run {
                issues.error(issuePath, "找不到 '${segments.subList(0, i + 1).joinToString(".")}'")
                return
            }
        }
        val last = segments.last()
        when {
            cur.isJsonObject -> {
                if (!cur.asJsonObject.has(last)) issues.warn(issuePath, "'$path' 原本不存在，按新增处理")
                cur.asJsonObject.add(last, value)
            }
            cur.isJsonArray -> {
                val array = cur.asJsonArray
                val index = indexIn(array, last)
                if (index < 0) issues.error(issuePath, "列表里没有 '$last'") else array.set(index, value)
            }
            else -> issues.error(issuePath, "'${segments.dropLast(1).joinToString(".")}' 不是段或列表，无法往下找")
        }
    }

    private fun step(cur: JsonElement, segment: String): JsonElement? = when {
        cur.isJsonObject -> cur.asJsonObject.get(segment)
        cur.isJsonArray -> indexIn(cur.asJsonArray, segment).takeIf { it >= 0 }?.let { cur.asJsonArray[it] }
        else -> null
    }

    private fun indexIn(array: JsonArray, segment: String): Int {
        segment.toIntOrNull()?.let { if (it in 0 until array.size()) return it }
        return array.indexOfFirst { it.isJsonObject && it.asJsonObject.get("name")?.asString == segment }
    }
}
