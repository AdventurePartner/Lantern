package org.lantern.core.animgraph.runtime

import com.google.gson.JsonParser
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.lantern.core.animgraph.clip.Clip
import org.lantern.core.animgraph.clip.ClipParser
import org.lantern.core.animgraph.def.ActionDef
import org.lantern.core.animgraph.def.AnimDefs
import org.lantern.core.animgraph.def.DefIssues
import org.lantern.core.animgraph.def.DefParser
import org.lantern.core.animgraph.def.EventDef
import org.lantern.core.animgraph.def.MotionDef
import org.lantern.core.animgraph.molang.MolangSymbolTable

class GraphRuntimeTest {

    private fun clip(name: String, length: Float, loop: Boolean, vararg bones: Pair<String, Float>): String =
        "\"$name\": {\"animation_length\": $length, \"loop\": $loop, \"bones\": {" +
            bones.joinToString(",") { (b, deg) -> "\"$b\": {\"rotation\": [$deg, 0, 0]}" } + "}}"

    private val library: Map<String, Clip> = ClipParser.parse(
        JsonParser.parseString(
            "{\"animations\": {" + listOf(
                clip("idle", 1f, true, "body" to 10f),
                clip("walk", 1f, true, "body" to 20f),
                clip("jump", 0.5f, false, "body" to 30f),
                clip("attack1", 0.5f, false, "arm" to 40f, "body" to 90f),
                clip("attack2", 0.5f, false, "arm" to 50f, "body" to 90f),
                clip("heavy_idle", 1f, true, "body" to 60f),
                clip("roll", 0.6f, false, "body" to 70f, "arm" to 70f)
            ).joinToString(",") + "}}"
        ).asJsonObject
    )

    private val defs: AnimDefs = run {
        val issues = DefIssues()
        val d = DefParser.parse(
            JsonParser.parseString(
                """
                {
                 "rigs": {"r": {"masks": {"upper": ["arm"], "lower": {"rest-of": "upper"}}}},
                 "graphs": {"g": {
                   "rig": "r",
                   "clipsets": {
                     "default": {"library": "lib", "clips": {"idle": "idle", "walk": "walk", "jump": "jump", "swim": "missing_swim"}},
                     "heavy": {"extends": "default", "clips": {"idle": "heavy_idle"}}
                   },
                   "clipset": [{"when": "q.item_lore_has('重型')", "use": "heavy"}, {"use": "default"}],
                   "params": {"sprinting": {"expr": "q.is_sprinting", "delay": {"rise": 0.15, "fall": 0}}},
                   "nodes": {
                     "ground": {"select": [
                       {"when": "q.is_in_water", "clip": "@swim"},
                       {"when": "q.is_moving", "clip": "@walk", "sync": "gait"},
                       {"clip": "@idle", "sync": "gait"}
                     ], "transition": 0.2},
                     "loco": {"states": {"ground": "ground", "jump": {"clip": "@jump", "loop": "hold"}},
                       "transitions": [
                         {"from": "ground", "to": "jump", "trigger": "jump", "duration": 0.1},
                         {"from": "jump", "to": "ground", "trigger": "land", "duration": 0.05}
                       ]}
                   },
                   "layers": [
                     {"name": "base", "node": "loco"},
                     {"name": "full", "slot": "full"},
                     {"name": "upper", "slot": "upper", "mask": {"upper": 1}}
                   ],
                   "actions": ["combo", "roll"]
                 }},
                 "actions": {
                   "combo": {"trigger": "attack", "slot": "upper", "window": 1.0,
                     "steps": [{"clip": "attack1"}, {"clip": "attack2"}]},
                   "roll": {"key": "left_alt", "slot": "full", "priority": 50, "exclusive": true, "cooldown": 1,
                     "clip": {"by-direction": {"forward": "roll"}}, "motion": {"distance": 4},
                     "events": [{"at": 0.1, "sound": "lantern:roll"}]}
                 }
                }
                """
            ).asJsonObject,
            issues
        )
        check(!issues.hasErrors) { issues.list.joinToString("\n") }
        d
    }

    private class Host(private val libs: Map<String, Map<String, Clip>>) : AnimHost {
        val log = ArrayList<String>()
        override fun clips(library: String) = libs[library]
        override fun cosmeticEvent(entity: UUID, event: EventDef, locatorPose: Map<String, FloatArray>?) {
            log += "event:${event.kind}"
        }
        override fun startMotion(entity: UUID, motion: MotionDef, direction: String, clipLength: Float) {
            log += "motion:$direction"
        }
        override fun reportStart(entity: UUID, action: ActionDef, step: Int, variant: String, instance: Long, clipLength: Float) {
            log += "start:${action.id}#$step"
        }
        override fun missingClip(entity: UUID, library: String?, clip: String) {
            log += "missing:$clip"
        }
    }

