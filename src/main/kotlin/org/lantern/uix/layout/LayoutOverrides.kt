package org.lantern.uix.layout

import org.lantern.uix.widget.IWidget
import java.util.IdentityHashMap

/**
 * 运行期尺寸覆盖：玩家拖动 resize 把手或扩展代码设置的宽高，优先于样式里的 width/height（含百分比），
 * 仍受 min/max 约束。只对参与布局计算的组件生效（flex 子项、根节点、自由摆放容器里的容器）。
 *
 * 覆盖挂在组件实例上，不持久化；服务端重新下发界面时组件树重建，覆盖随之清空。
 */
object LayoutOverrides {

    private class Size(val width: Int?, val height: Int?)

    private val sizes = IdentityHashMap<IWidget, Size>()

    fun width(widget: IWidget): Int? = sizes[widget]?.width

    fun height(widget: IWidget): Int? = sizes[widget]?.height

    fun has(widget: IWidget): Boolean = sizes.containsKey(widget)

    /** 设置覆盖宽高（null = 该方向沿用样式）并立即重排所在的树。 */
    fun setSize(widget: IWidget, width: Int?, height: Int?) {
        put(widget, width, height)
        LayoutCache.relayout(rootOf(widget))
    }

    /** 只改覆盖不重排（试探布局用，调用方自己负责还原）。 */
    internal fun put(widget: IWidget, width: Int?, height: Int?) {
        if (width == null && height == null) {
            sizes.remove(widget)
        } else {
            sizes[widget] = Size(width?.coerceAtLeast(0), height?.coerceAtLeast(0))
        }
    }

    fun clear(widget: IWidget) {
        if (sizes.remove(widget) != null) LayoutCache.relayout(rootOf(widget))
    }

    /** 界面重新下发时调用，旧组件树的覆盖全部丢弃。 */
    fun clearAll() {
        sizes.clear()
    }

    fun rootOf(widget: IWidget): IWidget {
        var current = widget
        while (true) {
            current = current.parent as? IWidget ?: return current
        }
    }
}
