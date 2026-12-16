package org.lantern.uix

import net.minecraft.client.gui.components.Renderable
import org.lantern.uix.enums.MountPoint
import org.lantern.uix.event.EventType
import org.lantern.uix.event.MouseEvent
import org.lantern.uix.event.UiEvents

interface IComponent : Renderable {

    var x: Int

    var y: Int

    var width: Int

    var height: Int

    var hovered: Boolean

    fun computeMount()

    fun getMount(point: MountPoint): IntArray

    fun getChildren(): List<IComponent> = emptyList()

    /** 这个组件能发出的事件：[UiEvents.BASE]，控件类在此基础上追加自己的扩展事件 */
    val events: List<EventType<*>>

    /** 挂处理器；[type] 不在 [events] 里时抛 [IllegalArgumentException] */
    fun <E : Any> on(type: EventType<E>, handler: (E) -> Unit)

    /** 按挂上的顺序调用 [type] 的处理器；载荷被 consume 后不再调用后面的 */
    fun <E : Any> emit(type: EventType<E>, event: E)

    // 基础事件的入口，由 EventDispatcher 调用。控件覆盖它们来加默认行为（按钮的 action、输入框聚焦……）

    fun dispatchClick(event: MouseEvent) = emit(UiEvents.CLICK, event)

    fun dispatchDoubleClick(event: MouseEvent) = emit(UiEvents.DOUBLE_CLICK, event)

    fun dispatchPointerDown(event: MouseEvent) = emit(UiEvents.POINTER_DOWN, event)

    fun dispatchPointerDrag(event: MouseEvent) = emit(UiEvents.POINTER_DRAG, event)

    fun dispatchPointerUp(event: MouseEvent) = emit(UiEvents.POINTER_UP, event)

    fun dispatchMouseEnter(event: MouseEvent) = emit(UiEvents.ENTER, event)

    fun dispatchMouseLeave(event: MouseEvent) = emit(UiEvents.LEAVE, event)

    fun dispatchMouseMove(event: MouseEvent) = emit(UiEvents.MOVE, event)

    fun dispatchWheel(event: MouseEvent) = emit(UiEvents.WHEEL, event)
}
