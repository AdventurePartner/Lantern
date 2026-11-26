package org.lantern.core.animgraph.molang

import com.google.gson.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class MolangTest {

    private val env = MolangEnv()

    private fun eval(src: String, options: MolangOptions = MolangOptions.LENIENT): Double =
        Molang.compile(src, options).eval(env)

    private fun assertNear(expected: Double, actual: Double) =
        assertTrue(kotlin.math.abs(expected - actual) < 1e-9, "期望 $expected，实际 $actual")

    @Test
    fun arithmeticPrecedence() {
        assertEquals(7.0, eval("1 + 2 * 3"))
        assertEquals(9.0, eval("(1 + 2) * 3"))
        assertEquals(-1.0, eval("1 - 2"))
        assertEquals(2.0, eval("8 / 2 / 2"))
        assertEquals(-6.0, eval("-2 * 3"))
        assertEquals(1.0, eval("!0"))
        assertEquals(0.0, eval("!5"))
    }

    @Test
    fun divisionByZeroIsZero() {
        assertEquals(0.0, eval("5 / 0"))
        assertEquals(0.0, eval("math.mod(5, 0)"))
    }

    @Test
    fun numberForms() {
        assertEquals(0.5, eval(".5"))
        assertEquals(1.5, eval("1.5f"))
        assertEquals(1000.0, eval("1e3"))
        assertEquals(2.0, eval("1. + 1"))
    }

    @Test
    fun comparisonAndLogic() {
        assertEquals(1.0, eval("1 < 2 && 2 <= 2"))
        assertEquals(0.0, eval("1 > 2 || 3 >= 4"))
        assertEquals(1.0, eval("1 == 1"))
        assertEquals(1.0, eval("1 != 2"))
        // 比较低于加法：1 + 1 == 2
        assertEquals(1.0, eval("1 + 1 == 2"))
        assertEquals(1.0, eval("true && !false"))
    }

    @Test
    fun conditionals() {
        assertEquals(10.0, eval("1 ? 10 : 20"))
        assertEquals(20.0, eval("0 ? 10 : 20"))
        // 二元条件：假时得 0
        assertEquals(0.0, eval("0 ? 10"))
        assertEquals(10.0, eval("2 > 1 ? 10"))
        // 右结合
        assertEquals(3.0, eval("0 ? 1 : 0 ? 2 : 3"))
    }

    @Test
    fun trigonometryUsesDegrees() {
        assertNear(1.0, eval("math.sin(90)"))
        assertNear(-1.0, eval("math.cos(180)"))
        assertNear(45.0, eval("math.atan2(1, 1)"))
        assertNear(Math.PI, eval("math.pi"))
    }

    @Test
    fun mathFunctions() {
        assertEquals(5.0, eval("math.clamp(9, 0, 5)"))
        assertEquals(15.0, eval("math.lerp(10, 20, 0.5)"))
        assertEquals(-170.0, eval("math.min_angle(190)"))
        assertEquals(170.0, eval("math.lerprotate(170, -170, 0)"))
        // 走最短弧：170 → -170 只差 20 度，过半在 180
        assertNear(180.0, eval("math.lerprotate(170, -170, 0.5)"))
        assertEquals(0.5, eval("math.hermite_blend(0.5)"))
        assertEquals(0.25, eval("math.inverse_lerp(0, 4, 1)"))
        assertEquals(3.0, eval("math.trunc(3.7)"))
        assertEquals(-3.0, eval("math.trunc(-3.7)"))
        assertEquals(15.0, eval("math.ease_in_quad(10, 20, 0.5) * 2 - 10 + 0"))
        val r = eval("math.random(2, 3)")
        assertTrue(r >= 2.0 && r <= 3.0)
        val ri = eval("math.random_integer(1, 3)")
        assertTrue(ri == 1.0 || ri == 2.0 || ri == 3.0)
    }

    @Test
    fun constantsFold() {
        assertTrue(Molang.compile("math.sin(30) * 2 + 1").isConstant)
        assertTrue(!Molang.compile("q.anim_time * 2").isConstant)
        assertTrue(!Molang.compile("math.random(0, 1)").isConstant)
    }

    @Test
    fun caseInsensitiveNames() {
        env.setQuery(MolangQueries.GROUND_SPEED, 4.0)
        assertEquals(4.0, eval("Query.Ground_Speed"))
        assertEquals(4.0, eval("q.ground_speed"))
        env.setQuery(MolangQueries.PITCH, 30.0)
        assertEquals(30.0, eval("query.head_x_rotation"))
    }

    @Test
    fun variablesAndTemps() {
        val id = MolangSymbolTable.VARIABLES.id("amp")
        env.variables[id] = 2.5
        assertEquals(5.0, eval("v.amp * 2"))
        assertEquals(5.0, eval("variable.amp * 2"))
        assertEquals(3.0, eval("t.x = 1; t.y = t.x + 2; return t.y;"))
        // 未设置的变量读 0，?? 回落
        assertEquals(0.0, eval("v.never_set"))
        assertEquals(7.0, eval("v.never_set ?? 7"))
        assertEquals(2.5, eval("v.amp ?? 7"))
    }

    @Test
    fun complexExpressionsAndBlocks() {
        assertEquals(0.0, eval("v.a = 1; v.b = 2;"))
        assertEquals(3.0, eval("v.a = 1; v.b = 2; return v.a + v.b;"))
        assertEquals(5.0, eval("1 ? { return 5; }; return 9;"))
        assertEquals(9.0, eval("0 ? { return 5; }; return 9;"))
        // 嵌套块里的 return 冒泡到最外层，求值结束后状态复位
        assertEquals(4.0, eval("1 ? { 1 ? { return 4; }; }; return 8;"))
        assertEquals(2.0, eval("1 + 1"))
    }

    @Test
    fun strings() {
        env.setQuery(MolangQueries.MAINHAND_TYPE, "sword")
        assertEquals(1.0, eval("q.mainhand_type == 'sword'"))
        assertEquals(0.0, eval("q.mainhand_type == 'axe'"))
        assertEquals(1.0, eval("q.mainhand_type != 'axe'"))
        // 字符串保留大小写与中文
        env.setQuery(MolangQueries.MAINHAND_ID, "Lantern:重剑")
        assertEquals(1.0, eval("q.mainhand_id == 'Lantern:重剑'"))
    }

    @Test
    fun typeErrors() {
        assertFailsWith<MolangException> { eval("q.mainhand_type + 1") }
        assertFailsWith<MolangException> { eval("q.mainhand_type == 1") }
        assertFailsWith<MolangException> { eval("'a' * 2") }
        assertFailsWith<MolangException> { eval("math.sin('x')") }
    }

    @Test
    fun functionQueries() {
        env.functions = MolangFunctions { fn, args ->
            when (fn) {
                MolangQueries.ITEM_LORE_HAS -> if (MolangStrings.lookup(args[0]) == "重型") 1.0 else 0.0
                MolangQueries.IN_STATE ->
                    if (MolangStrings.lookup(args[0]) == "base" && MolangStrings.lookup(args[1]) == "jump") 1.0 else 0.0
                else -> 0.0
            }
        }
        assertEquals(1.0, eval("q.item_lore_has('重型')"))
        assertEquals(0.0, eval("q.item_lore_has('轻型')"))
        assertEquals(1.0, eval("q.in_state('base', 'jump')"))
        assertFailsWith<MolangException> { eval("q.item_lore_has()") }
        assertFailsWith<MolangException> { eval("q.item_lore_has(1)") }
        assertFailsWith<MolangException> { eval("q.ground_speed(1)") }
        assertFailsWith<MolangException> { eval("q.item_lore_has") }
        env.functions = MolangFunctions.NONE
    }

    @Test
    fun unknownQueriesLenientVsStrict() {
        val warnings = ArrayList<String>()
        assertEquals(0.0, eval("q.modified_swing + 1 - 1", MolangOptions(warnings = warnings)))
        assertEquals(1, warnings.size)
        assertFailsWith<MolangException> { eval("q.modified_swing", MolangOptions(strict = true)) }
        assertFailsWith<MolangException> { eval("math.nope(1)", MolangOptions(strict = true)) }
    }

    @Test
    fun declaredVariables() {
        val declared = MolangOptions(strict = true, variables = { name -> if (name == "weapon") MolangType.STRING else null })
        Molang.compile("v.weapon == 'greatsword'", declared)
        assertFailsWith<MolangException> { Molang.compile("v.wepon == 'greatsword'", declared) }
        assertFailsWith<MolangException> { Molang.compile("v.weapon * 2", declared) }
        val noAssign = MolangOptions(strict = true, allowAssign = false)
        assertFailsWith<MolangException> { Molang.compile("v.x = 1", noAssign) }
    }

    @Test
    fun syntaxErrorsCarryPosition() {
        val e = assertFailsWith<MolangException> { Molang.compile("1 + * 2") }
        assertEquals(4, e.position)
        assertTrue(e.message.contains("▶"))
        assertFailsWith<MolangException> { Molang.compile("(1 + 2") }
        assertFailsWith<MolangException> { Molang.compile("foo.bar") }
        assertFailsWith<MolangException> { Molang.compile("q.") }
        assertFailsWith<MolangException> { Molang.compile("1 = 2") }
        assertFailsWith<MolangException> { Molang.compile("loop(3, {})") }
        assertFailsWith<MolangException> { Molang.compile("'abc") }
        assertFailsWith<MolangException> { Molang.compile("") }
        assertFailsWith<MolangException> { Molang.compile("1 2") }
    }

    @Test
    fun jsonValues() {
        assertEquals(3.0, Molang.compile(JsonPrimitive(3)).eval(env))
        assertEquals(1.0, Molang.compile(JsonPrimitive(true)).eval(env))
        assertEquals(4.0, Molang.compile(JsonPrimitive("2 * 2")).eval(env))
        assertTrue(Molang.compile(JsonPrimitive("12.5")).isConstant)
    }

    @Test
    fun checkReturnsMessage() {
        assertEquals(null, Molang.check("q.ground_speed > 1", MolangOptions(strict = true)))
        val msg = Molang.check("q.ground_sped > 1", MolangOptions(strict = true))
        assertTrue(msg != null && msg.contains("q.ground_sped"))
    }
}
