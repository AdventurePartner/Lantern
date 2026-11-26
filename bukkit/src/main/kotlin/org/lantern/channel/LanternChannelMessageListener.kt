package org.lantern.channel

import com.google.gson.JsonParser
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import org.bukkit.plugin.messaging.PluginMessageListener
import org.lantern.animation.ActionAuthority
import org.lantern.config.UiConfigurations
import org.lantern.core.protocol.LanternProtocol
import org.lantern.handler.CacheHandler
import org.lantern.ui.LanternUiScriptEvent
import org.lantern.util.PlayerUtils.executeCommands
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class LanternChannelMessageListener : PluginMessageListener {

    // Per-player last message timestamp for rate limiting
    private val lastMessageTime = ConcurrentHashMap<UUID, Long>()
    private val COOLDOWN_MS = 50L

    /**
     * 动作消息（type 5/6/7）限流：按 200ms 窗口计数，超过上限丢弃。
     * 不能用键盘包那种「两包间隔 < 50ms 即丢」——连招的上一段播完与下一段起播常挤在同一 tick
     */
    private class EventWindow(var startMs: Long, var count: Int)
    private val eventWindows = ConcurrentHashMap<UUID, EventWindow>()
    private val EVENT_WINDOW_MS = 200L
    private val EVENT_WINDOW_LIMIT = 24

    /** 界面脚本消息（type 4）限流：客户端自己限 10 条/秒，这里按 1 秒 20 条兜底 */
    private val scriptWindows = ConcurrentHashMap<UUID, EventWindow>()
    private val SCRIPT_WINDOW_MS = 1000L
    private val SCRIPT_WINDOW_LIMIT = 20

    fun removePlayer(uuid: UUID) {
        lastMessageTime.remove(uuid)
        eventWindows.remove(uuid)
        scriptWindows.remove(uuid)
    }

    private fun allowEvent(uuid: UUID): Boolean = allow(eventWindows, uuid, EVENT_WINDOW_MS, EVENT_WINDOW_LIMIT)

    private fun allow(windows: ConcurrentHashMap<UUID, EventWindow>, uuid: UUID, windowMs: Long, limit: Int): Boolean {
        val now = System.currentTimeMillis()
        val window = windows.computeIfAbsent(uuid) { EventWindow(now, 0) }
        if (now - window.startMs > windowMs) {
            window.startMs = now
            window.count = 0
        }
        window.count++
        return window.count <= limit
    }

    override fun onPluginMessageReceived(
        channel: String,
        player: Player,
        message: ByteArray
    ) {
        when (message.firstOrNull()?.toInt()) {
            LanternProtocol.C2S_KEYBOARD_PACKET_TYPE -> {
                // 键盘包保留 50ms 限流
                val now = System.currentTimeMillis()
                val lastTime = lastMessageTime.put(player.uniqueId, now)
                if (lastTime != null && now - lastTime < COOLDOWN_MS) return
                // 长度字段是客户端写的：共享解码器限长并校验剩余字节，坏包直接丢
                val packet = LanternProtocol.decodeKeyboardC2S(message) ?: return
                resolveKeyboard(player, packet.key, packet.press, packet.inGui)
            }
            // 动作消息：起播只作用于发包者本人；播完只认服务端指定的回报者（实例号与 UUID 是客户端写的，不可信）
            LanternProtocol.C2S_ACTION_START_PACKET_TYPE -> {
                if (!allowEvent(player.uniqueId)) return
                val packet = LanternProtocol.decodeActionStartC2S(message) ?: return
                ActionAuthority.onActionStart(player, packet)
            }
            LanternProtocol.C2S_ACTION_REQUEST_PACKET_TYPE -> {
                if (!allowEvent(player.uniqueId)) return
                val packet = LanternProtocol.decodeActionRequestC2S(message) ?: return
                ActionAuthority.onActionRequest(player, packet)
            }
            LanternProtocol.C2S_ACTION_FINISH_PACKET_TYPE -> {
                if (!allowEvent(player.uniqueId)) return
                val packet = LanternProtocol.decodeActionFinishC2S(message) ?: return
                ActionAuthority.onActionFinish(player, packet)
            }
            LanternProtocol.C2S_UI_SCRIPT_PACKET_TYPE -> {
                // 界面脚本 server.send：只认服务端加载过的界面，数据交给附属自己校验
                if (!allow(scriptWindows, player.uniqueId, SCRIPT_WINDOW_MS, SCRIPT_WINDOW_LIMIT)) return
                val packet = LanternProtocol.decodeUiScriptC2S(message) ?: return
                if (!UiConfigurations.hasScreen(packet.screenId)) return
                val data = runCatching { JsonParser.parseString(packet.data) }.getOrNull() ?: return
                Bukkit.getPluginManager().callEvent(LanternUiScriptEvent(player, packet.screenId, packet.name, data))
            }
        }
    }

    private fun resolveKeyboard(player: Player, key: String, press: Boolean, inGui: Boolean) {
        // 相机调节键优先消化（返回 true = 相机已处理，不再走 keys.yml 命令派发）
        if (org.lantern.camera.ShoulderCameraService.handleKey(player, key, press, inGui)) return
        CacheHandler.keys[key]
            ?.takeIf { it.press == press && (it.inGui || !inGui) }
            ?.let { player.executeCommands(it.commands) }
    }
}