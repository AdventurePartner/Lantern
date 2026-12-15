package org.lantern.internal.action

import net.minecraft.client.Minecraft
import org.lantern.uix.script.ScriptRuntime
import org.lantern.uix.widget.IWidget

/**
 * Executes action strings attached to buttons.
 *
 * Supported formats:
 *   close              — close the current screen
 *   command:<cmd>      — run a chat command (slash optional)
 *   open:<screen-id>   — open another GUI screen by id
 *   script:<function>  — call a function of the screen script that owns [source]
 */
object UiActionHandler {

    fun execute(action: String, source: IWidget? = null) {
        if (action.isBlank()) return
        val mc = Minecraft.getInstance()
        when {
            action == "close" -> mc.execute { mc.setScreen(null) }

            action.startsWith("command:") -> {
                val cmd = action.removePrefix("command:").trimStart('/')
                mc.execute {
                    mc.setScreen(null)
                    mc.player?.connection?.sendCommand(cmd)
                }
            }

            action.startsWith("open:") -> {
                val screenId = action.removePrefix("open:")
                mc.execute { openGui(screenId) }
            }

            // 点击就在主线程上，直接调用：脚本里 consume 不了已经发生的事件，但能拿到触发它的组件
            action.startsWith("script:") -> {
                val function = action.removePrefix("script:").trim()
                if (source != null && function.isNotEmpty()) ScriptRuntime.invokeAction(source, function)
            }
        }
    }

    /** 在主线程调用。 */
    fun openGui(screenId: String) {
        val mc = Minecraft.getInstance()
        val entry = org.lantern.internal.storage.UiScreenStorage.get(screenId) ?: return
        if (entry.type != org.lantern.internal.storage.ScreenType.GUI) return
        // 带 slot 的界面操作的是背包菜单；服务端还开着箱子等容器时先关掉，否则点击包的容器编号对不上
        val player = mc.player
        if (player != null && player.containerMenu !== player.inventoryMenu
            && org.lantern.uix.widget.slot.SlotWidgetImpl.containsSlot(entry.rootWidget)
        ) {
            player.closeContainer()
        }
        mc.setScreen(org.lantern.uix.canvas.impl.GuiCanvas(screenId, entry.rootWidget, entry.gui))
    }
}
