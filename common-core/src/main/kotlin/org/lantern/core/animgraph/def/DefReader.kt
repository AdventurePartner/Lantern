package org.lantern.core.animgraph.def

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import org.lantern.core.animgraph.molang.ConstExpr
import org.lantern.core.animgraph.molang.Molang
import org.lantern.core.animgraph.molang.MolangException
import org.lantern.core.animgraph.molang.MolangExpr
import org.lantern.core.animgraph.molang.MolangOptions

/** 一条解析问题。[path] 形如 `graphs.knight.layers[1].mask`，服务端据此换算成 文件:行 */
class DefIssue(val path: String, val message: String, val error: Boolean) {
    override fun toString(): String = "${if (error) "错误" else "警告"} $path：$message"
}

/** 解析过程的问题收集 */
class DefIssues {
    val list = ArrayList<DefIssue>()

    fun error(path: String, message: String) {
        list += DefIssue(path, message, true)
    }

    fun warn(path: String, message: String) {
        list += DefIssue(path, message, false)
    }

    val hasErrors: Boolean get() = list.any { it.error }
}

/**
 * 带路径的 json 对象读取器：类型不对、缺字段、未知字段都记成问题而不是抛异常，
 * 一次加载能把所有问题一起报出来
 */
internal class Fields(
    val issues: DefIssues,
    val path: String,
    val obj: JsonObject,
    allowed: Collection<String>
) {
    init {
        for (key in obj.keySet()) {
            if (key !in allowed) {
                val hint = closest(key, allowed)
                issues.warn(sub(key), "未知字段 '$key'" + (hint?.let { "，是不是想写 '$it'？" } ?: "，可用字段：${allowed.joinToString()}"))
            }
        }
    }

    fun sub(key: String) = if (path.isEmpty()) key else "$path.$key"

    fun has(key: String) = obj.has(key) && !obj.get(key).isJsonNull

    fun element(key: String): JsonElement? = obj.get(key)?.takeIf { !it.isJsonNull }

    fun string(key: String, required: Boolean = false): String? {
        val e = element(key)
        if (e == null) {
            if (required) issues.error(sub(key), "缺少必填字段")
            return null
        }
        if (!e.isJsonPrimitive) {
            issues.error(sub(key), "应为文本")
            return null
        }
        return e.asString.trim().takeIf { it.isNotEmpty() } ?: run {
            if (required) issues.error(sub(key), "不能为空")
            null
        }
    }

    fun float(key: String, default: Float, min: Float = -Float.MAX_VALUE, max: Float = Float.MAX_VALUE): Float {
        val e = element(key) ?: return default
        val v = if (e.isJsonPrimitive) e.asString.toFloatOrNull() else null
        if (v == null) {
            issues.error(sub(key), "应为数字")
            return default
        }
        if (v < min || v > max) {
            issues.error(sub(key), "应在 $min ~ $max 之间")
            return v.coerceIn(min, max)
        }
        return v
    }

    fun floatOrNull(key: String): Float? {
        val e = element(key) ?: return null
        val v = if (e.isJsonPrimitive) e.asString.toFloatOrNull() else null
        if (v == null) issues.error(sub(key), "应为数字")
        return v
    }

    fun int(key: String, default: Int): Int {
        val e = element(key) ?: return default
        val v = if (e.isJsonPrimitive) e.asString.toDoubleOrNull()?.toInt() else null
        if (v == null) {
            issues.error(sub(key), "应为整数")
            return default
        }
        return v
    }

    fun bool(key: String, default: Boolean): Boolean {
        val e = element(key) ?: return default
        if (e.isJsonPrimitive) {
            when (e.asString.lowercase()) {
                "true", "yes", "on" -> return true
                "false", "no", "off" -> return false
            }
        }
        issues.error(sub(key), "应为 true 或 false")
        return default
    }

    fun obj(key: String): JsonObject? {
        val e = element(key) ?: return null
        if (!e.isJsonObject) {
            issues.error(sub(key), "应为键值段")
            return null
        }
        return e.asJsonObject
    }

    fun array(key: String): JsonArray? {
        val e = element(key) ?: return null
        if (!e.isJsonArray) {
            issues.error(sub(key), "应为列表")
            return null
        }
        return e.asJsonArray
    }

    /** 文本或文本列表 */
    fun strings(key: String): List<String>? {
        val e = element(key) ?: return null
        return when {
            e.isJsonPrimitive -> listOf(e.asString.trim())
            e.isJsonArray -> e.asJsonArray.mapNotNull { if (it.isJsonPrimitive) it.asString.trim() else null }
            else -> {
                issues.error(sub(key), "应为文本或文本列表")
                null
            }
        }
    }

    fun expr(key: String, options: MolangOptions): MolangExpr? {
        val e = element(key) ?: return null
        return compileExpr(issues, sub(key), e, options)
    }

    fun time(key: String): TimeSpec? {
        val e = element(key) ?: return null
        return parseTime(issues, sub(key), e)
    }

    companion object {
        /** 编辑距离最近的候选（拼写提示），差得太远返回 null */
        fun closest(word: String, candidates: Collection<String>): String? {
            var best: String? = null
            var bestDistance = Int.MAX_VALUE
            for (c in candidates) {
                val d = distance(word.lowercase(), c.lowercase())
                if (d < bestDistance) {
                    bestDistance = d
                    best = c
                }
            }
            return if (best != null && bestDistance <= maxOf(2, word.length / 3)) best else null
        }

        private fun distance(a: String, b: String): Int {
            val dp = IntArray(b.length + 1) { it }
            for (i in 1..a.length) {
                var prev = dp[0]
                dp[0] = i
                for (j in 1..b.length) {
                    val tmp = dp[j]
                    dp[j] = minOf(dp[j] + 1, dp[j - 1] + 1, prev + if (a[i - 1] == b[j - 1]) 0 else 1)
                    prev = tmp
                }
            }
            return dp[b.length]
        }
    }
}

internal fun compileExpr(issues: DefIssues, path: String, e: JsonElement, options: MolangOptions): MolangExpr? {
    if (!e.isJsonPrimitive) {
        issues.error(path, "应为数字或 molang 表达式")
        return null
    }
    return try {
        Molang.compile(e, options)
    } catch (ex: MolangException) {
        issues.error(path, ex.message)
        ConstExpr.ZERO
    }
}

/** 数字 = 秒；`12t` = 刻；`70%` = 剪辑进度；`0.5s` = 秒 */
internal fun parseTime(issues: DefIssues, path: String, e: JsonElement): TimeSpec? {
    if (!e.isJsonPrimitive) {
        issues.error(path, "应为时间：秒数、12t（刻）或 70%（进度）")
        return null
    }
    val raw = e.asString.trim().lowercase()
    val spec = when {
        raw.endsWith("%") -> raw.dropLast(1).trim().toFloatOrNull()?.let { TimeSpec(it / 100f, TimeSpec.Unit.PERCENT) }
        raw.endsWith("t") -> raw.dropLast(1).trim().toFloatOrNull()?.let { TimeSpec(it / 20f, TimeSpec.Unit.SECONDS) }
        raw.endsWith("s") -> raw.dropLast(1).trim().toFloatOrNull()?.let { TimeSpec(it, TimeSpec.Unit.SECONDS) }
        else -> raw.toFloatOrNull()?.let { TimeSpec(it, TimeSpec.Unit.SECONDS) }
    }
    if (spec == null || spec.value < 0f) {
        issues.error(path, "无法识别的时间 '$raw'：写秒数、12t（刻）或 70%（进度）")
        return null
    }
    return spec
}
