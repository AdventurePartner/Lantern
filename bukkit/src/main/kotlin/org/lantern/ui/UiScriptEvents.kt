package org.lantern.ui

import com.google.gson.JsonElement
import org.bukkit.entity.Player
import org.bukkit.event.Event
import org.bukkit.event.HandlerList

/**
 * 客户端界面脚本 `server.send(name, data)` 发来的消息，在主线程同步触发。
 *
 * 界面 id、消息名和数据都是客户端写的，只校验过界面 id 是服务端加载过的界面：
 * 附属要自己判断玩家此刻能不能做这件事（扣钱、发物品之前查权限与状态），不能因为
 * 「按钮只在某个界面里」就相信消息一定来自那个按钮。回复用
 * [org.lantern.network.NetworkHandler.sendUiScriptMessage]，脚本里 `server.on(事件名, fn)` 接收
 */
class LanternUiScriptEvent(
    val player: Player,
    /** 发消息的界面 id（screens/huds 里的 `id`） */
    val screenId: String,
    /** `server.send` 的第一个参数 */
    val name: String,
    /** `server.send` 的第二个参数；没带数据时为 JsonNull */
    val data: JsonElement
) : Event() {

    companion object {
        private val HANDLERS = HandlerList()

        @JvmStatic
        fun getHandlerList() = HANDLERS
    }

    override fun getHandlers(): HandlerList = HANDLERS
}
