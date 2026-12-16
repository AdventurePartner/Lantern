package org.lantern.uix.style

/**
 * style 随组件状态变化的组件（tabs 的标签头）：[org.lantern.uix.widget.IWidget.style] 是叠上当前状态后的结果，
 * [baseStyle] 是写进配置的那份。脚本读写样式要用 [baseStyle]，否则一次写入就会把当时的状态样式固化进去。
 */
interface StatefulStyle {
    var baseStyle: StyleRule
}
