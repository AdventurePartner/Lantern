package org.lantern.core.animgraph.clip

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import org.lantern.core.animgraph.molang.ConstExpr
import org.lantern.core.animgraph.molang.Molang
import org.lantern.core.animgraph.molang.MolangException
import org.lantern.core.animgraph.molang.MolangExpr
import org.lantern.core.animgraph.molang.MolangOptions

/**
 * 基岩版 .animation.json 解析。关键帧值形态（Blockbench 导出的全部变体），每轴可为数值或 molang：
 *   [x,y,z] / {"vector": [x,y,z]} / {"pre": .., "post": .., "lerp_mode": "catmullrom|step|linear"}
 *
 * 表达式用宽松模式编译：第三方资产常引用 Lantern 没有的基岩版 query，编成 0 并记进 [warnings]，
 * 不让一个冷门 query 毁掉整段动画
 */
object ClipParser {

    fun parse(root: JsonObject, warnings: MutableList<String> = ArrayList()): Map<String, Clip> {
        val animations = root.getAsJsonObject("animations") ?: return emptyMap()
        val result = LinkedHashMap<String, Clip>()
        for ((name, element) in animations.entrySet()) {
            if (!element.isJsonObject) continue
            val clip = runCatching { parseClip(name, element.asJsonObject, warnings) }
                .onFailure { warnings += "动画 '$name' 解析失败：${it.message}" }
                .getOrNull() ?: continue
            result[name] = clip
        }
        return result
    }

    private fun parseClip(name: String, anim: JsonObject, warnings: MutableList<String>): Clip {
        val options = MolangOptions(strict = false, warnings = warnings)
        val bonesObj = anim.getAsJsonObject("bones") ?: JsonObject()
        val bones = LinkedHashMap<String, BoneTracks>()
        var lastKey = 0f
        for ((boneName, boneElement) in bonesObj.entrySet()) {
            if (!boneElement.isJsonObject) continue
            val bone = boneElement.asJsonObject
            val tracks = BoneTracks(
                rotation = parseTrack(bone.get("rotation"), options, name),
                position = parseTrack(bone.get("position"), options, name),
                scale = parseTrack(bone.get("scale"), options, name)
            )
            for (track in arrayOf(tracks.rotation, tracks.position, tracks.scale)) {
                track.lastOrNull()?.let { lastKey = maxOf(lastKey, it.time) }
            }
            bones[boneName.lowercase()] = tracks
        }
        val events = ArrayList<ClipEvent>()
        parseEffects(anim.get("sound_effects"), ClipEvent.Kind.SOUND, events)
        parseEffects(anim.get("particle_effects"), ClipEvent.Kind.PARTICLE, events)
        parseTimeline(anim.get("timeline"), events, warnings, name)
        events.sortBy { it.time }
        events.lastOrNull()?.let { lastKey = maxOf(lastKey, it.time) }

        // 基岩版没写 animation_length 时长度取最后一个关键帧
        val length = anim.get("animation_length")?.takeIf { it.isJsonPrimitive }?.asFloat ?: lastKey
        val loopElement = anim.get("loop")
        val loop = when {
            loopElement == null || !loopElement.isJsonPrimitive -> null
            loopElement.asJsonPrimitive.isBoolean -> if (loopElement.asBoolean) LoopMode.LOOP else LoopMode.ONCE
            else -> LoopMode.parse(loopElement.asString)
        }
        return Clip(
            name = name,
            length = length,
            loop = loop,
            bones = bones,
            events = events,
            animTimeUpdate = anim.get("anim_time_update")?.let { compileOrNull(it, options, name) },
            blendWeight = anim.get("blend_weight")?.let { compileOrNull(it, options, name) }
        )
    }

    private fun parseTrack(element: JsonElement?, options: MolangOptions, clip: String): Array<Keyframe> {
        if (element == null) return EMPTY
        // 常量轨道："rotation": [x,y,z]（或单个数/表达式，三轴同值）
        if (element.isJsonArray || element.isJsonPrimitive) {
            val v = parseVector(element, options, clip) ?: return EMPTY
            return arrayOf(Keyframe(0f, v, v, Interp.LINEAR))
        }
        if (!element.isJsonObject) return EMPTY
        val obj = element.asJsonObject
        // {"vector": [...]} 也是常量轨道
        if (obj.has("vector") && !obj.has("pre") && !obj.has("post")) {
            val v = parseVector(obj.get("vector"), options, clip) ?: return EMPTY
            return arrayOf(Keyframe(0f, v, v, Interp.LINEAR))
        }
        val frames = ArrayList<Keyframe>()
        for ((timeStr, frameElement) in obj.entrySet()) {
            val time = timeStr.toFloatOrNull() ?: continue
            frames += parseFrame(time, frameElement, options, clip) ?: continue
        }
        frames.sortBy { it.time }
        return frames.toTypedArray()
    }

