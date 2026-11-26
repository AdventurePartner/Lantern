package org.lantern.core.animgraph.pose

import kotlin.math.max
import kotlin.math.min
import org.lantern.core.animgraph.clip.Clip
import org.lantern.core.animgraph.clip.Interp
import org.lantern.core.animgraph.clip.Keyframe
import org.lantern.core.animgraph.molang.MolangEnv
import org.lantern.core.animgraph.molang.MolangQueries

/**
 * 姿态运算：采样、层内交叉淡化、层间覆盖、叠加、最终还原。
 * 语义与旧 AnimationPlayer 对齐（轴变换、最短弧插值、catmullrom），
 * 差别只在淡入淡出改用覆盖度，见 [Pose]
 */
object PoseOps {

    private const val TWO_PI = (Math.PI * 2.0).toFloat()
    private const val DEG_TO_RAD = (Math.PI / 180.0).toFloat()

    private val scratch = ThreadLocal.withInitial { FloatArray(12) }

    /**
     * 采样剪辑到 [out]（覆盖写入）。时间按 [loops] 回绕或钳制；
     * 轴变换（反编译 GeckoLib 解析器实证）：旋转 (x,y,z) -> (-x,-y,+z) 并转弧度，位移、缩放原值。
     * 剪辑里出现的骨骼旋转通道总是被控制（没有旋转轨道按 0），位移/缩放没有轨道就不控制——与旧实现一致
     */
    fun sample(clip: Clip, rawTime: Float, loops: Boolean, env: MolangEnv, out: Pose, weight: Float = 1f) {
        val time = if (loops && clip.length > 0f) {
            ((rawTime % clip.length) + clip.length) % clip.length
        } else {
            min(max(rawTime, 0f), clip.length)
        }
        env.setQuery(MolangQueries.ANIM_TIME, time.toDouble())
        val w = if (clip.blendWeight != null) {
            weight * clip.blendWeight.eval(env).toFloat().coerceIn(0f, 1f)
        } else weight
        if (w <= 0f) return
        val tmp = scratch.get()
        for ((bone, tracks) in clip.bones) {
            val e = out.entry(bone)
            if (sampleTrack(tracks.rotation, time, env, tmp)) {
                e[0] = -tmp[0] * DEG_TO_RAD * w
                e[1] = -tmp[1] * DEG_TO_RAD * w
                e[2] = tmp[2] * DEG_TO_RAD * w
            } else {
                e[0] = 0f; e[1] = 0f; e[2] = 0f
            }
            e[Pose.COVERAGE] = w
            var touched = 1
            if (sampleTrack(tracks.position, time, env, tmp)) {
                e[3] = tmp[0] * w; e[4] = tmp[1] * w; e[5] = tmp[2] * w
                e[Pose.COVERAGE + 1] = w
                touched = touched or 2
            } else {
                e[3] = 0f; e[4] = 0f; e[5] = 0f
                e[Pose.COVERAGE + 1] = 0f
            }
            if (sampleTrack(tracks.scale, time, env, tmp)) {
                e[6] = tmp[0] * w; e[7] = tmp[1] * w; e[8] = tmp[2] * w
                e[Pose.COVERAGE + 2] = w
                touched = touched or 4
            } else {
                e[6] = 0f; e[7] = 0f; e[8] = 0f
                e[Pose.COVERAGE + 2] = 0f
            }
            e[Pose.TOUCHED] = touched.toFloat()
        }
    }

