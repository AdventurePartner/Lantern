package org.lantern.action

import net.minecraft.client.Minecraft
import org.lantern.animation.AnimationHost
import org.lantern.internal.util.KeySpec

/**
 * 动作键轮询（五端每客户端 tick 调用）：本地玩家当前动画图里写了 key 的动作，按下边沿发起。
 * 与 keys.yml 的通道分开跟踪按下集，两者绑同一个键时互不干扰
 */
object PlayerActionInput {

    private val parsed = HashMap<String, KeySpec>()
    private val pressed = HashSet<String>()

    /** @param window GLFW 窗口句柄（1.21.9 起 Window.getWindow 改名 handle，由调用方取） */
    fun poll(client: Minecraft, window: Long) {
        val player = client.player ?: return
        val instance = AnimationHost.instance(player.uuid) ?: return
        // 界面打开时不触发：此时按键属于 UI 输入
        if (client.screen != null) {
            pressed.clear()
            return
        }
        for (actionId in instance.graphDef.actions) {
            val key = instance.defs.actions[actionId]?.trigger?.key ?: continue
            val down = parsed.getOrPut(key) { KeySpec.parse(key) }.isDown(window)
            if (down == actionId in pressed) continue
            if (down) {
                pressed.add(actionId)
                PlayerActionStore.trigger(actionId)
            } else {
                pressed.remove(actionId)
            }
        }
    }

    fun clear() {
        parsed.clear()
        pressed.clear()
    }
}
