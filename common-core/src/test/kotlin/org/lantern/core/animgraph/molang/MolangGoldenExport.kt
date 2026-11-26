package org.lantern.core.animgraph.molang

import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import java.io.File
import kotlin.test.Test

/**
 * 给 pumpkin/lantern-molang 导出 molang 校验对照样例：每条表达式在给定选项下 [Molang.check] 的结果
 * （错误信息原文）与宽松模式的警告。只在设置了 LANTERN_GOLDEN_OUT 时写文件：
 *
 *   LANTERN_GOLDEN_OUT="$PWD/pumpkin/lantern-molang/tests/golden" ./gradlew :common-core:test --tests '*MolangGoldenExport*' --rerun
 */
class MolangGoldenExport {

    private class Case(
        val source: String,
        val strict: Boolean = false,
        val variables: Map<String, MolangType>? = null,
        val allowAssign: Boolean = true
    )

    private val declared = mapOf("weapon" to MolangType.STRING, "speed" to MolangType.NUMBER, "exhausted" to MolangType.NUMBER)

    private fun cases(): List<Case> {
        val plain = listOf(
            // 合法
            "1", "  2.5 ", ".5", "1.5f", "1e3", "-3", "!0", "1 + 2 * 3", "(1 + 2) * 3", "10 / 4 - 1",
            "1 < 2 && 2 <= 3 || 0", "1 == 1 ? 2 : 3", "q.health ?? 5", "0 ? 1", "1 ?? 2 ?? 3",
            "q.ground_speed > 1", "q.is_on_ground", "Query.Is_On_Ground", "query.ground_speed",
            "q.modified_distance_moved", "q.head_x_rotation", "q.mainhand_type == 'sword'",
            "q.using == 'bow' && q.use_time > 0.5", "q.item_name_has('法杖')", "q.item_lore_has('重型')",
            "q.offhand_name_has('盾')", "q.in_state('locomotion', 'jump')", "q.layer_weight('upper')",
            "q.action_active('roll')", "q.action_time('roll') > 0.2", "q.layer_state_time('base')",
            "math.sin(90)", "math.clamp(q.ground_speed / 4.3, 0.5, 1.5)", "math.lerp(0, 10, 0.5)",
            "math.lerprotate(350, 10, 0.5)", "math.min_angle(370)", "math.hermite_blend(0.5)",
            "math.random(0, 1)", "math.random_integer(1, 6)", "math.die_roll(2, 1, 6)", "math.pi * 2",
            "math.abs(-1) + math.floor(1.5) + math.ceil(1.2) + math.round(1.5) + math.trunc(-1.5)",
            "math.pow(2, 3) + math.sqrt(4) + math.exp(0) + math.ln(1) + math.mod(5, 3)",
            "math.max(1, 2) + math.min(1, 2) + math.sign(-2) + math.asin(1) + math.acos(1) + math.atan(1) + math.atan2(1, 1)",
            "math.ease_in_quad(0.5)", "math.ease_out_cubic(0.5)", "math.ease_in_out_sine(0.5)",
            "t.x = 1; t.y = t.x + 1; return t.y;", "v.speed = 2; return v.speed * 2;", "{ t.a = 1; }; t.a",
            "variable.speed", "temp.x", "'abc' == 'abc'", "'a' != 'b'",
            // 错误
            "", "   ", "1 2", "1 + * 2", "(1 + 2", "1 + 2)", "foo.bar", "q.", "1 = 2", "'abc", "\"abc\"",
            "loop(3, {})", "for_each(t.x, q.list, {})", "break", "continue", "q.mainhand_type + 1",
            "q.mainhand_type == 1", "'a' * 2", "-'a'", "!'a'", "math.sin('x')", "q.item_lore_has()",
            "q.item_lore_has(1)", "q.ground_speed(1)", "q.item_lore_has", "math.clamp(1, 2)", "math.sin()",
            "q.unknown_query", "math.nope(1)", "1 ? 'a' : 2", "#", "1 && ", "q.health >", "a", "q.health.x",
            "return", "return 1; 2", "t.x = 'a'; t.x * 2", "1 + 2 // 注释", "1.2.3", "q.in_state('a')",
            "(((((((((((((((((((((((((((((((1)))))))))))))))))))))))))))))))", "v.x = q.mainhand_type; v.x == 'a'",
            "这是中文表达式", "q.health > 0 && 法杖"
        )
        val list = ArrayList<Case>()
        plain.forEach { list += Case(it) }
        listOf("q.unknown_query", "math.nope(1)", "q.ground_sped > 1", "q.modified_swing", "q.ground_speed > 1", "query.is_moving")
            .forEach { list += Case(it, strict = true) }
        listOf(
            "v.weapon == 'greatsword'", "v.wepon == 'greatsword'", "v.weapon * 2", "v.speed * 2", "v.exhausted > 0.5",
            "v.undeclared", "v.speed = 1", "v.weapon = 'x'", "v.weapon = 1", "t.local = 1; t.local", "v.speed == 'fast'"
        ).forEach { list += Case(it, strict = true, variables = declared) }
        listOf("v.x = 1", "v.speed = 2", "t.y = 1; t.y", "v.speed > 1").forEach {
            list += Case(it, strict = true, variables = declared, allowAssign = false)
        }
        return list
    }

    @Test
    fun `export molang check samples for the Rust port`() {
        val out = System.getenv("LANTERN_GOLDEN_OUT")?.takeIf { it.isNotBlank() } ?: return
        val samples = JsonArray()
        for (case in cases()) {
            val warnings = ArrayList<String>()
            val options = MolangOptions(
                strict = case.strict,
                variables = case.variables?.let { vars -> { name: String -> vars[name] } },
                allowAssign = case.allowAssign,
                warnings = warnings
            )
            val error = Molang.check(case.source, options)
            samples.add(JsonObject().also { o ->
                o.addProperty("source", case.source)
                o.addProperty("strict", case.strict)
                o.add("variables", case.variables?.let { vars ->
                    JsonObject().also { v -> vars.forEach { (k, t) -> v.addProperty(k, t.name.lowercase()) } }
                } ?: JsonNull.INSTANCE)
                o.addProperty("allowAssign", case.allowAssign)
                o.add("error", error?.let { com.google.gson.JsonPrimitive(it) } ?: JsonNull.INSTANCE)
                o.add("warnings", JsonArray().also { a -> warnings.forEach(a::add) })
            })
        }
        val root = JsonObject()
        root.add("samples", samples)
        val dir = File(out).also { it.mkdirs() }
        File(dir, "molang-samples.json").writeText(
            GsonBuilder().disableHtmlEscaping().serializeNulls().setPrettyPrinting().create().toJson(root),
            Charsets.UTF_8
        )
    }
}
