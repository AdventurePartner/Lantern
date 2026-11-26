package org.lantern.action

import net.minecraft.client.Minecraft
import org.lantern.animation.AnimationHost
import org.lantern.core.animgraph.def.MotionDef

/**
 * 本地玩家动作的平台半边：按键发起（读移动键算方向）与位移施加。
 * 动作的调度、冷却、权威分流都在 common-core 的动画图里（ActionRunner）
 */
object PlayerActionStore {

    /**
     * 进行中的位移。翻滚的位移由客户端本地施加——移动在 Minecraft 里是客户端权威的
     * （客户端算完位置再上报），所以本地驱动既与动画严格同步，又能走原版的碰撞处理，
     * 撞墙自然停下。服务端往返施加速度会让位移慢半拍，动作类手感立刻就废了。
     */
    private class ActiveDash(
        val dirX: Double,
        val dirZ: Double,
        val distance: Double,
        val durationMs: Long,
        val startMs: Long,
        val curve: String
    )

    @Volatile
    private var activeDash: ActiveDash? = null

    /**
     * 动作键按下。死亡、旁观、骑乘状态下没有「出招」这回事；输入锁压住移动时也不接
     * （锁是「这段时间不许动」，翻滚是最大幅度的动）
     */
    fun trigger(actionId: String): Boolean {
        val player = Minecraft.getInstance().player ?: return false
        if (player.isDeadOrDying || player.isSpectator || player.isPassenger) return false
        if (org.lantern.core.input.InputLockStore.isLocked("move")) return false
        return AnimationHost.inputPressed(actionId, MoveDirection.current())
    }

    /** 起动位移：方向取自八方向键名，时长缺省跟随剪辑长度，与动画同步收尾 */
    fun startDash(motion: MotionDef, direction: String, clipLengthSeconds: Float) {
        val player = Minecraft.getInstance().player ?: return
        if (motion.vertical != 0f) {
            val m = player.deltaMovement
            player.deltaMovement = m.add(0.0, motion.vertical * 0.05, 0.0)
        }
        if (motion.distance <= 0f) {
            activeDash = null
            return
        }
        val seconds = if (motion.duration > 0f) motion.duration else clipLengthSeconds
        val durationMs = (seconds * 1000f).toLong().coerceAtLeast(1L)

        // 朝向基准取玩家视角 yaw：MC 的 yaw 0 = +Z（南），前向 = (-sin, cos)，
        // 右向 = (-cos, -sin)（面朝南时右手指向西 -X）
        val yaw = Math.toRadians(player.yRot.toDouble())
        val fx = -Math.sin(yaw)
        val fz = Math.cos(yaw)
        val rx = -Math.cos(yaw)
        val rz = -Math.sin(yaw)

        var dx: Double
        var dz: Double
        when (direction) {
            "backward" -> { dx = -fx; dz = -fz }
            "left" -> { dx = -rx; dz = -rz }
            "right" -> { dx = rx; dz = rz }
            "forward_left" -> { dx = fx - rx; dz = fz - rz }
            "forward_right" -> { dx = fx + rx; dz = fz + rz }
            "backward_left" -> { dx = -fx - rx; dz = -fz - rz }
            "backward_right" -> { dx = -fx + rx; dz = -fz + rz }
            else -> { dx = fx; dz = fz }   // forward 与无方向输入都朝正前
        }
        val len = Math.sqrt(dx * dx + dz * dz)
        if (len < 1.0E-6) return
        activeDash = ActiveDash(dx / len, dz / len, motion.distance.toDouble(), durationMs, System.currentTimeMillis(), motion.curve)
    }

    /**
     * 每 tick 驱动位移（由客户端 tick 回调调用）。
     *
     * 速度曲线 f(t) 在 [0,1] 上积分为 1，速度 = 距离 / 时长 × f(t)：配置里写几格就走几格，
     * 不受地面摩擦影响（摩擦只作用在残余速度上，而这里每 tick 直接改写水平分量）。竖直分量保留
     */
    fun tickDash() {
        val dash = activeDash ?: return
        val player = Minecraft.getInstance().player ?: run { activeDash = null; return }
        // 位移的生命周期跟着动作走：动作被顶掉由 AnimationHost.stopMotion 清；这里兜住
        // 起手后才到达的输入锁与死亡/骑乘——人不该在锁住或死了之后还在滑
        if (player.isDeadOrDying || player.isPassenger || org.lantern.core.input.InputLockStore.isLocked("move")) {
            activeDash = null
            return
        }
        val t = (System.currentTimeMillis() - dash.startMs).toDouble() / dash.durationMs
        if (t >= 1.0) {
            activeDash = null
            return
        }
        val shape = when (dash.curve) {
            "linear" -> 1.0
            "ease_in" -> 2.0 * t
            "ease_in_out" -> if (t < 0.5) 4.0 * t else 4.0 * (1.0 - t)
            else -> 2.0 * (1.0 - t)   // ease_out：起手最快，旧版翻滚的手感
        }
        val perTick = dash.distance / (dash.durationMs / 1000.0) * shape * 0.05
        val m = player.deltaMovement
        player.deltaMovement = net.minecraft.world.phys.Vec3(dash.dirX * perTick, m.y, dash.dirZ * perTick)
    }

    /** 动作被打断、退服、切世界时清掉进行中的位移 */
    fun clearDash() {
        activeDash = null
    }
}
