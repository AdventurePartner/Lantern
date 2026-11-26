package org.lantern.core.animgraph.def

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import org.lantern.core.animgraph.molang.MolangOptions

/**
 * 动作解析。单段动作的 clip / events / windows 等直接写在顶层，
 * 连招写 steps；顶层字段同时是各段的默认值
 */
internal class ActionParser(
    private val id: String,
    private val json: JsonObject,
    private val path: String,
    private val issues: DefIssues,
    private val options: MolangOptions
) {
    private val scriptOptions = MolangOptions(strict = true, variables = options.variables, allowAssign = true)
    private val readOnly = MolangOptions(strict = true, variables = options.variables, allowAssign = false)

    private val stepKeys = listOf(
        "clip", "cancel", "blend", "blend-in", "blend-out", "speed", "loop", "events", "windows", "motion", "branch"
    )

    fun parse(): ActionDef? {
        val f = Fields(
            issues, path, json,
            listOf(
                "key", "trigger", "authority", "cooldown", "when", "slot", "priority", "library", "steps", "window",
                "suppress-vanilla-attack", "on-finish", "length", "interruptible", "exclusive"
            ) + stepKeys
        )
        val key = f.string("key")
        val event = f.string("trigger")?.lowercase()
        event?.let { DefParser.checkTrigger(issues, f.sub("trigger"), it) }
        if (key != null && event != null) issues.error(path, "key 和 trigger 只能写一个")

        val defaultAuthority = when {
            key != null || event == "attack" || event == "use" -> Authority.PREDICTED
            event != null -> Authority.LOCAL
            else -> Authority.SERVER
        }
        val authority = when (f.string("authority")?.lowercase()) {
            null -> defaultAuthority
            "predicted" -> Authority.PREDICTED
            "confirmed" -> Authority.CONFIRMED
            "server" -> Authority.SERVER
            "local" -> Authority.LOCAL
            else -> {
                issues.error(f.sub("authority"), "只能是 predicted / confirmed / server / local")
                defaultAuthority
            }
        }
        if ((authority == Authority.PREDICTED || authority == Authority.CONFIRMED) && key == null && event != "attack" && event != "use") {
            issues.error(f.sub("authority"), "${authority.name.lowercase()} 动作要由按键（key）或 attack / use 触发")
        }

        val isMelee = event == "attack" || event == "use"
        val defaults = parseStep(f, path, null, isMelee) ?: return null
        val steps = ArrayList<StepDef>()
        val stepsArray = f.array("steps")
        if (stepsArray != null) {
            if (f.has("clip")) issues.warn(f.sub("clip"), "写了 steps 时顶层 clip 不生效")
            stepsArray.forEachIndexed { i, e ->
                val sp = "$path.steps[$i]"
                if (!e.isJsonObject) {
                    issues.error(sp, "应为段定义")
                    return@forEachIndexed
                }
                val sf = Fields(issues, sp, e.asJsonObject, stepKeys)
                parseStep(sf, sp, defaults, isMelee)?.let { steps += it }
            }
            if (steps.isEmpty()) issues.error(f.sub("steps"), "至少要有一段")
        } else {
            if (defaults.clip.clip == null && defaults.clip.byDirection.isEmpty()) {
                issues.error(f.sub("clip"), "缺少 clip（或写 steps）")
            }
            steps += defaults
        }

        val local = authority == Authority.LOCAL
        if (local) {
            steps.forEachIndexed { i, s ->
                if (!s.windows.isEmpty) issues.warn("$path.steps[$i].windows", "local 动作没有服务端参与，windows 不会生效")
                if (s.events.any { it.kind == EventDef.Kind.SERVER }) {
                    issues.warn("$path.steps[$i].events", "local 动作没有服务端参与，server 事件不会执行")
                }
            }
        }

        return ActionDef(
            id = id,
            trigger = TriggerDef(key, event),
            authority = authority,
            cooldown = f.float("cooldown", 0f, 0f, 3600f),
            condition = f.expr("when", readOnly),
            slot = f.string("slot") ?: "full",
            priority = f.int("priority", 0),
            library = f.string("library"),
            steps = steps,
            window = f.float("window", 0.6f, 0f, 60f),
            suppressVanillaAttack = f.bool("suppress-vanilla-attack", false),
            onFinish = f.string("on-finish"),
            length = f.floatOrNull("length"),
            interruptible = f.bool("interruptible", true),
            exclusive = f.bool("exclusive", false)
        )
    }

    /** 解析一段；[parent] 是顶层默认值 */
    private fun parseStep(f: Fields, sp: String, parent: StepDef?, isMelee: Boolean): StepDef? {
        val clip = parseClipRef(f.element("clip"), f.sub("clip")) ?: parent?.clip ?: ClipRef(null, emptyMap())
        val blend = f.obj("blend")
        var blendIn = parent?.blendIn ?: 0.1f
        var blendOut = parent?.blendOut ?: 0.15f
        if (blend != null) {
            val bf = Fields(issues, f.sub("blend"), blend, listOf("in", "out"))
            blendIn = bf.float("in", blendIn, 0f, 5f)
            blendOut = bf.float("out", blendOut, 0f, 5f)
        }
        blendIn = f.float("blend-in", blendIn, 0f, 5f)
        blendOut = f.float("blend-out", blendOut, 0f, 5f)
        // 连招默认 70% 可接（旧 cancel-at 默认值）；其余动作默认播完才能接
        val cancel = f.time("cancel") ?: parent?.cancel ?: if (isMelee) TimeSpec(0.7f, TimeSpec.Unit.PERCENT) else null
        val events = f.array("events")?.let { parseEvents(it, f.sub("events")) } ?: parent?.events ?: emptyList()
        val windows = f.obj("windows")?.let { parseWindows(it, f.sub("windows")) } ?: parent?.windows ?: WindowsDef.NONE
        val motion = f.obj("motion")?.let { parseMotion(it, f.sub("motion")) } ?: parent?.motion
        val branch = LinkedHashMap<String, String>()
        (parent?.branch ?: emptyMap()).let { branch.putAll(it) }
        f.obj("branch")?.entrySet()?.forEach { (trigger, target) ->
            if (target.isJsonPrimitive) branch[trigger.lowercase()] = target.asString
            else issues.error("${f.sub("branch")}.$trigger", "应为动作 id")
        }
        return StepDef(
            clip = clip,
            cancel = cancel,
            blendIn = blendIn,
            blendOut = blendOut,
            speed = f.float("speed", parent?.speed ?: 1f, -10f, 10f),
            loop = f.bool("loop", parent?.loop ?: false),
            events = events,
            windows = windows,
            motion = motion,
            branch = branch
        )
    }

    private fun parseClipRef(e: JsonElement?, cp: String): ClipRef? {
        if (e == null) return null
        if (e.isJsonPrimitive) return ClipRef(e.asString.trim(), emptyMap())
        if (!e.isJsonObject) {
            issues.error(cp, "应为剪辑名或 {by-direction: {...}}")
            return null
        }
        val f = Fields(issues, cp, e.asJsonObject, listOf("by-direction"))
        val dirs = LinkedHashMap<String, String>()
        val valid = setOf("forward", "backward", "left", "right", "forward_left", "forward_right", "backward_left", "backward_right", "none")
        f.obj("by-direction")?.entrySet()?.forEach { (dir, clip) ->
            val d = dir.lowercase()
            if (d !in valid) issues.error("$cp.by-direction.$dir", "方向只能是 ${valid.joinToString()}" + DefParser.hint(d, valid))
            if (clip.isJsonPrimitive) dirs[d] = clip.asString else issues.error("$cp.by-direction.$dir", "应为剪辑名")
        }
        if (dirs.isEmpty()) issues.error(cp, "by-direction 至少要有一个方向")
        return ClipRef(null, dirs)
    }

    private fun parseEvents(array: com.google.gson.JsonArray, ep: String): List<EventDef> {
        val out = ArrayList<EventDef>()
        array.forEachIndexed { i, e ->
            val p = "$ep[$i]"
            if (!e.isJsonObject) {
                issues.error(p, "应为 {at: 时间, sound|particle|camera|script|server: ...}")
                return@forEachIndexed
            }
            val obj = e.asJsonObject
            val kindKeys = mapOf(
                "sound" to EventDef.Kind.SOUND,
                "particle" to EventDef.Kind.PARTICLE,
                "camera" to EventDef.Kind.CAMERA,
                "script" to EventDef.Kind.SCRIPT,
                "server" to EventDef.Kind.SERVER,
                // 服务端事件的简写
                "mm-skill" to EventDef.Kind.SERVER,
                "command" to EventDef.Kind.SERVER
            )
            val present = kindKeys.keys.filter { obj.has(it) }
            if (present.isEmpty()) {
                issues.error(p, "缺少事件类型：sound / particle / camera / script / server")
                return@forEachIndexed
            }
            if (present.size > 1) issues.error(p, "一个事件只能是一种：同时写了 ${present.joinToString()}")
            val kindKey = present.first()
            val kind = kindKeys.getValue(kindKey)
            val allowed = when (kind) {
                EventDef.Kind.SOUND -> listOf("at", "sound", "volume", "pitch")
                EventDef.Kind.PARTICLE -> listOf("at", "particle", "locator", "count", "offset", "spread", "speed")
                EventDef.Kind.CAMERA -> listOf("at", "camera", "radius")
                EventDef.Kind.SCRIPT -> listOf("at", "script")
                EventDef.Kind.SERVER -> listOf("at", "server", "mm-skill", "command")
            }
            val f = Fields(issues, p, obj, allowed)
            val at = f.time("at") ?: run {
                issues.error("$p.at", "缺少 at（第几秒 / 12t / 70%）")
                TimeSpec.ZERO
            }
            val script = if (kind == EventDef.Kind.SCRIPT) f.expr("script", scriptOptions) else null
            if (kind == EventDef.Kind.CAMERA && f.obj("camera") == null) issues.error("$p.camera", "应为相机参数段")
            out += EventDef(at, kind, obj, script)
        }
        return out.sortedBy { if (it.at.unit == TimeSpec.Unit.PERCENT) it.at.value * 1000f else it.at.value }
    }

    private fun parseRanges(e: JsonElement, rp: String): List<Range> {
        if (!e.isJsonArray) {
            issues.error(rp, "应为 [开始, 结束] 或多个区间")
            return emptyList()
        }
        val array = e.asJsonArray
        // [[0, 0.2], [0.4, 0.6]]
        if (array.size() > 0 && array[0].isJsonArray) {
            return array.flatMapIndexed { i, item -> parseRanges(item, "$rp[$i]") }
        }
        if (array.size() != 2) {
            issues.error(rp, "区间应为 [开始, 结束]")
            return emptyList()
        }
        val from = parseTime(issues, "$rp[0]", array[0]) ?: return emptyList()
        val to = parseTime(issues, "$rp[1]", array[1]) ?: return emptyList()
        return listOf(Range(from, to))
    }

    private fun parseWindows(obj: JsonObject, wp: String): WindowsDef {
        val f = Fields(issues, wp, obj, listOf("invulnerable", "suppress-attack", "lock"))
        val locks = LinkedHashMap<String, List<Range>>()
        val lockKinds = setOf("move", "jump", "sneak", "turn", "attack", "use")
        f.obj("lock")?.entrySet()?.forEach { (kind, value) ->
            val k = kind.lowercase()
            if (k !in lockKinds) issues.error("$wp.lock.$kind", "只能锁 ${lockKinds.joinToString()}" + DefParser.hint(k, lockKinds))
            locks[k] = parseRanges(value, "$wp.lock.$kind")
        }
        return WindowsDef(
            invulnerable = f.element("invulnerable")?.let { parseRanges(it, f.sub("invulnerable")) } ?: emptyList(),
            suppressAttack = f.element("suppress-attack")?.let { parseRanges(it, f.sub("suppress-attack")) } ?: emptyList(),
            locks = locks
        )
    }

    private fun parseMotion(obj: JsonObject, mp: String): MotionDef {
        val f = Fields(issues, mp, obj, listOf("distance", "duration", "curve", "vertical"))
        val curve = f.string("curve")?.lowercase() ?: "ease_out"
        if (curve !in setOf("linear", "ease_out", "ease_in", "ease_in_out")) {
            issues.error(f.sub("curve"), "只能是 linear / ease_out / ease_in / ease_in_out")
        }
        return MotionDef(
            distance = f.float("distance", 0f, 0f, 64f),
            duration = f.float("duration", 0f, 0f, 30f),
            curve = curve,
            vertical = f.float("vertical", 0f, -50f, 50f)
        )
    }
}
