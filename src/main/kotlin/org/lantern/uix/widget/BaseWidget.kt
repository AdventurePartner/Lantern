package org.lantern.uix.widget

import org.lantern.uix.BaseComponent
import org.lantern.uix.IComponent
import org.lantern.uix.enums.Position
import org.lantern.uix.style.StyleRule

abstract class BaseWidget : BaseComponent(), IWidget {
    private var _parent: IComponent? = null
    private var _style: StyleRule = StyleRule.EMPTY
    private var position = Position.RELATIVE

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
}
