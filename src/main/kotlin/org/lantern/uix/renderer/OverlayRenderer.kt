package org.lantern.uix.renderer

import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import org.lantern.internal.storage.OverlayMatch
import org.lantern.internal.storage.UiScreenStorage
import org.lantern.uix.canvas.impl.GuiCanvas
import org.lantern.uix.event.EventDispatcher
import org.lantern.uix.layout.LayoutCache
import org.lantern.uix.script.ScriptRuntime
import org.lantern.uix.widget.IWidget

object OverlayRenderer {

    /**
     * 顶层通道：渲染 index >= 0 的 overlay（物品/tooltip 之上）。
     * 由 ScreenRenderMixin（renderWithTooltip TAIL）/ NeoForge ScreenEvent.Render.Post 触发。
     */
    fun tryRenderOverlay(screen: Screen, graphics: GuiGraphics, mouseX: Int, mouseY: Int, delta: Float) {
        ScriptRuntime.syncScreen(screen)
        if (screen is GuiCanvas) return
        val overlays = UiScreenStorage.getOverlaysFor(screen)

        // 容器锚定 overlay 的布局原点平移到容器面板左上角；命中与渲染仍使用屏幕绝对坐标
        val panel = (screen as? AbstractContainerScreen<*>) as? ContainerPanelBridge
        val roots = ArrayList<IWidget>(overlays.size)
        for (match in overlays) {
            if (match.index < 0) continue // 背景层走 renderContainerBackground（物品之下）
            layoutMatch(match, screen, panel)
            WidgetRendererRegistry.render(match.rootWidget, graphics, mouseX, mouseY, delta)
            TooltipRenderer.renderOverlayTooltipPass(match.rootWidget, graphics, mouseX, mouseY)
            roots.add(match.rootWidget)
        }
        if (roots.isNotEmpty()) EventDispatcher.updateHover(roots, mouseX, mouseY)
        // 拖动（resize 把手、onPointerDrag）按帧推进
        EventDispatcher.pointerFrame(mouseX, mouseY)
    }

    /** 是否应取消原版容器背景（renderBg）绘制：任一命中 overlay 声明了 cancel-vanilla-bg 即取消。 */
    fun shouldCancelVanillaBg(screen: Screen): Boolean =
        UiScreenStorage.getOverlaysFor(screen).any { it.cancelVanillaBg }

    /**
     * 是否应跳过原版容器的标签文字（renderLabels：界面标题、「物品栏」等）：
     * 任一命中 overlay 声明了 cancel-vanilla-labels 即跳过。与 cancel-vanilla-bg 互相独立。
     */
    fun shouldCancelVanillaLabels(screen: Screen): Boolean =
        UiScreenStorage.getOverlaysFor(screen).any { it.cancelVanillaLabels }

    /**
     * 背景层通道：渲染 index < 0 的 overlay（容器背景之上、物品/槽位之下）。
     * 由 ContainerBackgroundRenderMixin 在 renderBg 调用点触发；背景层不参与点击与悬停。
     * 槽位重定位声明（slot 节点）也在此通道应用——必须在原版槽位渲染之前写入 Slot.x/y。
     */
    fun renderContainerBackground(screen: Screen, graphics: GuiGraphics, mouseX: Int, mouseY: Int, delta: Float) {
        // 背景层先于顶层画：界面第一帧之前就让 overlay 脚本收到 open
        ScriptRuntime.syncScreen(screen)
        if (screen is GuiCanvas) return
        val container = screen as? AbstractContainerScreen<*>
        val panel = container as? ContainerPanelBridge
        val overlays = UiScreenStorage.getOverlaysFor(screen)
        if (container != null) SlotLayoutManager.apply(container, panel, overlays)
        for (match in overlays) {
            if (match.index >= 0) continue
            layoutMatch(match, screen, panel)
            WidgetRendererRegistry.render(match.rootWidget, graphics, mouseX, mouseY, delta)
        }
    }

    internal fun layoutMatch(match: OverlayMatch, screen: Screen, panel: ContainerPanelBridge?) {
        if (match.containerAnchored && panel != null) {
            LayoutCache.getOrCompute(
                match.rootWidget, panel.`lantern$getImageWidth`(), panel.`lantern$getImageHeight`(),
                panel.`lantern$getLeftPos`(), panel.`lantern$getTopPos`()
            )
        } else {
            LayoutCache.getOrCompute(match.rootWidget, screen.width, screen.height)
        }
    }
}
