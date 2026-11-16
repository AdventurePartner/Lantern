package org.lantern.uix.widget

import org.lantern.uix.IComponent
import org.lantern.uix.enums.Position
import org.lantern.uix.event.MouseEvent
import org.lantern.uix.style.StyleRule

interface IWidget : IComponent {

    var parent: IComponent?

    var style: StyleRule

    var tooltip: String

    /** 配置里节点的 `id`，没写时为空；扩展代码经 UiScreenStorage.findWidget 按它找组件。 */
    var id: String

    /** Widget type identifier, matches the "type" field in config JSON. */
    val widgetType: String

    fun getPosition(): Position

    /**
     * 按下 / 拖动 / 松开（坐标相对组件区域）。按下时处理器 consume 了事件，组件就捕获鼠标：
     * 之后每帧鼠标移动发 onPointerDrag，松开发 onPointerUp，即使鼠标已离开组件区域。
     */
    fun onPointerDown(handler: (MouseEvent) -> Unit)

    fun onPointerDrag(handler: (MouseEvent) -> Unit)

    fun onPointerUp(handler: (MouseEvent) -> Unit)

    fun dispatchPointerDown(event: MouseEvent)

    fun dispatchPointerDrag(event: MouseEvent)

    fun dispatchPointerUp(event: MouseEvent)
}