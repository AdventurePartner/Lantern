package org.lantern.core.animgraph.pose

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PoseOpsTest {

    /** 一根骨骼：旋转 x、位移 y（可选）、缩放 x（可选），覆盖度 1 */
    private fun pose(bone: String, rotX: Float, posY: Float? = null, scaleX: Float? = null): Pose {
        val p = Pose()
        val e = p.entry(bone)
        e[0] = rotX
        e[Pose.COVERAGE] = 1f
        var touched = 1
        if (posY != null) {
            e[4] = posY
            e[Pose.COVERAGE + 1] = 1f
            touched = touched or 2
        }
        if (scaleX != null) {
            e[6] = scaleX; e[7] = 1f; e[8] = 1f
            e[Pose.COVERAGE + 2] = 1f
            touched = touched or 4
        }
        e[Pose.TOUCHED] = touched.toFloat()
        return p
    }

    @Test
    fun crossfadeLerpsSharedBonesAndFadesUniqueOnes() {
        val a = pose("arm", 1f)
        a.entry("leg").also { it[0] = 2f; it[Pose.COVERAGE] = 1f; it[Pose.TOUCHED] = 1f }
        val b = pose("arm", 3f)
        val out = Pose()
        PoseOps.crossfade(a, b, 0.25f, out)
        val r = PoseOps.finish(out)
        assertEquals(1.5f, r.getValue("arm")[0], 1e-5f)
        // 只在旧片里的骨骼按 0.75 留存，旋转静止值 0 -> 2 * 0.75
        assertEquals(1.5f, r.getValue("leg")[0], 1e-5f)
    }

    @Test
    fun crossfadeTakesShortestArc() {
        val a = pose("body", (Math.PI * 2 + 0.1).toFloat())
        val b = pose("body", 0.3f)
        val out = Pose()
        PoseOps.crossfade(a, b, 0.5f, out)
        // 0.3 展开到 2π+0.3 附近，中点 2π+0.2，而不是倒转一整圈
        assertEquals((Math.PI * 2 + 0.2).toFloat(), PoseOps.finish(out).getValue("body")[0], 1e-4f)
    }

    @Test
    fun overlayFadesInWithoutDraggingLowerBones() {
        val base = pose("leg", 1f)
        val upper = pose("arm", 2f)
        PoseOps.overlay(base, upper, 0.5f, null)
        val r = PoseOps.finish(base)
        assertEquals(1f, r.getValue("leg")[0], 1e-6f)
        // 下层没有的骨骼按权重渐现
        assertEquals(1f, r.getValue("arm")[0], 1e-6f)
        // 位移从未被控制：NaN
        assertTrue(r.getValue("arm")[3].isNaN())
    }

    @Test
    fun overlayRespectsMaskPerChannel() {
        val base = pose("body", 0f, posY = 0f)
        val upper = pose("body", 1f, posY = 4f)
        val mask = BoneWeights { _, ch -> if (ch == 0) 1f else 0.5f }
        PoseOps.overlay(base, upper, 1f, mask)
        val r = PoseOps.finish(base)
        assertEquals(1f, r.getValue("body")[0], 1e-6f)
        assertEquals(2f, r.getValue("body")[4], 1e-6f)
    }

    @Test
    fun scaleRestsAtOne() {
        val upper = pose("arm", 0f, scaleX = 3f)
        val base = Pose()
        PoseOps.overlay(base, upper, 0.5f, null)
        // 缩放静止值是 1：半权重得 2，不是旧实现的 1.5（往 0 拉）
        assertEquals(2f, PoseOps.finish(base).getValue("arm")[6], 1e-6f)
    }

    @Test
    fun additiveAddsOffsets() {
        val base = pose("head", 0.5f)
        val add = pose("head", 0.2f, scaleX = 2f)
        PoseOps.additive(base, add, 1f, null)
        val r = PoseOps.finish(base)
        assertEquals(0.7f, r.getValue("head")[0], 1e-6f)
        // 下层没控制缩放：1 + (2 - 1)
        assertEquals(2f, r.getValue("head")[6], 1e-6f)
    }
}
