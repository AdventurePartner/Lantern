package org.lantern.uix.widget

import org.lantern.uix.IComponent
import org.lantern.uix.enums.Position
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
}
