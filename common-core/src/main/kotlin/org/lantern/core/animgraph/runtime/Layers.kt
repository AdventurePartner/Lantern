package org.lantern.core.animgraph.runtime

import org.lantern.core.animgraph.def.ChannelWeights
import org.lantern.core.animgraph.def.LayerDef
import org.lantern.core.animgraph.def.MaskDef
import org.lantern.core.animgraph.def.RigDef
import org.lantern.core.animgraph.molang.MolangEnv
import org.lantern.core.animgraph.pose.BoneWeights

/**
 * 层遮罩：骨架里的区域（遮罩）× 本层给每个区域的三通道权重。
 * 区域权重每帧求一次值；骨骼属于哪些区域按骨骼名缓存
 */
internal class MaskRt(
    private val rig: RigDef,
    regions: Map<String, ChannelWeights>
) : BoneWeights {

    private val names = regions.keys.toList()
    private val weights = regions.values.toList()
    private val values = FloatArray(names.size * 3)
    private val membership = HashMap<String, FloatArray>()

    /** 实际骨骼名 -> 逻辑名（遮罩可以按逻辑名写） */
    private val logical: Map<String, String> = rig.aliases.entries.associate { (k, v) -> v to k }

    fun prepare(env: MolangEnv) {
        for (i in names.indices) {
            val w = weights[i]
            values[i * 3] = w.rot.eval(env).toFloat().coerceIn(0f, 1f)
            values[i * 3 + 1] = w.pos.eval(env).toFloat().coerceIn(0f, 1f)
            values[i * 3 + 2] = w.scale.eval(env).toFloat().coerceIn(0f, 1f)
        }
    }

    override fun weight(bone: String, channel: Int): Float {
        val m = membership.getOrPut(bone) { FloatArray(names.size) { regionWeight(names[it], bone, 0) } }
        var sum = 0f
        for (i in m.indices) {
            if (m[i] > 0f) sum += m[i] * values[i * 3 + channel]
        }
        return sum.coerceIn(0f, 1f)
    }

    private fun regionWeight(region: String, bone: String, depth: Int): Float {
        if (depth > 8) return 0f
        return when (val mask = rig.masks[region]) {
            is MaskDef.Bones -> mask.weights[bone] ?: logical[bone]?.let { mask.weights[it] } ?: 0f
            is MaskDef.RestOf -> 1f - regionWeight(mask.of, bone, depth + 1)
            null -> 0f
        }
    }
}

internal class LayerRt(val def: LayerDef, val root: NodeRt, val mask: MaskRt?) {
    /** 上一帧合成时的层权重（q.layer_weight 用） */
    var weight = 0f
}
