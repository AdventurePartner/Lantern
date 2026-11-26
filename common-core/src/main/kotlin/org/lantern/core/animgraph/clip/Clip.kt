package org.lantern.core.animgraph.clip

import org.lantern.core.animgraph.molang.MolangEnv
import org.lantern.core.animgraph.molang.MolangExpr

/** 关键帧插值方式；基岩版的 bezier 按线性处理 */
enum class Interp { LINEAR, CATMULLROM, STEP }

/** 剪辑自带的播放方式（json 的 loop 字段）：true / false / "hold_on_last_frame" */
enum class LoopMode {
    LOOP, ONCE, HOLD;

    companion object {
        fun parse(name: String?): LoopMode? = when (name?.lowercase()) {
            "loop", "true" -> LOOP
            "once", "false" -> ONCE
            "hold", "hold_on_last_frame" -> HOLD
            else -> null
        }
    }
}

/** 三轴关键帧值；三轴都是常量时预先取好浮点，采样不走表达式 */
class Vec3Expr(val x: MolangExpr, val y: MolangExpr, val z: MolangExpr) {
    private val constant = x.isConstant && y.isConstant && z.isConstant
    private val cx = if (constant) x.eval(CONST_ENV).toFloat() else 0f
    private val cy = if (constant) y.eval(CONST_ENV).toFloat() else 0f
    private val cz = if (constant) z.eval(CONST_ENV).toFloat() else 0f

    fun evalInto(env: MolangEnv, out: FloatArray, offset: Int) {
        if (constant) {
            out[offset] = cx
            out[offset + 1] = cy
            out[offset + 2] = cz
        } else {
            out[offset] = x.eval(env).toFloat()
            out[offset + 1] = y.eval(env).toFloat()
            out[offset + 2] = z.eval(env).toFloat()
        }
    }

    private companion object {
        val CONST_ENV = MolangEnv()
    }
}

/**
 * 关键帧。区间端点语义沿用旧解析器的实证：前一帧的 post 到后一帧的 pre；
 * catmullrom 的控制点取各帧的 pre
 */
class Keyframe(val time: Float, val post: Vec3Expr, val pre: Vec3Expr, val interp: Interp)

class BoneTracks(
    val rotation: Array<Keyframe>,
    val position: Array<Keyframe>,
    val scale: Array<Keyframe>
)

/** 剪辑里的打点：音效、粒子、脚本（基岩版 sound_effects / particle_effects / timeline） */
class ClipEvent(
    val time: Float,
    val kind: Kind,
    /** 音效 id / 粒子 id；脚本事件为空串 */
    val effect: String,
    /** 粒子挂点骨骼（小写），没写为 null */
    val locator: String?,
    val script: MolangExpr?
) {
    enum class Kind { SOUND, PARTICLE, SCRIPT }
}

class Clip(
    val name: String,
    val length: Float,
    /** 剪辑自带的播放方式；节点或动作没指定时用它，json 没写为 null */
    val loop: LoopMode?,
    /** 骨骼名统一小写作键（资产作者大小写风格不一） */
    val bones: Map<String, BoneTracks>,
    val events: List<ClipEvent>,
    /** 基岩版 anim_time_update：写了就由表达式决定时间推进 */
    val animTimeUpdate: MolangExpr?,
    /** 基岩版 blend_weight：整段剪辑的权重 */
    val blendWeight: MolangExpr?
)
