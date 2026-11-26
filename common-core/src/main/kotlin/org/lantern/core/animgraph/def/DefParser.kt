package org.lantern.core.animgraph.def

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import org.lantern.core.animgraph.clip.LoopMode
import org.lantern.core.animgraph.molang.ConstExpr
import org.lantern.core.animgraph.molang.MolangOptions
import org.lantern.core.animgraph.molang.MolangType

/**
 * 定义解析：json 树（服务端由 yml 转来、已展开 extends）-> [AnimDefs]。
 *
 * 整体结构 `{rigs: {}, graphs: {}, actions: {}, params: {}}`。所有问题收进 [DefIssues]，
 * 有错的条目尽量带默认值继续解析，一次把问题报全
 */
object DefParser {

    /** 内置触发器；其余触发器名由服务端发出 */
    val BUILTIN_TRIGGERS = setOf("jump", "land", "attack", "use", "hurt", "heal", "spawn", "death")

    private val TRIGGER_NAME = Regex("[a-z0-9_.:-]+")
    private val NAME = Regex("[a-z0-9_.:-]+")

    fun parse(root: JsonObject, issues: DefIssues): AnimDefs {
        Fields(issues, "", root, listOf("rigs", "graphs", "actions", "params"))
        val globalParams = LinkedHashMap<String, ParamDef>()
        root.getAsJsonObject("params")?.let { section ->
            for ((name, e) in section.entrySet()) {
                parseParam(name, e, "params.$name", issues, global = true)?.let { globalParams[name] = it }
            }
        }
        val rigs = LinkedHashMap<String, RigDef>()
        root.getAsJsonObject("rigs")?.let { section ->
            for ((id, e) in section.entrySet()) {
                parseRig(id, e, "rigs.$id", issues)?.let { rigs[id] = it }
            }
        }

        // 动作的表达式可以读任何一张图声明的参数：先收集全部参数名
        val graphSection = root.getAsJsonObject("graphs") ?: JsonObject()
        val allParamTypes = HashMap<String, MolangType>()
        globalParams.values.forEach { allParamTypes[it.name] = typeOf(it) }

        val graphs = LinkedHashMap<String, GraphDef>()
        for ((id, e) in graphSection.entrySet()) {
            if (!e.isJsonObject) {
                issues.error("graphs.$id", "应为键值段")
                continue
            }
            val graph = GraphParser(id, e.asJsonObject, "graphs.$id", issues, globalParams).parse()
            graph.params.values.forEach { allParamTypes[it.name] = typeOf(it) }
            graphs[id] = graph
        }

        val actions = LinkedHashMap<String, ActionDef>()
        root.getAsJsonObject("actions")?.let { section ->
            val options = MolangOptions(strict = true, variables = { allParamTypes[it] })
            for ((id, e) in section.entrySet()) {
                if (!e.isJsonObject) {
                    issues.error("actions.$id", "应为键值段")
                    continue
                }
                ActionParser(id, e.asJsonObject, "actions.$id", issues, options).parse()?.let { actions[id] = it }
            }
        }

        // 交叉引用：图引用的骨架、动作；动作引用的槽、分支、接续
        for (graph in graphs.values) {
            val path = "graphs.${graph.id}"
            if (graph.rig != null && graph.rig !in rigs) {
                issues.error("$path.rig", "骨架 '${graph.rig}' 不存在" + hint(graph.rig, rigs.keys))
            }
            for (actionId in graph.actions) {
                val action = actions[actionId]
                if (action == null) {
                    issues.error("$path.actions", "动作 '$actionId' 不存在" + hint(actionId, actions.keys))
                    continue
                }
                if (action.slot !in graph.slots) {
                    issues.error(
                        "actions.$actionId.slot",
                        "图 '${graph.id}' 里没有动作槽 '${action.slot}'（可用：${graph.slots.keys.joinToString().ifEmpty { "无" }}）"
                    )
                }
            }
            for (layer in graph.layers) {
                val mask = layer.mask ?: continue
                val rig = graph.rig?.let { rigs[it] } ?: continue
                for (region in mask.keys) {
                    if (region !in rig.masks) {
                        issues.error("$path.layers.${layer.name}.mask", "骨架 '${rig.id}' 没有遮罩 '$region'" + hint(region, rig.masks.keys))
                    }
                }
            }
        }
        for (action in actions.values) {
            val path = "actions.${action.id}"
            action.onFinish?.let {
                if (it != "kill" && it !in actions) issues.error("$path.on-finish", "动作 '$it' 不存在" + hint(it, actions.keys))
            }
            action.steps.forEachIndexed { i, step ->
                for ((trigger, target) in step.branch) {
                    if (target !in actions) issues.error("$path.steps[$i].branch.$trigger", "动作 '$target' 不存在" + hint(target, actions.keys))
                }
            }
        }
        return AnimDefs(rigs, graphs, actions, globalParams)
    }

