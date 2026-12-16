package org.lantern.uix.canvas.impl

import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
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
        override fun render(arg: GuiGraphics, i: Int, j: Int, f: Float) {
        }
    }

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

    override fun renderBackground(graphics: GuiGraphics, mouseX: Int, mouseY: Int, partialTick: Float) {
    }

    override fun render(graphics: GuiGraphics, mouseX: Int, mouseY: Int, partialTick: Float) {
        BackgroundPainter.paint(graphics, options.backdrop, 0, 0, width, height)
        LayoutCache.getOrCompute(rootWidget, width, height)
        EventDispatcher.pointerFrame(mouseX, mouseY)
        InventorySlotInteraction.frame(rootWidget, mouseX, mouseY)
        BackdropGlass.canvasTint = (options.backdrop as? Background.Color)?.argb
        try {
            WidgetRendererRegistry.render(rootWidget, graphics, mouseX, mouseY, partialTick)
        } finally {
            BackdropGlass.canvasTint = null
        }
        EventDispatcher.updateHover(this, mouseX, mouseY)
        TooltipRenderer.renderTooltipPass(rootWidget, graphics, mouseX, mouseY)
        renderCarriedItem(graphics, mouseX, mouseY)
    }

    private fun renderCarriedItem(graphics: GuiGraphics, mouseX: Int, mouseY: Int) {
        val (stack, countText) = InventorySlotInteraction.carriedDisplay() ?: return
        graphics.nextStratum()
        graphics.renderItem(stack, mouseX - 8, mouseY - 8)
        graphics.renderItemDecorations(font, stack, mouseX - 8, mouseY - 8, countText)
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        if (event.button() == 0) {
            FocusManager.blurIfOutside(event.x().toInt(), event.y().toInt())
        }
        if (InventorySlotInteraction.mouseClicked(event.x(), event.y(), event.button(), event.hasShiftDown(), isPickKey(event))) {
            return true
        }
        EventDispatcher.pointerDown(this, event.x().toInt(), event.y().toInt(), event.button())
        return super.mouseClicked(event, doubleClick)
    }

    override fun mouseDragged(event: MouseButtonEvent, dragX: Double, dragY: Double): Boolean {
        if (InventorySlotInteraction.mouseDragged(event.x(), event.y())) return true
        return super.mouseDragged(event, dragX, dragY)
    }

    override fun mouseReleased(event: MouseButtonEvent): Boolean {
        if (EventDispatcher.pointerUp(event.x().toInt(), event.y().toInt(), event.button())) return true
        val released = super.mouseReleased(event)
        val handled = InventorySlotInteraction.mouseReleased(
            event.x(), event.y(), event.button(), event.hasShiftDown(), isPickKey(event)
        )
        return handled || released
    }

    override fun mouseScrolled(mouseX: Double, mouseY: Double, scrollX: Double, scrollY: Double): Boolean {
        if (EventDispatcher.wheel(this, mouseX.toInt(), mouseY.toInt(), scrollX, scrollY)) return true
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY)
    }

    private fun isPickKey(event: MouseButtonEvent): Boolean =
        Minecraft.getInstance().options.keyPickItem.matchesMouse(event)

    override fun charTyped(event: CharacterEvent): Boolean {
        val codePoint = event.codepoint()
        if (codePoint <= Char.MAX_VALUE.code && FocusManager.handleChar(codePoint.toChar())) {
            return true
        }
        return super.charTyped(event)
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        if (FocusManager.handleKey(event.key(), event.modifiers())) {
            return true
        }
        if (GuiKeys.press(screenId, rootWidget, event.key(), event.modifiers())) {
            return true
        }
        if (InventorySlotInteraction.keyPressed({ it.matches(event) }, event.hasControlDown())) {
            return true
        }
        return super.keyPressed(event)
    }

    override fun keyReleased(event: KeyEvent): Boolean {
        GuiKeys.release(screenId, rootWidget, event.key(), event.modifiers())
        return super.keyReleased(event)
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
}
