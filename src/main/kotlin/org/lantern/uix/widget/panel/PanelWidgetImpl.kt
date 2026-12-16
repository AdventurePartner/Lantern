package org.lantern.uix.widget.panel

import net.minecraft.client.gui.GuiGraphics
import org.lantern.uix.IComponent
import org.lantern.uix.event.EventType
import org.lantern.uix.event.MouseEvent
import org.lantern.uix.event.UiEvents
import org.lantern.uix.layout.Overflow
import org.lantern.uix.layout.ScrollState
import org.lantern.uix.layout.Scrolling
import org.lantern.uix.widget.BaseWidget
import org.lantern.uix.widget.IWidget

/** `panel` 与 `div` 共用的容器；两者只有类型名不同。tabs 的各部分也继承它，布局与渲染都按容器处理。 */
open class PanelWidgetImpl(override val widgetType: String = "panel") : BaseWidget() {

    @get:JvmName("getChildWidgets")
    val children: MutableList<IWidget> = mutableListOf()

    /** `overflow: auto / scroll` 时的滚动位置，见 [Scrolling]。 */
    val scroll = ScrollState()

    override fun getChildren(): List<IComponent> = children

    override val events: List<EventType<*>>
        get() = EVENTS

    /** 处理器没拦下时自己滚；滚到头不消费，外层的滚动容器或原版接着滚。 */
    override fun dispatchWheel(event: MouseEvent) {
        super.dispatchWheel(event)
        if (event.consumed || !Overflow.scrolls(this)) return
        if (!Scrolling.wheel(this, event.scrollX, event.scrollY)) return
        event.consume()
        emit(SCROLL, Unit)
    }

    override fun render(arg: GuiGraphics, i: Int, j: Int, f: Float) {
        super.render(arg, i, j, f)
    }

    companion object {
        /** 玩家滚动了容器（滚轮、拖滚动条）；脚本写 scrollTop / scrollLeft 不触发 */
        val SCROLL = EventType<Unit>("scroll")

        val EVENTS: List<EventType<*>> = UiEvents.BASE + SCROLL
    }
}