    private class Rig(defs: AnimDefs, library: Map<String, Clip>, role: GraphInstance.Role) {
        val host = Host(mapOf("lib" to library))
        val actor = Actor()
        val graph = GraphInstance(UUID.randomUUID(), defs.graphs.getValue("g"), defs, defs.rigs["r"], host, role)
        var ms = 1000L

        fun step(frames: Int = 1, before: (Actor) -> Unit = {}) {
            repeat(frames) {
                before(actor)
                graph.update(actor, ms)
                ms += 50
            }
        }

        fun deg(bone: String): Float = -Math.toDegrees(graph.pose.getValue(bone)[0].toDouble()).toFloat()
    }

    @Test
    fun idleThenWalk() {
        val r = Rig(defs, library, GraphInstance.Role.ENTITY)
        r.step(4)
        assertEquals(10f, r.deg("body"), 0.01f)
        r.step(8) { it.x += 0.2 }
        assertEquals(20f, r.deg("body"), 0.01f)
        r.step(10)
        assertEquals(10f, r.deg("body"), 0.01f)
    }

    @Test
    fun jumpStateMachineHoldsUntilLanding() {
        val r = Rig(defs, library, GraphInstance.Role.ENTITY)
        r.step(4)
        r.step(4) {
            it.physicallyGrounded = false
            it.y += 0.5
        }
        assertEquals("jump", r.graph.stateOf("base"))
        assertEquals(30f, r.deg("body"), 0.01f)
        // 下落很久也一直停在跳跃末帧
        r.step(10) { it.y -= 0.5 }
        assertEquals("jump", r.graph.stateOf("base"))
        r.step(4) { it.physicallyGrounded = true }
        assertEquals("ground", r.graph.stateOf("base"))
        assertEquals(10f, r.deg("body"), 0.01f)
    }

    @Test
    fun comboQueuesUntilCancelPointAndMaskKeepsBody() {
        val r = Rig(defs, library, GraphInstance.Role.OWNER)
        r.step(3)
        r.step { it.swinging = true; it.attackAnim = 0.1f }
        r.step(2) { it.attackAnim += 0.02f }
        assertEquals(40f, r.deg("arm"), 0.01f)
        // 上身层遮罩只放行 arm：攻击剪辑里的 body 不影响下层
        assertEquals(10f, r.deg("body"), 0.01f)
        // 第二次挥手来得太早（未到 70%）：排队
        r.step { it.attackAnim = 0f }
        assertEquals(listOf("start:combo#0"), r.host.log.filter { it.startsWith("start") })
        r.step(8) { it.attackAnim += 0.01f }
        assertEquals(listOf("start:combo#0", "start:combo#1"), r.host.log.filter { it.startsWith("start") })
        // 第二刀已完全淡入，第一刀淡出完毕
        assertEquals(50f, r.deg("arm"), 0.01f)
        // 第二刀收尾：提前一个淡出时长开始让位
        r.step(3) { it.attackAnim += 0.01f }
        assertTrue(r.deg("arm") < 50f)
    }

    @Test
    fun missingClipFallsThrough() {
        val r = Rig(defs, library, GraphInstance.Role.ENTITY)
        r.step(4) { it.inWater = true }
        assertEquals(10f, r.deg("body"), 0.01f)
        assertTrue("missing:missing_swim" in r.host.log)
    }

    @Test
    fun clipsetFollowsItemLore() {
        val r = Rig(defs, library, GraphInstance.Role.ENTITY)
        r.step(2) { it.mainHandLore = listOf("§7重型武器") }
        assertEquals("heavy", r.graph.clipset)
        assertEquals(60f, r.deg("body"), 0.01f)
        r.step(2) { it.mainHandLore = emptyList() }
        assertEquals(10f, r.deg("body"), 0.01f)
    }

    @Test
    fun inputRollIsExclusiveAndCoolsDown() {
        val r = Rig(defs, library, GraphInstance.Role.OWNER)
        r.step(2)
        assertTrue(r.graph.actions.inputPressed("roll", "forward"))
        r.step(4)
        assertEquals(70f, r.deg("body"), 0.01f)
        assertTrue("motion:forward" in r.host.log)
        assertTrue("event:SOUND" in r.host.log)
        assertTrue("start:roll#0" in r.host.log)
        // 冷却中
        assertFalse(r.graph.actions.inputPressed("roll", "forward"))
        // 独占：翻滚期间不能出招
        r.step { it.swinging = true; it.attackAnim = 0.1f }
        assertFalse(r.host.log.any { it.startsWith("start:combo") })
        // 播完淡出，回到待机
        r.step(20) { it.swinging = false }
        assertEquals(10f, r.deg("body"), 0.01f)
    }

