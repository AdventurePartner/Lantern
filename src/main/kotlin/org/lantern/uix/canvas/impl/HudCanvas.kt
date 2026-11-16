package org.lantern.uix.canvas.impl

import net.minecraft.client.gui.GuiGraphics
import org.lantern.internal.storage.HudLayer
import org.lantern.internal.storage.UiScreenStorage
import org.lantern.uix.canvas.BaseCanvas
import org.lantern.uix.layout.LayoutCache
import org.lantern.uix.renderer.UixRenderContext
import org.lantern.uix.renderer.WidgetRendererRegistry
import org.lantern.uix.widget.IWidget

class HudCanvas : BaseCanvas() {

    override fun render(arg: GuiGraphics, i: Int, j: Int, f: Float) {
        renderLayer(arg, UiScreenStorage.hudRoots(HudLayer.TOP))
    }

    /** 不接收鼠标时鼠标坐标传 0；[interactive] 为聊天栏打开时的 show-in-chat HUD。 */
    fun renderLayer(
        graphics: GuiGraphics,
        roots: List<IWidget>,
        mouseX: Int = 0,
        mouseY: Int = 0,
        interactive: Boolean = false
    ) {
        width = graphics.guiWidth()
        height = graphics.guiHeight()

        UixRenderContext.inHud(interactive) {
            roots.forEach { rootWidget ->
                LayoutCache.getOrCompute(rootWidget, width, height)
                WidgetRendererRegistry.render(rootWidget, graphics, mouseX, mouseY, 0f)
            }
        }
    }
}
