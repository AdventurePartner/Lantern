package org.lantern.uix.input

import net.minecraft.client.gui.screens.ChatScreen
import net.minecraft.client.gui.screens.Screen
import org.lantern.internal.chat.ChatChannelTabsRenderer
import org.lantern.internal.storage.UiScreenStorage
import org.lantern.uix.canvas.impl.GuiCanvas
import org.lantern.uix.event.EventDispatcher

/**
 * 原版界面上的 uix 鼠标输入（GuiCanvas 自己处理，不经这里）：聊天栏打开时的 HUD（`show-in-chat`）
 * 与贴在界面上的 overlay 接收按下 / 松开 / 滚轮，拖动由渲染入口每帧调 [EventDispatcher.pointerFrame]。
 *
 * 各平台在界面的按下 / 松开 / 滚轮事件（先于原版处理）里调用，返回 true 时取消原版处理；
 * 没命中可交互控件的点击照常交给原版（背包槽位、聊天链接、输入框等不受影响）。
 */
object ScreenPointerInput {

    /** 从最上层往下分发，被消费就停。聊天栏的频道按钮优先于 HUD。 */
    fun press(screen: Screen, mouseX: Double, mouseY: Double, button: Int): Boolean {
        if (screen is GuiCanvas) return false
        val x = mouseX.toInt()
        val y = mouseY.toInt()
        if (screen is ChatScreen && !ChatChannelTabsRenderer.isOver(x, y)) {
            for (root in UiScreenStorage.hudRootsInChat().asReversed()) {
                if (EventDispatcher.pointerDown(root, x, y, button)) return true
            }
        }
        // 背景层（index < 0）纯装饰，不参与点击
        for (match in UiScreenStorage.getOverlaysFor(screen).asReversed()) {
            if (match.index < 0) continue
            if (EventDispatcher.pointerDown(match.rootWidget, x, y, button)) return true
        }
        return false
    }

    /** 有组件捕获着鼠标时把松开交给它，并拦下原版的松开处理。 */
    fun release(screen: Screen, mouseX: Double, mouseY: Double, button: Int): Boolean {
        if (screen is GuiCanvas) return false
        return EventDispatcher.pointerUp(mouseX.toInt(), mouseY.toInt(), button)
    }

    /** 滚轮：分发顺序同按下，返回 true 时取消原版的滚动（聊天记录、创造物品栏等）。向上滚为正。 */
    fun scroll(screen: Screen, mouseX: Double, mouseY: Double, scrollX: Double, scrollY: Double): Boolean {
        if (screen is GuiCanvas) return false
        val x = mouseX.toInt()
        val y = mouseY.toInt()
        if (screen is ChatScreen) {
            for (root in UiScreenStorage.hudRootsInChat().asReversed()) {
                if (EventDispatcher.wheel(root, x, y, scrollX, scrollY)) return true
            }
        }
        for (match in UiScreenStorage.getOverlaysFor(screen).asReversed()) {
            if (match.index < 0) continue
            if (EventDispatcher.wheel(match.rootWidget, x, y, scrollX, scrollY)) return true
        }
        return false
    }
}