    internal fun hint(word: String, candidates: Collection<String>): String =
        Fields.closest(word, candidates)?.let { "，是不是想写 '$it'？" } ?: ""

    private fun typeOf(p: ParamDef) = if (p.type == ParamType.ENUM) MolangType.STRING else MolangType.NUMBER

    // ------------------------------------------------------------ 骨架

    private fun parseRig(id: String, e: JsonElement, path: String, issues: DefIssues): RigDef? {
        if (!e.isJsonObject) {
            issues.error(path, "应为键值段")
            return null
        }
        val f = Fields(issues, path, e.asJsonObject, listOf("aliases", "masks"))
        val aliases = LinkedHashMap<String, String>()
        f.obj("aliases")?.entrySet()?.forEach { (logical, actual) ->
            if (actual.isJsonPrimitive) aliases[logical.lowercase()] = actual.asString.lowercase()
            else issues.error("$path.aliases.$logical", "应为骨骼名")
        }
        val masks = LinkedHashMap<String, MaskDef>()
        f.obj("masks")?.entrySet()?.forEach { (name, value) ->
            val mp = "$path.masks.$name"
            when {
                value.isJsonArray -> masks[name] = MaskDef.Bones(
                    value.asJsonArray.filter { it.isJsonPrimitive }.associate { it.asString.lowercase() to 1f }
                )
                value.isJsonObject && value.asJsonObject.has("rest-of") -> {
                    val of = value.asJsonObject.get("rest-of").asString
                    masks[name] = MaskDef.RestOf(of)
                }
                value.isJsonObject -> {
                    val weights = LinkedHashMap<String, Float>()
                    for ((bone, w) in value.asJsonObject.entrySet()) {
                        val v = if (w.isJsonPrimitive) w.asString.toFloatOrNull() else null
                        if (v == null) issues.error("$mp.$bone", "应为 0~1 的权重") else weights[bone.lowercase()] = v.coerceIn(0f, 1f)
                    }
                    masks[name] = MaskDef.Bones(weights)
                }
                else -> issues.error(mp, "应为骨骼列表、{骨骼: 权重} 或 {rest-of: 遮罩名}")
            }
        }
        for ((name, mask) in masks) {
            if (mask is MaskDef.RestOf && mask.of !in masks) {
                issues.error("$path.masks.$name.rest-of", "遮罩 '${mask.of}' 不存在" + hint(mask.of, masks.keys))
            }
        }
        return RigDef(id, aliases, masks)
    }

    // ------------------------------------------------------------ 参数