    private fun parseFrame(time: Float, element: JsonElement, options: MolangOptions, clip: String): Keyframe? {
        if (element.isJsonArray || element.isJsonPrimitive) {
            val v = parseVector(element, options, clip) ?: return null
            return Keyframe(time, v, v, Interp.LINEAR)
        }
        if (!element.isJsonObject) return null
        val obj = element.asJsonObject
        val interp = when (obj.get("lerp_mode")?.takeIf { it.isJsonPrimitive }?.asString?.lowercase()) {
            "catmullrom" -> Interp.CATMULLROM
            "step" -> Interp.STEP
            else -> Interp.LINEAR
        }
        val postElement = obj.get("post") ?: obj.get("vector") ?: obj.get("pre") ?: return null
        val post = parseValue(postElement, options, clip) ?: return null
        val pre = obj.get("pre")?.let { parseValue(it, options, clip) } ?: post
        return Keyframe(time, post, pre, interp)
    }

    private fun parseValue(element: JsonElement, options: MolangOptions, clip: String): Vec3Expr? = when {
        element.isJsonObject -> element.asJsonObject.get("vector")?.let { parseVector(it, options, clip) }
        else -> parseVector(element, options, clip)
    }

    private fun parseVector(element: JsonElement, options: MolangOptions, clip: String): Vec3Expr? {
        if (element.isJsonPrimitive) {
            val e = compileOrNull(element, options, clip) ?: return null
            return Vec3Expr(e, e, e)
        }
        if (!element.isJsonArray) return null
        val array: JsonArray = element.asJsonArray
        if (array.size() < 3) return null
        val x = compileOrNull(array.get(0), options, clip) ?: return null
        val y = compileOrNull(array.get(1), options, clip) ?: return null
        val z = compileOrNull(array.get(2), options, clip) ?: return null
        return Vec3Expr(x, y, z)
    }

    private fun compileOrNull(element: JsonElement, options: MolangOptions, clip: String): MolangExpr? = try {
        Molang.compile(element, options)
    } catch (e: MolangException) {
        options.warnings?.add("动画 '$clip' 的表达式无法编译，按 0 处理：${e.message}")
        ConstExpr.ZERO
    }

    private fun parseEffects(element: JsonElement?, kind: ClipEvent.Kind, out: MutableList<ClipEvent>) {
        if (element == null || !element.isJsonObject) return
        for ((timeStr, value) in element.asJsonObject.entrySet()) {
            val time = timeStr.toFloatOrNull() ?: continue
            val entries = if (value.isJsonArray) value.asJsonArray.toList() else listOf(value)
            for (entry in entries) {
                if (!entry.isJsonObject) continue
                val obj = entry.asJsonObject
                val effect = obj.get("effect")?.takeIf { it.isJsonPrimitive }?.asString ?: continue
                val locator = obj.get("locator")?.takeIf { it.isJsonPrimitive }?.asString?.lowercase()
                out += ClipEvent(time, kind, effect, locator, null)
            }
        }
    }

    private fun parseTimeline(element: JsonElement?, out: MutableList<ClipEvent>, warnings: MutableList<String>, clip: String) {
        if (element == null || !element.isJsonObject) return
        val options = MolangOptions(strict = false, warnings = warnings)
        for ((timeStr, value) in element.asJsonObject.entrySet()) {
            val time = timeStr.toFloatOrNull() ?: continue
            val scripts = if (value.isJsonArray) value.asJsonArray.toList() else listOf(value)
            for (s in scripts) {
                if (!s.isJsonPrimitive) continue
                val expr = compileOrNull(s, options, clip) ?: continue
                out += ClipEvent(time, ClipEvent.Kind.SCRIPT, "", null, expr)
            }
        }
    }

    private val EMPTY = emptyArray<Keyframe>()
}
