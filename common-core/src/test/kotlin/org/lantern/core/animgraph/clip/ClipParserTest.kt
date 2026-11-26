package org.lantern.core.animgraph.clip

import com.google.gson.JsonParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.lantern.core.animgraph.molang.MolangEnv
import org.lantern.core.animgraph.pose.Pose
import org.lantern.core.animgraph.pose.PoseOps

class ClipParserTest {

    private fun parse(json: String, warnings: MutableList<String> = ArrayList()) =
        ClipParser.parse(JsonParser.parseString(json).asJsonObject, warnings)

    private fun sample(clip: Clip, time: Float, loops: Boolean = false): Map<String, FloatArray> {
        val pose = Pose()
        PoseOps.sample(clip, time, loops, MolangEnv(), pose)
        return PoseOps.finish(pose)
    }

    private fun deg(rad: Float) = Math.toDegrees(rad.toDouble()).toFloat()

    @Test
    fun keyframeFormsAndInterpolation() {
        val clips = parse(
            """
            {"animations": {"a": {
              "loop": true,
              "animation_length": 1.0,
              "bones": {
                "Body": {
                  "rotation": {"0.0": [0, 0, 0], "1.0": [-90, 0, 0]},
                  "position": [1, 2, 3]
                },
                "head": {"rotation": {"0.0": {"post": [0, 0, 10], "lerp_mode": "step"}, "0.5": [0, 0, 20]}}
              }
            }}}
            """
        )
        val a = assertNotNull(clips["a"])
        assertEquals(LoopMode.LOOP, a.loop)
        // 骨骼名统一小写
        assertTrue("body" in a.bones)
        val half = sample(a, 0.5f)
        // 旋转 x 取反并转弧度：-90 * 0.5 = -45 -> +45°
        assertEquals(45f, deg(half.getValue("body")[0]), 0.01f)
        assertEquals(2f, half.getValue("body")[4], 1e-6f)
        // 缩放没有轨道：NaN 回落初始值
        assertTrue(half.getValue("body")[6].isNaN())
        // step 插值：0.25 秒时仍是第一帧的值
        assertEquals(10f, deg(sample(a, 0.25f).getValue("head")[2]), 0.01f)
    }

    @Test
    fun lengthFallsBackToLastKeyframe() {
        val clips = parse("""{"animations": {"a": {"bones": {"b": {"rotation": {"0": [0,0,0], "2.5": [0,0,0]}}}}}}""")
        assertEquals(2.5f, clips.getValue("a").length)
        assertEquals(null, clips.getValue("a").loop)
    }

    @Test
    fun effectsAndTimeline() {
        val clips = parse(
            """
            {"animations": {"a": {
              "animation_length": 1,
              "sound_effects": {"0.5": {"effect": "lantern:swing"}},
              "particle_effects": {"0.2": [{"effect": "minecraft:cloud", "locator": "Hand"}]},
              "timeline": {"0.8": "v.hit = 1;"}
            }}}
            """
        )
        val events = clips.getValue("a").events
        assertEquals(listOf(ClipEvent.Kind.PARTICLE, ClipEvent.Kind.SOUND, ClipEvent.Kind.SCRIPT), events.map { it.kind })
        assertEquals("hand", events[0].locator)
    }

    @Test
    fun unknownQueriesWarnInsteadOfFailing() {
        val warnings = ArrayList<String>()
        val clips = parse(
            """{"animations": {"a": {"animation_length": 1, "bones": {"b": {"rotation": ["q.modified_swing * 10", 0, 0]}}}}}""",
            warnings
        )
        assertTrue("a" in clips)
        assertTrue(warnings.any { it.contains("q.modified_swing") })
    }

    @Test
    fun catmullromMatchesSpline() {
        val clips = parse(
            """
            {"animations": {"a": {"animation_length": 3, "bones": {"b": {"rotation": {
              "0": {"post": [0,0,0], "lerp_mode": "catmullrom"},
              "1": {"post": [0,0,10], "lerp_mode": "catmullrom"},
              "2": {"post": [0,0,30], "lerp_mode": "catmullrom"},
              "3": {"post": [0,0,30], "lerp_mode": "catmullrom"}
            }}}}}}
            """
        )
        // p0=0 p1=10 p2=30 p3=30，t=0.5：0.5*(20 + 30*0.5 + 40*0.25 + (-30)*0.125) = 20.625
        assertEquals(20.625f, deg(sample(clips.getValue("a"), 1.5f).getValue("b")[2]), 0.01f)
    }
}
