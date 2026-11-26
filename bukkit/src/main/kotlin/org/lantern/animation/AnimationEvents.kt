package org.lantern.animation

import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.bukkit.event.Cancellable
import org.bukkit.event.Event
import org.bukkit.event.HandlerList

/**
 * 玩家发起动作时触发（predicted 动作本地已经起播、confirmed 动作还在等放行），可取消。
 *
 * 取消后：predicted 动作在发起者客户端回滚（淡出、停位移、退冷却），其他玩家看不到；
 * confirmed 动作不会播放。扣蓝、扣耐力、技能冷却这类资源判定写在这里
 */
class LanternActionRequestEvent(
    val player: Player,
    val actionId: String,
    val step: Int,
    /** 发起时的八方向名（forward / backward_left / none ...） */
    val direction: String,
    /** true = 客户端已经先播了（predicted） */
    val predicted: Boolean
) : Event(), Cancellable {
    private var cancelled = false
    override fun isCancelled(): Boolean = cancelled
    override fun setCancelled(cancel: Boolean) {
        cancelled = cancel
    }

    override fun getHandlers(): HandlerList = HANDLERS

    companion object {
        @JvmStatic
        private val HANDLERS = HandlerList()

        @JvmStatic
        fun getHandlerList(): HandlerList = HANDLERS
    }
}

/** 动作开始（服务端时间线起跑）。[actionId] 对临时动作是 `clip:剪辑名` */
class LanternActionStartEvent(val animEntity: Entity, val actionId: String, val step: Int, val instance: Long) : Event() {
    override fun getHandlers(): HandlerList = HANDLERS

    companion object {
        @JvmStatic
        private val HANDLERS = HandlerList()

        @JvmStatic
        fun getHandlerList(): HandlerList = HANDLERS
    }
}

/** 动作自然播完 */
class LanternActionFinishEvent(val animEntity: Entity, val actionId: String, val step: Int, val instance: Long) : Event() {
    override fun getHandlers(): HandlerList = HANDLERS

    companion object {
        @JvmStatic
        private val HANDLERS = HandlerList()

        @JvmStatic
        fun getHandlerList(): HandlerList = HANDLERS
    }
}

/** 动作被打断（同槽新动作顶替、被停止或回滚），未执行的服务端事件与窗口作废 */
class LanternActionInterruptEvent(val animEntity: Entity, val actionId: String, val step: Int, val instance: Long) : Event() {
    override fun getHandlers(): HandlerList = HANDLERS

    companion object {
        @JvmStatic
        private val HANDLERS = HandlerList()

        @JvmStatic
        fun getHandlerList(): HandlerList = HANDLERS
    }
}
