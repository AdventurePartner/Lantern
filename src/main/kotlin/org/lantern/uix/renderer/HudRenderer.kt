package org.lantern.uix.renderer

import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.gui.screens.ChatScreen
import org.lantern.internal.asset.RenderProbe
import org.lantern.internal.storage.HudLayer
import org.lantern.internal.storage.UiScreenStorage
import org.lantern.uix.event.EventDispatcher

object HudRenderer {

    /**
     * 原版层（index < 0）：由平台挂钩在原版相机覆盖层之后、准星/快捷栏之前调用。
     * 可见性跟随原版 HUD——聊天、背包、箱子打开时依然绘制在界面后面。
     */
    fun renderBase(graphics: GuiGraphics) {
        if (!inWorld()) return
        val roots = UiScreenStorage.hudRoots(HudLayer.BASE)
        if (roots.isEmpty()) {
            RenderProbe.hit("hud.base_empty")
            return
        }
        RenderProbe.hit("hud.base")
        CanvasRenderer.hudCanvas.renderLayer(graphics, roots)
    }

    /**
     * 顶层（index >= 0）：画在全部原版 HUD 之上，任何界面打开时隐藏；
     * 聊天栏打开时只画 `show-in-chat` 的，它们这时能点击、拖拽（输入见 ScreenPointerInput）。
     */
    fun renderTop(graphics: GuiGraphics) {
        if (!inWorld()) return
        val client = Minecraft.getInstance()
        val screen = client.screen
        if (screen is ChatScreen) {
            renderInChat(graphics, client)
            return
        }
        if (screen != null) return
        org.lantern.anim.AnimDebugOverlay.render(graphics)
        val roots = UiScreenStorage.hudRoots(HudLayer.TOP)
        if (roots.isEmpty()) {
            RenderProbe.hit("hud.top_empty")
            return
        }
        RenderProbe.hit("hud.top")
        CanvasRenderer.hudCanvas.renderLayer(graphics, roots)
    }

    private fun renderInChat(graphics: GuiGraphics, client: Minecraft) {
        val roots = UiScreenStorage.hudRootsInChat()
        if (roots.isEmpty()) return
        // 与界面事件同一套 GUI 缩放坐标
        val scale = client.window.guiScale
        val mouseX = (client.mouseHandler.xpos() / scale).toInt()
        val mouseY = (client.mouseHandler.ypos() / scale).toInt()
        CanvasRenderer.hudCanvas.renderLayer(graphics, roots, mouseX, mouseY, interactive = true)
        EventDispatcher.updateHover(roots, mouseX, mouseY)
        EventDispatcher.pointerFrame(mouseX, mouseY)
    }

    private fun inWorld(): Boolean {
        val client = Minecraft.getInstance()
        if (client.options.hideGui) return false
        return client.player != null && client.level != null
    }
}
