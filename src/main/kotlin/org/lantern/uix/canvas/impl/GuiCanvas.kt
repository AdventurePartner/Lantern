package org.lantern.uix.canvas.impl

import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.Component
import org.lantern.uix.BaseComponent
import org.lantern.uix.IComponent
import org.lantern.uix.backdrop.BackdropGlass
import org.lantern.uix.canvas.GuiOptions
import org.lantern.uix.enums.MountPoint
import org.lantern.uix.event.EventDispatcher
import org.lantern.uix.event.EventType
import org.lantern.uix.input.FocusManager
import org.lantern.uix.input.GuiKeys
import org.lantern.uix.interaction.InventorySlotInteraction
import org.lantern.uix.layout.LayoutCache
import org.lantern.uix.renderer.BackgroundPainter
import org.lantern.uix.renderer.TooltipRenderer
import org.lantern.uix.renderer.WidgetRendererRegistry
import org.lantern.uix.script.ScriptRuntime
import org.lantern.uix.style.Background
import org.lantern.uix.widget.IWidget

class GuiCanvas(
    private val screenId: String,
    private val rootWidget: IWidget,
    private val options: GuiOptions = GuiOptions.DEFAULT
) : Screen(Component.literal(screenId)), IComponent {

    private val delegate = object : BaseComponent() {
        override fun render(arg: GuiGraphics, i: Int, j: Int, f: Float) {}
    }

    // region IComponent delegation
    override var x: Int
        get() = delegate.x
        set(value) { delegate.x = value }
    override var y: Int
        get() = delegate.y
        set(value) { delegate.y = value }
    override var width: Int
        get() = super.width
        set(value) { super.width = value }
    override var height: Int
        get() = super.height
        set(value) { super.height = value }
    override var hovered: Boolean
        get() = delegate.hovered
        set(value) { delegate.hovered = value }

    override fun computeMount() = delegate.computeMount()
    override fun getMount(point: MountPoint) = delegate.getMount(point)

    override fun getChildren(): List<IComponent> = listOf(rootWidget)

    override val events: List<EventType<*>> get() = delegate.events
    override fun <E : Any> on(type: EventType<E>, handler: (E) -> Unit) = delegate.on(type, handler)
    override fun <E : Any> emit(type: EventType<E>, event: E) = delegate.emit(type, event)
    // endregion

    /**
     * No-op: prevents vanilla blur post-process and any mod hooks on renderBackground
     * from covering our UI. The dim overlay is drawn manually in render().
     */
    override fun renderBackground(guiGraphics: GuiGraphics, mouseX: Int, mouseY: Int, partialTick: Float) {}

    override fun render(guiGraphics: GuiGraphics, mouseX: Int, mouseY: Int, partialTick: Float) {
        val screenWidth = (this as Screen).width
        val screenHeight = (this as Screen).height
        // 背景遮罩（backdrop）手动画，不触发原版模糊与其他模组挂在 renderBackground 上的东西
        BackgroundPainter.paint(guiGraphics, options.backdrop, 0, 0, screenWidth, screenHeight)
        LayoutCache.getOrCompute(rootWidget, screenWidth, screenHeight)
        EventDispatcher.pointerFrame(mouseX, mouseY)
        InventorySlotInteraction.frame(rootWidget, mouseX, mouseY)
        BackdropGlass.canvasTint = (options.backdrop as? Background.Color)?.argb
        try {
            WidgetRendererRegistry.render(rootWidget, guiGraphics, mouseX, mouseY, partialTick)
        } finally {
            BackdropGlass.canvasTint = null
        }
        EventDispatcher.updateHover(this, mouseX, mouseY)
        TooltipRenderer.renderTooltipPass(rootWidget, guiGraphics, mouseX, mouseY)
        renderCarriedItem(guiGraphics, mouseX, mouseY)
        // Intentionally not calling super.render() to avoid re-triggering renderBackground
    }

    private fun renderCarriedItem(guiGraphics: GuiGraphics, mouseX: Int, mouseY: Int) {
        val (stack, countText) = InventorySlotInteraction.carriedDisplay() ?: return
        val pose = guiGraphics.pose()
        pose.pushPose()
        pose.translate(0f, 0f, CARRIED_ITEM_Z)
        guiGraphics.renderItem(stack, mouseX - 8, mouseY - 8)
        guiGraphics.renderItemDecorations(font, stack, mouseX - 8, mouseY - 8, countText)
        pose.popPose()
    }

    override fun mouseClicked(mouseX: Double, mouseY: Double, button: Int): Boolean {
        if (button == 0) {
            FocusManager.blurIfOutside(mouseX.toInt(), mouseY.toInt())
        }
        if (InventorySlotInteraction.mouseClicked(mouseX, mouseY, button, Screen.hasShiftDown(), isPickKey(button))) {
            return true
        }
        EventDispatcher.pointerDown(this, mouseX.toInt(), mouseY.toInt(), button)
        return super.mouseClicked(mouseX, mouseY, button)
    }

    override fun mouseDragged(mouseX: Double, mouseY: Double, button: Int, dragX: Double, dragY: Double): Boolean {
        if (InventorySlotInteraction.mouseDragged(mouseX, mouseY)) return true
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY)
    }

    override fun mouseReleased(mouseX: Double, mouseY: Double, button: Int): Boolean {
        if (EventDispatcher.pointerUp(mouseX.toInt(), mouseY.toInt(), button)) return true
        val released = super.mouseReleased(mouseX, mouseY, button)
        val handled = InventorySlotInteraction.mouseReleased(mouseX, mouseY, button, Screen.hasShiftDown(), isPickKey(button))
        return handled || released
    }

    override fun mouseScrolled(mouseX: Double, mouseY: Double, scrollX: Double, scrollY: Double): Boolean {
        if (EventDispatcher.wheel(this, mouseX.toInt(), mouseY.toInt(), scrollX, scrollY)) return true
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY)
    }

    private fun isPickKey(button: Int): Boolean =
        Minecraft.getInstance().options.keyPickItem.matchesMouse(button)

    override fun charTyped(codePoint: Char, modifiers: Int): Boolean {
        if (FocusManager.handleChar(codePoint)) return true
        return super.charTyped(codePoint, modifiers)
    }

    override fun keyPressed(keyCode: Int, scanCode: Int, modifiers: Int): Boolean {
        if (FocusManager.handleKey(keyCode, modifiers)) return true
        if (GuiKeys.press(screenId, rootWidget, keyCode, modifiers)) return true
        if (InventorySlotInteraction.keyPressed({ it.matches(keyCode, scanCode) }, Screen.hasControlDown())) return true
        return super.keyPressed(keyCode, scanCode, modifiers)
    }

    override fun keyReleased(keyCode: Int, scanCode: Int, modifiers: Int): Boolean {
        GuiKeys.release(screenId, rootWidget, keyCode, modifiers)
        return super.keyReleased(keyCode, scanCode, modifiers)
    }

    /** setScreen 换上本界面时调用一次（窗口缩放只会重新 init），界面脚本的 open 挂在这里 */
    override fun added() {
        super.added()
        GuiKeys.reset()
        ScriptRuntime.onGuiOpened(screenId, rootWidget)
    }

    override fun removed() {
        GuiKeys.reset()
        EventDispatcher.cancelCapture()
        FocusManager.blur()
        InventorySlotInteraction.close()
        ScriptRuntime.onGuiClosed(screenId, rootWidget)
        super.removed()
    }

    override fun isPauseScreen(): Boolean = false

    /** `close-on-esc: false`：ESC 不关闭，只能经 close 动作、ui.close() 或服务端关闭 */
    override fun shouldCloseOnEsc(): Boolean = options.closeOnEsc

    private companion object {
        /** 与原版容器界面手上物品同高：盖过格子里的物品，低于提示框（400）。 */
        const val CARRIED_ITEM_Z = 232f
    }
}
