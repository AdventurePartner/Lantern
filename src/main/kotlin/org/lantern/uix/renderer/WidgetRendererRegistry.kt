package org.lantern.uix.renderer

import net.minecraft.client.gui.GuiGraphics
import org.lantern.uix.interaction.ResizeHandles
import org.lantern.uix.interaction.Scrollbars
import org.lantern.uix.layout.Overflow
import org.lantern.uix.layout.WidgetGeometry
import org.lantern.uix.renderer.impl.ButtonRenderer
import org.lantern.uix.renderer.impl.EntityDollRenderer
import org.lantern.uix.renderer.impl.HotbarSelectionRenderer
import org.lantern.uix.renderer.impl.IconBarRenderer
import org.lantern.uix.renderer.impl.ImageRenderer
import org.lantern.uix.renderer.impl.InputRenderer
import org.lantern.uix.renderer.impl.PanelRenderer
import org.lantern.uix.renderer.impl.ProgressBarRenderer
import org.lantern.uix.renderer.impl.SlotRenderer
import org.lantern.uix.renderer.impl.TabIndicatorRenderer
import org.lantern.uix.renderer.impl.TextRenderer
import org.lantern.uix.renderer.impl.VanillaElementRenderer
import org.lantern.uix.style.Display
import org.lantern.uix.style.StyleRule
import org.lantern.uix.widget.IWidget
import org.lantern.uix.widget.panel.PanelWidgetImpl

object WidgetRendererRegistry {

    private val renderers = mutableMapOf<String, IWidgetRenderer<*>>()

    init {
        register("text", TextRenderer)
        register("button", ButtonRenderer)
        register("image", ImageRenderer)
        register("panel", PanelRenderer)
        register("div", PanelRenderer)
        register("input", InputRenderer)
        register("slot", SlotRenderer)
        register("hotbar-selection", HotbarSelectionRenderer)
        register("vanilla", VanillaElementRenderer)
        register("icon-bar", IconBarRenderer)
        register("progress-bar", ProgressBarRenderer)
        register("entity", EntityDollRenderer)
        // tabs 的各部分都是容器，按面板画（NeoForge 1.21.10/11 各有 PanelRenderer 副本，这里不用跟着加）
        register("tabs", PanelRenderer)
        register("tab", PanelRenderer)
        register("tab-list", PanelRenderer)
        register("tab-header", PanelRenderer)
        register("tab-indicator", TabIndicatorRenderer)
    }

    fun register(type: String, renderer: IWidgetRenderer<*>) {
        renderers[type] = renderer
    }

    /** [mouseX]/[mouseY] 与组件区域同一坐标系（父容器坐标）。 */
    fun render(widget: IWidget, graphics: GuiGraphics, mouseX: Int, mouseY: Int, delta: Float) {
        // display: none 在这里统一跳过（各渲染器只认 visible），1.21.10/11 的渲染器副本不用跟着改
        if (Display.isNone(widget)) return
        if (!renderClipped(widget, graphics, mouseX, mouseY, delta)) return
        // resize 把手盖在组件和它的子组件之上
        ResizeHandles.renderGrip(widget, graphics, mouseX, mouseY)
    }

    /** 返回是否画了（没有渲染器或整块被裁掉时为 false）。 */
    @Suppress("UNCHECKED_CAST")
    private fun renderClipped(widget: IWidget, graphics: GuiGraphics, mouseX: Int, mouseY: Int, delta: Float): Boolean {
        val renderer = renderers[widget.widgetType] as? IWidgetRenderer<IWidget> ?: return false
        if (!Overflow.clips(widget)) {
            renderer.render(widget, widget.style, graphics, mouseX, mouseY, delta)
            return true
        }
        // 空裁切矩形在各版本上的处理不一致，整块不可见时直接不画
        val box = WidgetGeometry.box(widget)
        if (box.width <= 0 || box.height <= 0) return false
        ScissorClip.push(graphics, box.x, box.y, box.width, box.height)
        try {
            renderer.render(widget, widget.style, graphics, mouseX, mouseY, delta)
            // 滚动条盖在子组件之上、仍在裁切范围里，坐标同组件区域（父容器坐标）
            if (widget is PanelWidgetImpl) Scrollbars.render(widget, box, graphics, mouseX, mouseY)
        } finally {
            ScissorClip.pop(graphics)
        }
        return true
    }
}