    /** 同一张图，只把连招换成压制原版攻击、带冷却与发起条件的单段普攻 */
    private val meleeDefs: AnimDefs = run {
        val issues = DefIssues()
        val d = DefParser.parse(
            JsonParser.parseString(
                """
                {
                 "rigs": {"r": {"masks": {"upper": ["arm"]}}},
                 "graphs": {"g": {
                   "rig": "r",
                   "clipsets": {"default": {"library": "lib", "clips": {"idle": "idle"}}},
                   "layers": [
                     {"name": "base", "node": {"clip": "@idle"}},
                     {"name": "upper", "slot": "upper", "mask": {"upper": 1}}
                   ],
                   "actions": ["slash"]
                 }},
                 "actions": {
                   "slash": {"trigger": "attack", "slot": "upper", "suppress-vanilla-attack": true, "cooldown": 2,
                     "when": "q.is_on_ground", "clip": "attack1"}
                 }
                }
                """
            ).asJsonObject,
            issues
        )
        check(!issues.hasErrors) { issues.list.joinToString("\n") }
        d
    }

    @Test
    fun meleeClickGoesToSuppressingCombo() {
        val r = Rig(meleeDefs, library, GraphInstance.Role.OWNER)
        r.step(2)
        assertTrue(r.graph.actions.takesMeleeClick())
        // 发起条件不满足：这一下交还原版
        r.step(4) { it.physicallyGrounded = false; it.y += 0.5 }
        assertFalse(r.graph.actions.takesMeleeClick())
        r.step(4) { it.y -= 0.5 }
        r.step(4) { it.physicallyGrounded = true }
        assertTrue(r.graph.actions.takesMeleeClick())
        // 出招中（已进冷却）仍接管
        r.step { it.swinging = true; it.attackAnim = 0.1f }
        assertTrue(r.graph.actions.isActive("slash"))
        assertTrue(r.graph.actions.takesMeleeClick())
        // 播完、冷却未过：交还原版
        r.step(20) { it.swinging = false }
        assertFalse(r.graph.actions.isActive("slash"))
        assertFalse(r.graph.actions.takesMeleeClick())
    }

    @Test
    fun meleeClickStaysVanillaWithoutSuppression() {
        // 普通连招不压制原版攻击；其他玩家的实例不替本地做决定
        val owner = Rig(defs, library, GraphInstance.Role.OWNER)
        owner.step(2)
        assertFalse(owner.graph.actions.takesMeleeClick())
        val remote = Rig(meleeDefs, library, GraphInstance.Role.REMOTE_PLAYER)
        remote.step(2)
        assertFalse(remote.graph.actions.takesMeleeClick())
    }

    @Test
    fun remotePlayersWaitForServer() {
        val r = Rig(defs, library, GraphInstance.Role.REMOTE_PLAYER)
        r.step(2)
        r.step(3) { it.swinging = true; it.attackAnim += 0.1f }
        assertFalse(r.graph.actions.isActive("combo"))
        assertTrue(r.graph.actions.serverPlay(ServerPlay("combo", step = 1, instance = 7)))
        r.step(3)
        assertEquals(50f, r.deg("arm"), 0.01f)
    }

    @Test
    fun serverAdhocPlayAndStop() {
        val r = Rig(defs, library, GraphInstance.Role.ENTITY)
        r.step(2)
        assertTrue(r.graph.actions.serverPlay(ServerPlay(null, instance = 5, clip = "jump", library = "lib", slot = "full", loop = true, blendIn = 0f)))
        r.step(2)
        assertEquals(30f, r.deg("body"), 0.01f)
        r.graph.actions.control(5, "stop")
        r.step(8)
        assertEquals(10f, r.deg("body"), 0.01f)
    }

    @Test
    fun paramDelayDebounces() {
        val r = Rig(defs, library, GraphInstance.Role.ENTITY)
        val id = MolangSymbolTable.VARIABLES.id("sprinting")
        r.step(2)
        r.step(3) { it.sprinting = true }
        assertEquals(0.0, r.graph.env.variables[id])
        r.step(2)
        assertEquals(1.0, r.graph.env.variables[id])
        r.step { it.sprinting = false }
        assertEquals(0.0, r.graph.env.variables[id])
    }
}
