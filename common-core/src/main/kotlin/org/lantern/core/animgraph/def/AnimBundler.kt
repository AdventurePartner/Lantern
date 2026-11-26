package org.lantern.core.animgraph.def

import com.google.gson.JsonElement
import com.google.gson.JsonObject

/** 一份定义来源：内置定义或服务端 animation/ 目录下的一个文件 */
class AnimSource(
    /** 文件名（报错用），内置定义为 `<内置>` */
    val file: String,
    /** 顶层可含 rigs / graphs / actions / params 中任意几段 */
    val json: JsonObject
)

/**
 * 外观/模型的动画绑定：`animation: {graph, rig, library, clips}`。
 * 只写 graph 就直接用那张图；写了 library / clips 就派生一张继承图，把 clips 填进 default 剪辑集
 */
class AnimBinding(val graph: String, val rig: String?, val library: String?, val clips: Map<String, String>) {
    val derives: Boolean get() = library != null || clips.isNotEmpty() || rig != null

    companion object {
        fun parse(json: JsonObject?, path: String, issues: DefIssues): AnimBinding? {
            if (json == null) return null
            val f = Fields(issues, path, json, listOf("graph", "rig", "library", "clips"))
            val clips = LinkedHashMap<String, String>()
            f.obj("clips")?.entrySet()?.forEach { (k, v) ->
                if (v.isJsonPrimitive) clips[k] = v.asString else issues.error("$path.clips.$k", "应为剪辑名")
            }
            return AnimBinding(f.string("graph") ?: "lantern:humanoid", f.string("rig"), f.string("library"), clips)
        }
    }
}

/**
 * 打包结果。[json] 是展开 extends 后的扁平定义（整份下发给客户端），
 * [defs] 是同一份的解析结果（服务端校验与权威判定用）
 */
class AnimBundle(
    val json: JsonObject,
    val defs: AnimDefs,
    val issues: DefIssues,
    /** `graphs.knight` 这类条目路径 -> 定义它的文件 */
    val origins: Map<String, String>,
    /** 绑定 id -> 实际使用的图 id */
    val bindings: Map<String, String>
) {
    /** 问题所在的文件 */
    fun fileOf(issue: DefIssue): String {
        val parts = issue.path.split('.')
        if (parts.size >= 2) origins["${parts[0]}.${parts[1]}"]?.let { return it }
        // 条目 id 里可能带点（lantern:humanoid 不带，但作者可能写 a.b）：逐段往长了试
        for (i in parts.size downTo 2) {
            origins[parts.subList(0, i).joinToString(".")]?.let { return it }
        }
        return "?"
    }
}

object AnimBundler {

    private val SECTIONS = listOf("rigs", "graphs", "actions", "params")

    fun build(sources: List<AnimSource>, bindings: Map<String, AnimBinding>): AnimBundle {
        val issues = DefIssues()
        val origins = LinkedHashMap<String, String>()
        val merged = SECTIONS.associateWith { LinkedHashMap<String, JsonElement>() }
        for (source in sources) {
            for ((section, value) in source.json.entrySet()) {
                val target = merged[section]
                if (target == null) {
                    issues.warn(section, "${source.file}：未知的段 '$section'（可用：${SECTIONS.joinToString()}）")
                    continue
                }
                if (!value.isJsonObject) {
                    issues.error(section, "${source.file}：'$section' 应为键值段")
                    continue
                }
                for ((id, def) in value.asJsonObject.entrySet()) {
                    val key = "$section.$id"
                    val previous = origins[key]
                    if (previous != null) {
                        issues.error(key, "'$id' 在 $previous 和 ${source.file} 里重复定义")
                        continue
                    }
                    origins[key] = source.file
                    target[id] = def
                }
            }
        }

        // 绑定派生图
        val bindingGraphs = LinkedHashMap<String, String>()
        val graphs = merged.getValue("graphs")
        for ((id, binding) in bindings) {
            if (!binding.derives) {
                bindingGraphs[id] = binding.graph
                continue
            }
            val derivedId = "binding:$id"
            val g = JsonObject()
            g.addProperty("extends", binding.graph)
            binding.rig?.let { g.addProperty("rig", it) }
            val set = JsonObject()
            binding.library?.let { set.addProperty("library", it) }
            val clips = JsonObject()
            binding.clips.forEach { (k, v) -> clips.addProperty(k, v) }
            set.add("clips", clips)
            val sets = JsonObject()
            sets.add("default", set)
            g.add("clipsets", sets)
            graphs[derivedId] = g
            origins["graphs.$derivedId"] = "绑定 $id"
            bindingGraphs[id] = derivedId
        }
        val broken = ArrayList<String>()
        for (id in bindingGraphs.keys) {
            val base = bindings.getValue(id).graph
            if (base !in graphs) {
                issues.error("bindings.$id.graph", "图 '$base' 不存在" + DefParser.hint(base, graphs.keys))
                broken += id
            }
        }
        for (id in broken) {
            bindingGraphs.remove(id)
            graphs.remove("binding:$id")
        }

        val graphObjects = LinkedHashMap<String, JsonObject>()
        for ((id, e) in graphs) {
            if (e.isJsonObject) graphObjects[id] = e.asJsonObject else issues.error("graphs.$id", "应为键值段")
        }
        val expanded = GraphExpander.expand(graphObjects, issues)

        val root = JsonObject()
        for (section in SECTIONS) {
            val obj = JsonObject()
            if (section == "graphs") {
                expanded.forEach { (id, g) -> obj.add(id, g) }
            } else {
                merged.getValue(section).forEach { (id, def) -> obj.add(id, def) }
            }
            root.add(section, obj)
        }
        val defs = DefParser.parse(root, issues)
        return AnimBundle(root, defs, issues, origins, bindingGraphs)
    }
}
