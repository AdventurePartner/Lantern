package org.lantern.core.animgraph

import com.google.gson.JsonParser
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.lantern.core.animgraph.clip.Clip
import org.lantern.core.animgraph.clip.ClipParser
import org.lantern.core.animgraph.def.AnimBinding
import org.lantern.core.animgraph.def.AnimBundler
import org.lantern.core.animgraph.def.AnimSource
import org.lantern.core.animgraph.def.YamlJson
import org.lantern.core.animgraph.runtime.Actor
import org.lantern.core.animgraph.runtime.AnimHost
import org.lantern.core.animgraph.runtime.GraphInstance
import org.yaml.snakeyaml.Yaml

/**
 * 内置 lantern:humanoid 的手感回归：同一组剪辑、同一串输入，各阶段稳定后逐骨断言。
 * 期望值是旧 AnimationPlayer 在等价状态表下的输出（删除旧内核前逐帧对照录下），
 * 改内置图或运行时后这里不过，就是开箱手感变了
 */
class BuiltinHumanoidTest {

    private val clipJson = JsonParser.parseString(
        """
        {"animations": {
          "idle": {"animation_length": 1, "loop": true, "bones": {"body": {"rotation": [10, 0, 0]}}},
          "walk": {"animation_length": 1, "loop": true, "bones": {"body": {"rotation": [20, 0, 0]}}},
          "sprint": {"animation_length": 1, "loop": true, "bones": {"body": {"rotation": [25, 0, 0]}}},
          "jump": {"animation_length": 0.5, "bones": {"body": {"rotation": [30, 0, 0]}}},
          "falling": {"animation_length": 0.5, "bones": {"body": {"rotation": [35, 0, 0]}}},
          "attack_right": {"animation_length": 0.5, "bones": {"rightarm": {"rotation": [40, 0, 0]}, "body": {"rotation": [90, 0, 0]}}},
          "attack_left": {"animation_length": 0.5, "bones": {"rightarm": {"rotation": [50, 0, 0]}, "body": {"rotation": [90, 0, 0]}}},
          "head": {"animation_length": 1, "loop": true, "bones": {"head": {"rotation": [5, 0, 0]}}}
        }}
        """
    ).asJsonObject

    private val bundle = AnimBundler.build(
        listOf(AnimSource("<内置>", YamlJson.toJson(Yaml().load<Any>(YamlJson.builtinSource())).asJsonObject)),
        mapOf(
            "test" to AnimBinding(
                "lantern:humanoid", null, "lib",
                listOf("idle", "walk", "sprint", "jump", "falling", "attack_right", "attack_left", "head").associateWith { it }
            )
        )
    )

    @Test
    fun builtinIsClean() {
        assertFalse(bundle.issues.hasErrors, bundle.issues.list.joinToString("\n"))
        assertTrue(bundle.issues.list.isEmpty(), bundle.issues.list.joinToString("\n"))
        assertEquals("binding:test", bundle.bindings["test"])
    }

    @Test
    fun matchesLegacyFeel() {
        val clips: Map<String, Clip> = ClipParser.parse(clipJson)
        val host = object : AnimHost {
            override fun clips(library: String) = if (library == "lib") clips else null
        }
        val graph = GraphInstance(
            UUID.randomUUID(), bundle.defs.graphs.getValue(bundle.bindings.getValue("test")), bundle.defs,
            bundle.defs.rigs["lantern:humanoid"], host, GraphInstance.Role.ENTITY
        )

        val a = Actor()
        a.health = 20f
        a.maxHealth = 20f
        var now = 1_000_000L

        fun run(seconds: Double, change: (Actor) -> Unit = {}) {
            repeat((seconds / 0.05).toInt()) {
                change(a)
                graph.update(a, now)
                now += 50
            }
        }

        fun expect(label: String, bone: String, degrees: Float) {
            val actual = graph.pose[bone]?.get(0)?.let { -Math.toDegrees(it.toDouble()).toFloat() } ?: Float.NaN
            assertEquals(degrees, actual, 0.5f, "$label：$bone 期望 $degrees 实际 $actual\n" + graph.describe().joinToString("\n"))
        }

        run(0.6)
        expect("站立", "body", 10f)
        // 头部叠加层：基线没有 head，加 5 度
        expect("站立", "head", 5f)

        run(0.8) { it.x += 0.15 }
        expect("行走", "body", 20f)

        run(0.8) {
            it.sprinting = true
            it.x += 0.3
        }
        expect("疾跑", "body", 25f)

        run(0.6) { it.sprinting = false }
        expect("停下", "body", 10f)

        // 起跳后长时间下落：跳跃播完后交给跌落
        run(0.2) {
            it.physicallyGrounded = false
            it.y += 0.5
        }
        expect("起跳", "body", 30f)
        run(1.2) { it.y -= 0.3 }
        expect("跌落", "body", 35f)

        run(0.6) { it.physicallyGrounded = true }
        expect("落地", "body", 10f)

        // 原地出招：上身层满权重，body 也跟着动作
        run(0.05) {
            it.swinging = true
            it.attackAnim = 0.1f
        }
        run(0.2) { it.attackAnim += 0.05f }
        expect("出招", "rightarm", 40f)
        expect("出招", "body", 90f)
        run(0.6) { it.swinging = false }
        run(0.05) {
            it.swinging = true
            it.attackAnim = 0.1f
        }
        run(0.2) { it.attackAnim += 0.05f }
        expect("第二刀", "rightarm", 50f)
    }
}