    internal fun parseParam(name: String, e: JsonElement, path: String, issues: DefIssues, global: Boolean, options: MolangOptions? = null): ParamDef? {
        if (!NAME.matches(name)) issues.error(path, "参数名只能用小写字母、数字和 _ . : -")
        // 简写：`exhausted: "q.health < 6"` 即派生参数
        if (e.isJsonPrimitive && !global) {
            val expr = compileExpr(issues, path, e, options ?: MolangOptions(strict = true)) ?: return null
            return ParamDef(name, ParamType.NUMBER, emptyList(), 0.0, null, expr, 0f, 0f, 0f, 0f)
        }
        if (!e.isJsonObject) {
            issues.error(path, "应为参数定义段")
            return null
        }
        val f = Fields(issues, path, e.asJsonObject, listOf("type", "values", "default", "expr", "damp", "delay", "rules", "source"))
        val typeName = f.string("type")?.lowercase()
        val expr = if (global) {
            if (f.has("expr")) issues.error("$path.expr", "params.yml 里的参数由服务端设置，不能写 expr（派生参数写在图的 params 里）")
            null
        } else f.expr("expr", options ?: MolangOptions(strict = true))
        val type = when (typeName) {
            null, "number", "float" -> ParamType.NUMBER
            "bool", "boolean" -> ParamType.BOOL
            "enum" -> ParamType.ENUM
            else -> {
                issues.error("$path.type", "类型只能是 number / bool / enum")
                ParamType.NUMBER
            }
        }
        if (expr != null && type == ParamType.ENUM) issues.error("$path.expr", "枚举参数不能由表达式派生")
        val values = f.strings("values") ?: emptyList()
        if (type == ParamType.ENUM && values.isEmpty()) issues.error("$path.values", "枚举参数要列出可选值")
        val defaultElement = f.element("default")
        var defaultNumber = 0.0
        var defaultString: String? = null
        when (type) {
            ParamType.ENUM -> {
                defaultString = defaultElement?.takeIf { it.isJsonPrimitive }?.asString ?: values.firstOrNull()
                if (defaultString != null && values.isNotEmpty() && defaultString !in values) {
                    issues.error("$path.default", "默认值 '$defaultString' 不在 values 里")
                }
            }
            ParamType.BOOL -> defaultNumber = if (defaultElement?.takeIf { it.isJsonPrimitive }?.asString?.lowercase() == "true") 1.0 else 0.0
            ParamType.NUMBER -> defaultNumber = defaultElement?.takeIf { it.isJsonPrimitive }?.asString?.toDoubleOrNull() ?: 0.0
        }
        // 分开写上升/下降用 rise / fall（不用 on / off：YAML 1.1 会把这两个键名读成 true / false）
        val (dampUp, dampDown) = pairOf(f, "damp", "rise", "fall")
        val (delayOn, delayOff) = pairOf(f, "delay", "rise", "fall")
        if ((dampUp > 0f || dampDown > 0f) && (delayOn > 0f || delayOff > 0f)) {
            issues.error(path, "damp 与 delay 只能写一个")
        }
        if (expr == null && (dampUp > 0f || dampDown > 0f || delayOn > 0f || delayOff > 0f)) {
            issues.warn(path, "damp / delay 只对派生参数（写了 expr 的）生效")
        }
        return ParamDef(name, type, values, defaultNumber, defaultString, expr, dampUp, dampDown, delayOn, delayOff)
    }

    /** `damp: 0.2` 或 `damp: {rise: 0.15, fall: 0}` */
    private fun pairOf(f: Fields, key: String, a: String, b: String): Pair<Float, Float> {
        val e = f.element(key) ?: return 0f to 0f
        if (e.isJsonObject) {
            val pf = Fields(f.issues, f.sub(key), e.asJsonObject, listOf(a, b))
            return pf.float(a, 0f, 0f, 10f) to pf.float(b, 0f, 0f, 10f)
        }
        val v = f.float(key, 0f, 0f, 10f)
        return v to v
    }

    internal fun loopOf(issues: DefIssues, path: String, raw: String?): LoopMode? {
        if (raw == null) return null
        return LoopMode.parse(raw) ?: run {
            issues.error(path, "loop 只能是 loop / once / hold")
            null
        }
    }

    internal fun checkTrigger(issues: DefIssues, path: String, name: String) {
        if (!TRIGGER_NAME.matches(name)) issues.error(path, "触发器名只能用小写字母、数字和 _ . : -")
    }

    internal fun constOne() = ConstExpr.ONE
}
