package org.lantern.core.animgraph.runtime

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 运动感知：按实际位移测速度、空中状态与各种边沿，产出内置 query 与触发器。
 *
 * 照搬旧 AnimationPlayer.computeMotion 的判定（阈值与窗口都是真机调出来的），
 * 只是时钟由调用方传入，测试可以逐帧确定地驱动
 */
class Sense {

    private companion object {
        // 垂直速度窗口阈值（格/秒）：真实跳跃初速约 8.9、台阶行走约 1.7——
        // 阈值取 2.0/-2.0：台阶与碰撞微弹不误判（防卡脚），起跳触发延迟也最小
        const val RISE_VY = 2.0
        const val FALL_VY = -2.0
        const val GROUNDED_VY = 0.5

        // 窗口位移超过该值视为传送/闪现：重置基准点不产生边沿（防误触发 jump/land）
        const val TELEPORT_DISTANCE_SQ = 25.0

        // 45ms：窗口越小触发越快，但本地玩家位置预测修正的毛刺会被放大成
        // 垂直速度假边沿（25ms 实测出现落地前二次起跳）；45ms 是延迟与噪声的折中
        const val WINDOW_MS = 45L
    }

    var moving = false
        private set
    var groundSpeed = 0f
        private set
    var verticalSpeed = 0f
        private set
    var forwardSpeed = 0f
        private set
    var strafeSpeed = 0f
        private set
    var airborne = false
        private set
    var distanceMoved = 0.0
        private set

    /** 本帧产生的边沿（由 [update] 写入，调用方读完即可） */
    var jumped = false
        private set
    var landed = false
        private set
    var attacked = false
        private set
    var used = false
        private set
    var hurt = false
        private set
    var healed = false
        private set
    var died = false
        private set

    private var lastPos: DoubleArray? = null
    private var lastPosMs = 0L
    private var wasRising = false
    private var everFell = false
    private var airSinceMs = 0L
    private var pendingJump = false
    private var pendingLand = false

    private var wasSwinging = false
    private var prevAttackAnim = 0f
    private var wasUsing = false
    private var prevHurtTime = 0
    private var prevHealth = -1f
    private var wasDead = false

    /** 离地秒数（地面为 0） */
    fun airTime(nowMs: Long): Float = if (airborne && airSinceMs != 0L) (nowMs - airSinceMs) / 1000f else 0f

    fun update(actor: Actor, nowMs: Long) {
        jumped = false
        landed = false
        attacked = false
        used = false
        hurt = false
        healed = false
        died = false

        computeMotion(actor, nowMs)
        // 攀爬中位移实测的垂直速度（约 2.36 格/秒）会越过起跳/跌落阈值——
        // 梯子/藤蔓上强制清空中状态并拦截边沿，否则爬梯被演成连续跳跃。
        // 创造飞行同理且更甚：按空格上升的垂直速度远超起跳阈值，会被读成连续起跳
        if (actor.climbing || actor.flying) {
            airborne = false
            wasRising = false
            everFell = false
            airSinceMs = 0L
            pendingJump = false
            pendingLand = false
        }
        // jump/land 排除水中与骑乘：游泳上浮、载具颠簸同样产生垂直速度边沿
        val edgeAllowed = actor.living && !actor.inWater && !actor.passenger && !actor.climbing && !actor.flying
        if (pendingJump) {
            pendingJump = false
            jumped = edgeAllowed
        }
        if (pendingLand) {
            pendingLand = false
            landed = edgeAllowed
        }

        if (actor.living) {
            // 攻击边沿：swinging 上升沿（首击）+ attackAnim 锯齿回落（连击重挥——
            // 连点时 swinging 恒 true，只有进度从高位跳回 0）。阈值只需躲开浮点相等：
            // 急迫 II 下挥手只有 3 刻，跳变只有 0.33
            val swingEdge = !wasSwinging && actor.swinging
            val swingRestart = actor.swinging && actor.attackAnim < prevAttackAnim - 0.05f
            attacked = swingEdge || swingRestart
            wasSwinging = actor.swinging
            prevAttackAnim = actor.attackAnim

            used = actor.usingItem && !wasUsing
            wasUsing = actor.usingItem

            hurt = actor.hurtTime > prevHurtTime
            prevHurtTime = actor.hurtTime

            healed = prevHealth >= 0f && actor.health > prevHealth + 0.01f && !actor.dead
            prevHealth = actor.health

            died = actor.dead && !wasDead
            wasDead = actor.dead
        }
    }

    private fun computeMotion(actor: Actor, now: Long) {
        // 物理落地信号先于采样窗口处理：连跳（按住空格）的触地窗口短于采样间隔，
        // 纯位移判定会整个错过，airborne 一直挂着 -> 第二跳的起跳边沿永不触发
        if (actor.physicallyGrounded && airborne && everFell) {
            pendingLand = true
            airborne = false
            everFell = false
            airSinceMs = 0L
            wasRising = false
        }
        val last = lastPos
        if (last == null) {
            lastPos = doubleArrayOf(actor.x, actor.y, actor.z)
            lastPosMs = now
            return
        }
        val elapsed = now - lastPosMs
        if (elapsed < WINDOW_MS) return

        val dx = actor.x - last[0]
        val dy = actor.y - last[1]
        val dz = actor.z - last[2]
        if (dx * dx + dy * dy + dz * dz > TELEPORT_DISTANCE_SQ) {
            lastPos = doubleArrayOf(actor.x, actor.y, actor.z)
            lastPosMs = now
            airborne = false
            wasRising = false
            return
        }
        val secs = elapsed / 1000.0
        val speedSq = (dx * dx + dz * dz) / (secs * secs)
        // 双阈值滞回，避免边界闪烁
        moving = if (moving) speedSq > 0.04 else speedSq > 0.09
        groundSpeed = sqrt(speedSq).toFloat()
        verticalSpeed = (dy / secs).toFloat()
        distanceMoved += sqrt(dx * dx + dz * dz)

        val yawRad = Math.toRadians(actor.bodyYaw.toDouble())
        val vx = dx / secs
        val vz = dz / secs
        forwardSpeed = (vx * -sin(yawRad) + vz * cos(yawRad)).toFloat()
        strafeSpeed = (vx * -cos(yawRad) + vz * -sin(yawRad)).toFloat()

        val vy = verticalSpeed.toDouble()
        val rising = vy > RISE_VY
        val fallingNow = vy < FALL_VY
        val grounded = abs(vy) < GROUNDED_VY
        // 落地边沿必须「下落过」才成立：跳跃顶点垂直速度短暂归零会被误读为落地
        if (airborne && grounded && !rising && !fallingNow && everFell) pendingLand = true
        // 起跳边沿只在地面成立：空中的位置修正毛刺不再二次触发
        if (rising && !wasRising && !airborne) pendingJump = true
        if (fallingNow) everFell = true
        // 空中滞回：起跳/下落进入，真落地（接地且已下落过）退出——顶点失速不退出
        val wasAirborne = airborne
        airborne = rising || fallingNow || (airborne && !(grounded && everFell))
        if (!airborne) {
            everFell = false
            airSinceMs = 0L
        } else if (!wasAirborne) {
            airSinceMs = now
        }
        wasRising = rising
        lastPos = doubleArrayOf(actor.x, actor.y, actor.z)
        lastPosMs = now
    }
}