    /** 采样一条轨道到 out[0..2]；没有关键帧返回 false */
    private fun sampleTrack(frames: Array<Keyframe>, time: Float, env: MolangEnv, out: FloatArray): Boolean {
        if (frames.isEmpty()) return false
        if (frames.size == 1 || time <= frames[0].time) {
            frames[0].post.evalInto(env, out, 0)
            return true
        }
        val last = frames[frames.size - 1]
        if (time >= last.time) {
            last.post.evalInto(env, out, 0)
            return true
        }
        var i = 0
        while (i < frames.size - 1 && frames[i + 1].time <= time) i++
        val a = frames[i]
        val b = frames[i + 1]
        val span = b.time - a.time
        if (span <= 0f) {
            b.post.evalInto(env, out, 0)
            return true
        }
        if (a.interp == Interp.STEP) {
            a.post.evalInto(env, out, 0)
            return true
        }
        val t = (time - a.time) / span
        a.post.evalInto(env, out, 3)
        b.pre.evalInto(env, out, 6)
        if (a.interp == Interp.CATMULLROM || b.interp == Interp.CATMULLROM) {
            frames[max(i - 1, 0)].pre.evalInto(env, out, 0)
            val p0x = out[0]; val p0y = out[1]; val p0z = out[2]
            frames[min(i + 2, frames.size - 1)].pre.evalInto(env, out, 9)
            out[0] = spline(t, p0x, out[3], out[6], out[9])
            out[1] = spline(t, p0y, out[4], out[7], out[10])
            out[2] = spline(t, p0z, out[5], out[8], out[11])
        } else {
            out[0] = out[3] + (out[6] - out[3]) * t
            out[1] = out[4] + (out[7] - out[4]) * t
            out[2] = out[5] + (out[8] - out[5]) * t
        }
        return true
    }

    /** Catmull-Rom 样条（与 GeckoLib getPointOnSpline 同式） */
    private fun spline(t: Float, p0: Float, p1: Float, p2: Float, p3: Float): Float {
        val t2 = t * t
        val t3 = t2 * t
        return 0.5f * (
            2f * p1 +
                (p2 - p0) * t +
                (2f * p0 - 5f * p1 + 4f * p2 - p3) * t2 +
                (-p0 + 3f * p1 - 3f * p2 + p3) * t3
            )
    }

    /** 把姿态整体乘一个权重（覆盖度与预乘值同比缩放） */
    fun scale(pose: Pose, k: Float) {
        if (k >= 1f) return
        for (e in pose.bones.values) {
            for (i in 0 until 12) e[i] *= k
        }
    }

    /**
     * 层内交叉淡化：from × (1-t) + to × t（预乘空间，对称）。
     * 两边都控制的旋转先把 to 展开到 from 的最短弧附近再混合——姿态里的角度是连续累积的
     * （翻滚资产 body 从 22° 转到 382°），直接线性混合会倒转一整圈
     */
    fun crossfade(from: Pose, to: Pose, t: Float, out: Pose) {
        val s = 1f - t
        for ((bone, a) in from.bones) {
            val b = to.bones[bone]
            val e = out.entry(bone)
            if (b == null) {
                for (i in 0 until 12) e[i] = a[i] * s
                e[Pose.TOUCHED] = a[Pose.TOUCHED]
                continue
            }
            val ca = a[Pose.COVERAGE]
            val cb = b[Pose.COVERAGE]
            for (i in 0 until 3) {
                var pb = b[i]
                if (ca > 0f && cb > 0f) {
                    val va = a[i] / ca
                    pb = unwrap(va, b[i] / cb) * cb
                }
                e[i] = a[i] * s + pb * t
            }
            for (i in 3 until 12) e[i] = a[i] * s + b[i] * t
            e[Pose.TOUCHED] = (a[Pose.TOUCHED].toInt() or b[Pose.TOUCHED].toInt()).toFloat()
        }
        for ((bone, b) in to.bones) {
            if (from.bones.containsKey(bone)) continue
            val e = out.entry(bone)
            for (i in 0 until 12) e[i] = b[i] * t
            e[Pose.TOUCHED] = b[Pose.TOUCHED]
        }
    }

