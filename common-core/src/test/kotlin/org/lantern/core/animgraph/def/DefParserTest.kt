package org.lantern.core.animgraph.def

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DefParserTest {

    private fun json(s: String): JsonObject = JsonParser.parseString(s).asJsonObject

    private fun parse(s: String): Pair<AnimDefs, DefIssues> {
        val issues = DefIssues()
        return DefParser.parse(json(s), issues) to issues
    }

    private val minimal = """
        {
          "rigs": {"humanoid": {"masks": {"upper": ["body", "head"], "lower": {"rest-of": "upper"}}}},
          "params": {"class": {"type": "enum", "values": ["none", "mage"]}},
          "graphs": {"g": {
            "rig": "humanoid",
            "clipsets": {"default": {"library": "lib", "clips": {"idle": "待机", "walk": "行走"}}},
            "params": {"tired": {"expr": "q.health < 6", "damp": 0.5}},
            "nodes": {
              "loco": {"select": [
                {"when": "q.is_moving", "clip": "@walk", "sync": "gait"},
                "@idle"
              ], "min-time": 0.15}
            },
            "layers": [
              {"name": "base", "node": "loco"},
              {"name": "upper", "slot": "upper", "mask": {"upper": 1, "lower": "1 - v.tired"}}
            ],
            "actions": ["swing"]
          }},
          "actions": {"swing": {"trigger": "attack", "slot": "upper", "steps": [{"clip": "@walk"}, {"clip": "@idle", "cancel": "80%"}]}}
        }
    """

    @Test
    fun parsesMinimalBundle() {
        val (defs, issues) = parse(minimal)
        assertFalse(issues.hasErrors, issues.list.joinToString("\n"))
        val g = defs.graphs.getValue("g")
        assertEquals(listOf("base", "upper"), g.layers.map { it.name })
        assertEquals(mapOf("upper" to "upper"), g.slots)
        val loco = assertIs<SelectNodeDef>(g.nodes.getValue("loco"))
        assertEquals(0.15f, loco.minTime)
        assertEquals("gait", (loco.options[0].node as ClipNodeDef).sync)
        val swing = defs.actions.getValue("swing")
        assertEquals(Authority.PREDICTED, swing.authority)
        assertEquals(2, swing.steps.size)
        // 攻击动作默认 70% 可接，显式写的覆盖
        assertEquals(0.7f, swing.steps[0].cancel!!.value, 1e-6f)
        assertEquals(0.8f, swing.steps[1].cancel!!.value, 1e-6f)
        assertTrue(g.params.getValue("tired").derived)
        assertEquals(ParamType.ENUM, defs.params.getValue("class").type)
    }

    @Test
    fun reportsErrorsWithPathsAndHints() {
        val (_, issues) = parse(
            """
            {"graphs": {"g": {
              "clipsets": {"default": {"library": "lib", "clips": {}}},
              "layers": [{"name": "base", "node": {"clip": "@idle", "lop": "loop"}},
                         {"name": "x", "node": {"states": {"a": "@idle"}, "transitions": [{"to": "b", "when": "q.is_movin"}]}}],
              "actions": ["missing_action"]
            }}}
            """
        )
        val text = issues.list.joinToString("\n")
        assertTrue(issues.list.any { !it.error && it.path == "graphs.g.layers.base.node.lop" && it.message.contains("loop") }, text)
        assertTrue(issues.list.any { it.error && it.message.contains("q.is_movin") }, text)
        assertTrue(issues.list.any { it.error && it.message.contains("状态 'b' 不存在") }, text)
        assertTrue(issues.list.any { it.error && it.message.contains("missing_action") }, text)
    }

    @Test
    fun undeclaredParamIsAnError() {
        val (_, issues) = parse(
            """{"graphs": {"g": {"layers": [{"name": "a", "node": {"clip": "@x"}, "weight": "v.nope"}]}}}"""
        )
        assertTrue(issues.list.any { it.error && it.message.contains("v.nope") }, issues.list.joinToString("\n"))
    }

    @Test
    fun actionSlotMustExistInGraph() {
        val (_, issues) = parse(
            """
            {"graphs": {"g": {"layers": [{"name": "full", "slot": "full"}], "actions": ["a"]}},
             "actions": {"a": {"key": "left_alt", "slot": "upper", "clip": "roll"}}}
            """
        )
        assertTrue(issues.list.any { it.error && it.path == "actions.a.slot" }, issues.list.joinToString("\n"))
    }

    @Test
    fun timeSpecs() {
        val (defs, issues) = parse(
            """
            {"graphs": {"g": {"layers": [{"name": "full", "slot": "full"}], "actions": ["a"]}},
             "actions": {"a": {"key": "x", "slot": "full", "clip": "c", "cooldown": 0.8,
               "windows": {"invulnerable": ["2t", 0.5], "lock": {"attack": [[0, "50%"], ["60%", "100%"]]}},
               "events": [{"at": "10t", "sound": "lantern:roll"}, {"at": 0.05, "mm-skill": "Dust"}]}}}
            """
        )
        assertFalse(issues.hasErrors, issues.list.joinToString("\n"))
        val step = defs.actions.getValue("a").steps[0]
        assertEquals(0.1f, step.windows.invulnerable[0].from.value, 1e-6f)
        assertEquals(2, step.windows.locks.getValue("attack").size)
        assertEquals(TimeSpec.Unit.PERCENT, step.windows.locks.getValue("attack")[1].to.unit)
        // 事件按时间排序
        assertEquals(EventDef.Kind.SERVER, step.events[0].kind)
        assertEquals(0.5f, step.events[1].at.value, 1e-6f)
    }

    @Test
    fun expanderMergesAndOverrides() {
        val issues = DefIssues()
        val graphs = mapOf(
            "base" to json(
                """
                {"clipsets": {"default": {"library": "lib", "clips": {"idle": "待机", "walk": "行走"}}},
                 "nodes": {"loco": {"states": {"idle": "@idle", "walk": "@walk"}, "transitions": []}},
                 "layers": [{"name": "base", "node": "loco"}, {"name": "upper", "slot": "upper"}],
                 "actions": ["a", "b"]}
                """
            ),
            "child" to json(
                """
                {"extends": "base",
                 "clipsets": {"default": {"clips": {"idle": "重剑待机"}}},
                 "layers": [{"name": "look", "node": "@look", "blend": "additive"}],
                 "actions": ["-a", "c"],
                 "override": {"loco.states.idle": {"clip": "@idle", "loop": "hold"}}}
                """
            )
        )
        val out = GraphExpander.expand(graphs, issues)
        assertFalse(issues.hasErrors, issues.list.joinToString("\n"))
        val child = out.getValue("child")
        val clips = child.getAsJsonObject("clipsets").getAsJsonObject("default")
        assertEquals("lib", clips.get("library").asString)
        assertEquals("重剑待机", clips.getAsJsonObject("clips").get("idle").asString)
        assertEquals("行走", clips.getAsJsonObject("clips").get("walk").asString)
        assertEquals(3, child.getAsJsonArray("layers").size())
        assertEquals("hold", child.getAsJsonObject("nodes").getAsJsonObject("loco").getAsJsonObject("states")
            .getAsJsonObject("idle").get("loop").asString)
        // 父图不受影响
        assertEquals("@idle", out.getValue("base").getAsJsonObject("nodes").getAsJsonObject("loco")
            .getAsJsonObject("states").get("idle").asString)

        val parseIssues = DefIssues()
        val root = JsonObject()
        val graphsObj = JsonObject()
        graphsObj.add("child", child)
        root.add("graphs", graphsObj)
        val defs = DefParser.parse(root, parseIssues)
        assertEquals(listOf("b", "c"), defs.graphs.getValue("child").actions)
    }

    @Test
    fun expanderDetectsCycles() {
        val issues = DefIssues()
        GraphExpander.expand(mapOf("a" to json("""{"extends": "b"}"""), "b" to json("""{"extends": "a"}""")), issues)
        assertNotNull(issues.list.firstOrNull { it.message.contains("继承成环") })
    }
}
