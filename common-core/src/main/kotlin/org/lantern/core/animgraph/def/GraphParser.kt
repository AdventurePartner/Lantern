package org.lantern.core.animgraph.def

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import org.lantern.core.animgraph.molang.ConstExpr
import org.lantern.core.animgraph.molang.MolangOptions
import org.lantern.core.animgraph.molang.MolangType

/** 单张图的解析（输入已展开 extends） */
internal class GraphParser(
    private val id: String,
    private val json: JsonObject,
    private val path: String,
    private val issues: DefIssues,
    private val globalParams: Map<String, ParamDef>
) {
    private val params = LinkedHashMap<String, ParamDef>()

    private val variableTypes: (String) -> MolangType? = { name ->
        (params[name] ?: globalParams[name])?.let { if (it.type == ParamType.ENUM) MolangType.STRING else MolangType.NUMBER }
    }

    /** 条件、权重这类只读表达式 */
    private val readOnly = MolangOptions(strict = true, variables = variableTypes, allowAssign = false)

    /** 状态进出脚本可以改参数 */
    private val script = MolangOptions(strict = true, variables = variableTypes, allowAssign = true)

    private val nodeKeys = listOf("clip", "blend1d", "blend2d", "select", "states", "slot", "ref", "empty")

    fun parse(): GraphDef {
        val f = Fields(
            issues, path, json,
            listOf("rig", "clipsets", "clipset", "params", "nodes", "layers", "actions", "extends", "override")
        )
        if (f.has("extends") || f.has("override")) {
            issues.error(path, "extends / override 应在下发前展开（内部错误）")
        }

        // 参数先于一切：其余表达式的变量检查依赖它
        f.obj("params")?.let { section ->
            // 派生参数之间可以互相引用：先登记名字与类型，再编译表达式
            for ((name, e) in section.entrySet()) {
                val type = if (e.isJsonObject && e.asJsonObject.get("type")?.asString?.lowercase() == "enum") ParamType.ENUM else ParamType.NUMBER
                params[name] = ParamDef(name, type, emptyList(), 0.0, null, null, 0f, 0f, 0f, 0f)
            }
            for ((name, e) in section.entrySet()) {
                val p = DefParser.parseParam(name, e, "$path.params.$name", issues, global = false, options = readOnly)
                if (p != null) params[name] = p else params.remove(name)
                if (name in globalParams) issues.warn("$path.params.$name", "与 params.yml 里的同名参数冲突，图里的优先")
            }
        }

        val clipsets = LinkedHashMap<String, ClipSetDef>()
        f.obj("clipsets")?.let { section ->
            for ((name, e) in section.entrySet()) {
                val cp = "$path.clipsets.$name"
                if (!e.isJsonObject) {
                    issues.error(cp, "应为剪辑集定义段")
                    continue
                }
                val cf = Fields(issues, cp, e.asJsonObject, listOf("library", "clips", "extends"))
                val clips = LinkedHashMap<String, String>()
                cf.obj("clips")?.entrySet()?.forEach { (key, v) ->
                    if (v.isJsonPrimitive) clips[key] = v.asString else issues.error("$cp.clips.$key", "应为剪辑名")
                }
                clipsets[name] = ClipSetDef(name, cf.string("library"), clips, cf.string("extends"))
            }
        }
        for (set in clipsets.values) {
            val parent = set.parent ?: continue
            if (parent !in clipsets) issues.error("$path.clipsets.${set.name}.extends", "剪辑集 '$parent' 不存在" + DefParser.hint(parent, clipsets.keys))
            // 继承环
            val seen = HashSet<String>()
            var cur: String? = set.name
            while (cur != null) {
                if (!seen.add(cur)) {
                    issues.error("$path.clipsets.${set.name}.extends", "剪辑集继承成环")
                    break
                }
                cur = clipsets[cur]?.parent
            }
        }

        val rules = ArrayList<ClipSetRule>()
        f.element("clipset")?.let { e ->
            when {
                e.isJsonPrimitive -> rules += ClipSetRule(null, e.asString)
                e.isJsonArray -> e.asJsonArray.forEachIndexed { i, item ->
                    val rp = "$path.clipset[$i]"
                    if (!item.isJsonObject) {
                        issues.error(rp, "应为 {when: 条件, use: 剪辑集}")
                        return@forEachIndexed
                    }
                    val rf = Fields(issues, rp, item.asJsonObject, listOf("when", "use"))
                    val use = rf.string("use", required = true) ?: return@forEachIndexed
                    rules += ClipSetRule(rf.expr("when", readOnly), use)
                }
                else -> issues.error("$path.clipset", "应为剪辑集名或规则列表")
            }
        }
        for ((i, rule) in rules.withIndex()) {
            if (rule.use !in clipsets) issues.error("$path.clipset[$i].use", "剪辑集 '${rule.use}' 不存在" + DefParser.hint(rule.use, clipsets.keys))
        }
        if (clipsets.isNotEmpty() && rules.isEmpty() && "default" !in clipsets) {
            issues.warn("$path.clipset", "没有 clipset 规则也没有名为 default 的剪辑集，将用第一个剪辑集")
        }

        val nodes = LinkedHashMap<String, NodeDef>()
        f.obj("nodes")?.let { section ->
            for ((name, e) in section.entrySet()) {
                nodes[name] = parseNode(e, "$path.nodes.$name", emptyList()).first
            }
        }

        val layers = ArrayList<LayerDef>()
        val layerNames = HashSet<String>()
        f.array("layers")?.forEachIndexed { i, e ->
            val lp = "$path.layers[$i]"
            if (!e.isJsonObject) {
                issues.error(lp, "应为层定义段")
                return@forEachIndexed
            }
            val lf = Fields(issues, lp, e.asJsonObject, listOf("name", "node", "slot", "blend", "mask", "weight"))
            val name = lf.string("name") ?: "layer$i"
            if (!layerNames.add(name)) issues.error("$lp.name", "层名 '$name' 重复")
            val layerPath = "$path.layers.$name"
            val inner = lf.element("node")?.let { parseNode(it, "$layerPath.node", emptyList()).first }
            val slot = lf.string("slot")
            val node = when {
                slot != null -> SlotNodeDef(slot, inner).also { it.path = "$layerPath.slot" }
                inner != null -> inner
                else -> {
                    issues.error(lp, "层要写 node 或 slot")
                    EmptyNodeDef
                }
            }
            val blend = when (lf.string("blend")?.lowercase()) {
                null, "override" -> BlendMode.OVERRIDE
                "additive", "add" -> BlendMode.ADDITIVE
                else -> {
                    issues.error("$lp.blend", "blend 只能是 override / additive")
                    BlendMode.OVERRIDE
                }
            }
            layers += LayerDef(name, node, blend, parseMask(lf.element("mask"), "$lp.mask"), lf.expr("weight", readOnly))
        }
        if (layers.isEmpty()) issues.error("$path.layers", "图至少要有一层")

        // 具名节点引用检查
        fun checkRefs(node: NodeDef, seen: Set<String>) {
            when (node) {
                is RefNodeDef -> {
                    val target = nodes[node.name]
                    when {
                        target == null -> issues.error(node.path, "节点 '${node.name}' 不存在" + DefParser.hint(node.name, nodes.keys))
                        node.name in seen -> issues.error(node.path, "节点引用成环：${(seen + node.name).joinToString(" → ")}")
                        else -> checkRefs(target, seen + node.name)
                    }
                }
                is Blend1DNodeDef -> node.points.forEach { checkRefs(it.node, seen) }
                is Blend2DNodeDef -> node.points.forEach { checkRefs(it.node, seen) }
                is SelectNodeDef -> node.options.forEach { checkRefs(it.node, seen) }
                is StateMachineNodeDef -> node.states.values.forEach { checkRefs(it.node, seen) }
                is SlotNodeDef -> node.idle?.let { checkRefs(it, seen) }
                else -> {}
            }
        }
        layers.forEach { checkRefs(it.node, emptySet()) }

        val actions = LinkedHashSet<String>()
        f.strings("actions")?.forEach { a ->
            if (a.startsWith("-")) actions.remove(a.substring(1)) else actions.add(a.removePrefix("+"))
        }

        return GraphDef(id, f.string("rig"), clipsets, rules, params, nodes, layers, actions.toList())
    }

    private fun parseMask(e: JsonElement?, mp: String): Map<String, ChannelWeights>? {
        if (e == null) return null
        if (e.isJsonPrimitive) {
            return mapOf(e.asString to ChannelWeights(ConstExpr.ONE, ConstExpr.ONE, ConstExpr.ONE))
        }
        if (!e.isJsonObject) {
            issues.error(mp, "应为遮罩名或 {区域: 权重}")
            return null
        }
        val out = LinkedHashMap<String, ChannelWeights>()
        for ((region, w) in e.asJsonObject.entrySet()) {
            val rp = "$mp.$region"
            out[region] = when {
                w.isJsonPrimitive -> {
                    val x = compileExpr(issues, rp, w, readOnly) ?: ConstExpr.ONE
                    ChannelWeights(x, x, x)
                }
                w.isJsonObject -> {
                    val cf = Fields(issues, rp, w.asJsonObject, listOf("rot", "pos", "scale"))
                    ChannelWeights(
                        cf.expr("rot", readOnly) ?: ConstExpr.ONE,
                        cf.expr("pos", readOnly) ?: ConstExpr.ONE,
                        cf.expr("scale", readOnly) ?: ConstExpr.ONE
                    )
                }
                else -> {
                    issues.error(rp, "应为权重（数字/表达式）或 {rot, pos, scale}")
                    continue
                }
            }
        }
        return out
    }

    /**
     * 解析一个节点位置的值。字符串：`@键` = 剪辑集里的剪辑，其余 = 具名节点引用；
     * 对象：按 clip / blend1d / blend2d / select / states / slot / ref / empty 之一识别。
     * [extra] 是调用方允许的附加字段（select 选项的 when、状态的 enter/exit 等），
     * 返回节点与这些附加字段所在的 Fields
     */
    fun parseNode(e: JsonElement, np: String, extra: List<String>): Pair<NodeDef, Fields?> {
        if (e.isJsonPrimitive) {
            val s = e.asString.trim()
            val node = when {
                s.isEmpty() -> EmptyNodeDef
                s.startsWith("@") -> ClipNodeDef(s, null, null, null, null)
                else -> RefNodeDef(s)
            }
            node.path = np
            return node to null
        }
        if (!e.isJsonObject) {
            issues.error(np, "应为节点：'@剪辑键'、具名节点名，或含 ${nodeKeys.joinToString(" / ")} 的段")
            return EmptyNodeDef to null
        }
        val obj = e.asJsonObject
        val kinds = nodeKeys.filter { obj.has(it) }
        if (kinds.size > 1) issues.error(np, "一个节点只能是一种：同时写了 ${kinds.joinToString()}")
        val kind = kinds.firstOrNull()
        if (kind == null) {
            Fields(issues, np, obj, nodeKeys + extra)
            issues.error(np, "缺少节点类型：写 ${nodeKeys.joinToString(" / ")} 之一")
            return EmptyNodeDef to null
        }
        val node: NodeDef
        val f: Fields
        when (kind) {
            "clip" -> {
                f = Fields(issues, np, obj, listOf("clip", "library", "speed", "loop", "sync") + extra)
                node = ClipNodeDef(
                    f.string("clip", required = true) ?: "",
                    f.string("library"),
                    f.expr("speed", readOnly),
                    DefParser.loopOf(issues, f.sub("loop"), f.string("loop")),
                    f.string("sync")
                )
            }
            "blend1d" -> {
                f = Fields(issues, np, obj, listOf("blend1d") + extra)
                node = parseBlend1D(f.element("blend1d")!!, "$np.blend1d")
            }
            "blend2d" -> {
                f = Fields(issues, np, obj, listOf("blend2d") + extra)
                node = parseBlend2D(f.element("blend2d")!!, "$np.blend2d")
            }
            "select" -> {
                f = Fields(issues, np, obj, listOf("select", "transition", "min-time") + extra)
                val options = ArrayList<SelectOption>()
                f.array("select")?.forEachIndexed { i, item ->
                    val op = "$np.select[$i]"
                    val (child, cf) = parseNode(item, op, listOf("when", "transition", "exit"))
                    val condition = cf?.expr("when", readOnly)
                    if (condition == null && i < (f.array("select")?.size() ?: 0) - 1) {
                        issues.warn(op, "没有 when 的选项总会被选中（剪辑缺失时除外），它后面的选项基本轮不到")
                    }
                    options += SelectOption(condition, child, cf?.floatOrNull("transition"), cf?.floatOrNull("exit"))
                }
                if (options.isEmpty()) issues.error("$np.select", "至少要有一个选项")
                node = SelectNodeDef(options, f.float("transition", 0.25f, 0f, 5f), f.float("min-time", 0f, 0f, 10f))
            }
            "states" -> {
                f = Fields(issues, np, obj, listOf("states", "entry", "transitions") + extra)
                node = parseStateMachine(f, np)
            }
            "slot" -> {
                f = Fields(issues, np, obj, listOf("slot", "idle") + extra)
                node = SlotNodeDef(
                    f.string("slot", required = true) ?: "",
                    f.element("idle")?.let { parseNode(it, "$np.idle", emptyList()).first }
                )
            }
            "ref" -> {
                f = Fields(issues, np, obj, listOf("ref") + extra)
                node = RefNodeDef(f.string("ref", required = true) ?: "")
            }
            else -> {
                f = Fields(issues, np, obj, listOf("empty") + extra)
                node = EmptyNodeDef
            }
        }
        if (node !== EmptyNodeDef) node.path = np
        return node to f
    }

    private fun parseBlend1D(e: JsonElement, bp: String): NodeDef {
        if (!e.isJsonObject) {
            issues.error(bp, "应为 {by: 表达式, points: [...]}")
            return EmptyNodeDef
        }
        val f = Fields(issues, bp, e.asJsonObject, listOf("by", "points"))
        val by = f.expr("by", readOnly) ?: run {
            issues.error(f.sub("by"), "缺少 by（按哪个值混合）")
            ConstExpr.ZERO
        }
        val points = ArrayList<BlendPoint>()
        val pe = f.element("points")
        when {
            pe == null -> issues.error(f.sub("points"), "缺少 points")
            // `{0: "@walk", 4.3: "@run"}`
            pe.isJsonObject -> for ((k, v) in pe.asJsonObject.entrySet()) {
                val at = k.toFloatOrNull()
                if (at == null) {
                    issues.error("${f.sub("points")}.$k", "键应为数值")
                    continue
                }
                points += BlendPoint(at, parseNode(v, "${f.sub("points")}.$k", emptyList()).first)
            }
            // `[{at: 0, node: "@walk"}, {at: 4.3, clip: "@run", speed: 1.2}]`
            pe.isJsonArray -> pe.asJsonArray.forEachIndexed { i, item ->
                val pp = "${f.sub("points")}[$i]"
                if (!item.isJsonObject) {
                    issues.error(pp, "应为 {at: 数值, node: 节点}")
                    return@forEachIndexed
                }
                val obj = item.asJsonObject
                val at = obj.get("at")?.takeIf { it.isJsonPrimitive }?.asString?.toFloatOrNull()
                if (at == null) {
                    issues.error("$pp.at", "缺少数值 at")
                    return@forEachIndexed
                }
                val child = if (obj.has("node")) {
                    Fields(issues, pp, obj, listOf("at", "node"))
                    parseNode(obj.get("node"), "$pp.node", emptyList()).first
                } else {
                    parseNode(obj, pp, listOf("at")).first
                }
                points += BlendPoint(at, child)
            }
            else -> issues.error(f.sub("points"), "应为列表或 {数值: 节点}")
        }
        points.sortBy { it.at }
        if (points.size < 1) issues.error(f.sub("points"), "至少要有一个点")
        return Blend1DNodeDef(by, points)
    }

    private fun parseBlend2D(e: JsonElement, bp: String): NodeDef {
        if (!e.isJsonObject) {
            issues.error(bp, "应为 {x: 表达式, y: 表达式, points: [...]}")
            return EmptyNodeDef
        }
        val f = Fields(issues, bp, e.asJsonObject, listOf("x", "y", "points"))
        val x = f.expr("x", readOnly) ?: ConstExpr.ZERO.also { issues.error(f.sub("x"), "缺少 x") }
        val y = f.expr("y", readOnly) ?: ConstExpr.ZERO.also { issues.error(f.sub("y"), "缺少 y") }
        val points = ArrayList<BlendPoint2D>()
        f.array("points")?.forEachIndexed { i, item ->
            val pp = "${f.sub("points")}[$i]"
            if (!item.isJsonObject) {
                issues.error(pp, "应为 {at: [x, y], node: 节点}")
                return@forEachIndexed
            }
            val obj = item.asJsonObject
            val at = obj.get("at")
            val xy = if (at != null && at.isJsonArray && at.asJsonArray.size() == 2) {
                val a = at.asJsonArray
                val px = a[0].takeIf { it.isJsonPrimitive }?.asString?.toFloatOrNull()
                val py = a[1].takeIf { it.isJsonPrimitive }?.asString?.toFloatOrNull()
                if (px != null && py != null) px to py else null
            } else null
            if (xy == null) {
                issues.error("$pp.at", "应为 [x, y]")
                return@forEachIndexed
            }
            val child = if (obj.has("node")) {
                Fields(issues, pp, obj, listOf("at", "node"))
                parseNode(obj.get("node"), "$pp.node", emptyList()).first
            } else {
                parseNode(obj, pp, listOf("at")).first
            }
            points += BlendPoint2D(xy.first, xy.second, child)
        }
        if (points.isEmpty()) issues.error(f.sub("points"), "至少要有一个点")
        return Blend2DNodeDef(x, y, points)
    }

    private fun parseStateMachine(f: Fields, np: String): NodeDef {
        val states = LinkedHashMap<String, StateDef>()
        f.obj("states")?.let { section ->
            for ((name, e) in section.entrySet()) {
                val sp = "$np.states.$name"
                val (child, sf) = parseNode(e, sp, listOf("enter", "exit", "tags", "min-time"))
                states[name] = StateDef(
                    name,
                    child,
                    sf?.expr("enter", script),
                    sf?.expr("exit", script),
                    sf?.strings("tags")?.toSet() ?: emptySet(),
                    sf?.float("min-time", 0f, 0f, 10f) ?: 0f
                )
            }
        }
        if (states.isEmpty()) {
            issues.error("$np.states", "状态机至少要有一个状态")
            return EmptyNodeDef
        }
        val entry = f.string("entry") ?: states.keys.first()
        if (entry !in states) issues.error(f.sub("entry"), "状态 '$entry' 不存在" + DefParser.hint(entry, states.keys))

        val transitions = ArrayList<IndexedValue<TransitionDef>>()
        f.array("transitions")?.forEachIndexed { i, item ->
            val tp = "$np.transitions[$i]"
            if (!item.isJsonObject) {
                issues.error(tp, "应为转移定义段")
                return@forEachIndexed
            }
            // 触发器字段不叫 on：YAML 1.1 会把键名 on / off 读成 true / false
            val tf = Fields(
                issues, tp, item.asJsonObject,
                listOf("from", "to", "when", "trigger", "after", "duration", "priority", "allow-self", "force")
            )
            val fromList = tf.strings("from")
            val from = if (fromList == null || fromList.any { it.equals("any", true) || it == "*" }) emptySet() else fromList.toSet()
            for (s in from) if (s !in states) issues.error(tf.sub("from"), "状态 '$s' 不存在" + DefParser.hint(s, states.keys))
            val to = tf.string("to", required = true) ?: return@forEachIndexed
            if (to !in states) issues.error(tf.sub("to"), "状态 '$to' 不存在" + DefParser.hint(to, states.keys))
            val on = tf.string("trigger")?.lowercase()
            on?.let { DefParser.checkTrigger(issues, tf.sub("trigger"), it) }
            val condition = tf.expr("when", readOnly)
            val after = tf.time("after")
            if (condition == null && on == null && after == null) {
                issues.warn(tp, "没有 when / trigger / after 的转移每帧都会触发")
            }
            if (item.asJsonObject.has("true")) {
                issues.error("$tp.true", "出现了键名 true：多半是写了 on:（YAML 会把 on 读成 true），触发器请写 trigger:")
            }
            transitions += IndexedValue(
                i,
                TransitionDef(
                    from, to, condition, on, after,
                    tf.float("duration", 0.25f, 0f, 5f),
                    tf.int("priority", 0),
                    tf.bool("allow-self", false),
                    tf.bool("force", false)
                )
            )
        }
        val sorted = transitions.sortedWith(compareByDescending<IndexedValue<TransitionDef>> { it.value.priority }.thenBy { it.index })
        return StateMachineNodeDef(states, entry, sorted.map { it.value })
    }
}
