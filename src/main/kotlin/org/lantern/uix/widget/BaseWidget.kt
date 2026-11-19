package org.lantern.uix.widget

import org.lantern.uix.BaseComponent
import org.lantern.uix.IComponent
import org.lantern.uix.enums.Position
import org.lantern.uix.event.MouseEvent
import org.lantern.uix.style.StyleRule

abstract class BaseWidget : BaseComponent(), IWidget {
    private var _parent: IComponent? = null
    private var _style: StyleRule = StyleRule.EMPTY
    private var position = Position.RELATIVE

    private val pointerDownHandlers = mutableListOf<(MouseEvent) -> Unit>()
    private val pointerDragHandlers = mutableListOf<(MouseEvent) -> Unit>()
    private val pointerUpHandlers = mutableListOf<(MouseEvent) -> Unit>()

    override var parent: IComponent?
        get() = _parent
        set(value) { _parent = value }

    override var style: StyleRule
        get() = _style
        set(value) { _style = value }

    override var tooltip: String = ""

    override var id: String = ""

    /** 界面脚本给这个组件建的句柄：同一个组件在脚本里始终是同一个对象，随组件一起回收。 */
    var scriptHandle: Any? = null

    override fun getPosition(): Position = position

    override fun onPointerDown(handler: (MouseEvent) -> Unit) {
        pointerDownHandlers.add(handler)
    }

    override fun onPointerDrag(handler: (MouseEvent) -> Unit) {
        pointerDragHandlers.add(handler)
    }

    override fun onPointerUp(handler: (MouseEvent) -> Unit) {
        pointerUpHandlers.add(handler)
    }

    override fun dispatchPointerDown(event: MouseEvent) = dispatch(pointerDownHandlers, event)

    override fun dispatchPointerDrag(event: MouseEvent) = dispatch(pointerDragHandlers, event)

    override fun dispatchPointerUp(event: MouseEvent) = dispatch(pointerUpHandlers, event)

    private fun dispatch(handlers: List<(MouseEvent) -> Unit>, event: MouseEvent) {
        for (handler in handlers) {
            handler(event)
            if (event.consumed) return
        }
    }
}