    /**
     * 层间覆盖（就地写进 [base]）：每骨每通道的有效权重 = [weight] × 遮罩 × 上层覆盖度。
     * 上层没控制的骨骼/通道原样穿透；上层淡入时下层没控制的骨骼按权重渐现
     */
    fun overlay(base: Pose, layer: Pose, weight: Float, mask: BoneWeights?) {
        if (weight <= 0f) return
        for ((bone, u) in layer.bones) {
            var e: FloatArray? = base.bones[bone]
            for (ch in 0 until Pose.CHANNELS) {
                val cu = u[Pose.COVERAGE + ch]
                if (cu <= 0f) continue
                val m = weight * (mask?.weight(bone, ch) ?: 1f)
                if (m <= 0f) continue
                val k = (m * cu).coerceAtMost(1f)
                val target = e ?: base.entry(bone).also { e = it }
                val cl = target[Pose.COVERAGE + ch]
                val off = ch * 3
                for (i in off until off + 3) {
                    var pu = u[i]
                    if (ch == 0 && cl > 0f) {
                        pu = unwrap(target[i] / cl, u[i] / cu) * cu
                    }
                    target[i] = target[i] * (1f - k) + pu * m
                }
                target[Pose.COVERAGE + ch] = cl * (1f - k) + k
                target[Pose.TOUCHED] = (target[Pose.TOUCHED].toInt() or (1 shl ch)).toFloat()
            }
        }
    }

    /**
     * 叠加（就地写进 [base]）：上层相对静止值的偏移按权重加到下层上。
     * 旋转/位移加偏移，缩放加 (s - 1)。下层覆盖度不变——叠加不改变「谁在控制」
     */
    fun additive(base: Pose, layer: Pose, weight: Float, mask: BoneWeights?) {
        if (weight <= 0f) return
        for ((bone, u) in layer.bones) {
            var e: FloatArray? = base.bones[bone]
            val touchedU = u[Pose.TOUCHED].toInt()
            for (ch in 0 until Pose.CHANNELS) {
                if (touchedU and (1 shl ch) == 0) continue
                val m = weight * (mask?.weight(bone, ch) ?: 1f)
                if (m <= 0f) continue
                val target = e ?: base.entry(bone).also { e = it }
                val rest = Pose.restOf(ch)
                val cu = u[Pose.COVERAGE + ch]
                val off = ch * 3
                for (i in off until off + 3) {
                    target[i] += (u[i] - rest * cu) * m
                }
                target[Pose.TOUCHED] = (target[Pose.TOUCHED].toInt() or (1 shl ch)).toFloat()
            }
        }
    }

    /** 拷贝 */
    fun copy(src: Pose, out: Pose) {
        for ((bone, a) in src.bones) {
            System.arraycopy(a, 0, out.entry(bone), 0, Pose.SIZE)
        }
    }

    /**
     * 还原成写骨骼用的绝对值：每骨 9 个浮点，NaN = 该轴回落模型初始值（平台 PoseToBones 的约定）。
     * 有效值 = 预乘值 + 静止值 × (1 - 覆盖度)
     */
    fun finish(pose: Pose): Map<String, FloatArray> {
        val out = HashMap<String, FloatArray>(pose.bones.size)
        for ((bone, e) in pose.bones) {
            val touched = e[Pose.TOUCHED].toInt()
            val v = FloatArray(9)
            for (ch in 0 until Pose.CHANNELS) {
                val c = e[Pose.COVERAGE + ch]
                val off = ch * 3
                if (c <= 0f && touched and (1 shl ch) == 0) {
                    v[off] = Float.NaN; v[off + 1] = Float.NaN; v[off + 2] = Float.NaN
                    continue
                }
                val rest = Pose.restOf(ch) * (1f - c.coerceIn(0f, 1f))
                v[off] = e[off] + rest
                v[off + 1] = e[off + 1] + rest
                v[off + 2] = e[off + 2] + rest
            }
            out[bone] = v
        }
        return out
    }

    /** 把 [to] 展开到离 [from] 最近的等价角度（弧度） */
    fun unwrap(from: Float, to: Float): Float {
        var delta = to - from
        if (delta > Math.PI || delta < -Math.PI) {
            delta -= Math.floor((delta + Math.PI) / TWO_PI.toDouble()).toFloat() * TWO_PI
        }
        return from + delta
    }
}
