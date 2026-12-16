package org.lantern.uix

import net.minecraft.client.gui.GuiGraphics
import org.lantern.uix.enums.MountPoint
import org.lantern.uix.event.Consumable
import org.lantern.uix.event.EventType
import org.lantern.uix.event.MouseEvent
import org.lantern.uix.event.UiEvents

abstract class BaseComponent : IComponent {
    // 当前挂载点坐标, 注意此处非实时
    private val mount = Array(9) { intArrayOf(0, 0) }
    private var _width = 0
    private var _height = 0
    private var _x = 0
    private var _y = 0
    private var lastWidth = 0
    private var lastHeight = 0

    override var hovered: Boolean = false

    /** 事件 → 处理器；没挂过处理器的事件不占位 */
    private val handlers = HashMap<EventType<*>, MutableList<(Any) -> Unit>>(4)

    override var x: Int
        get() = _x
        set(value) {
            _x = value
        }
    override var y: Int
        get() = _y
        set(value) {
            _y = value
        }
    override var width: Int
        get() = _width
        set(value) {
            _width = value
        }
    override var height: Int
        get() = _height
        set(value) {
            _height = value
        }

    override val events: List<EventType<*>>
        get() = UiEvents.BASE

    override fun <E : Any> on(type: EventType<E>, handler: (E) -> Unit) {
        require(type in events) { "${javaClass.simpleName} 没有 '${type.name}' 事件" }
        @Suppress("UNCHECKED_CAST")
        handlers.getOrPut(type) { ArrayList(1) }.add(handler as (Any) -> Unit)
    }

    override fun <E : Any> emit(type: EventType<E>, event: E) {
        val list = handlers[type] ?: return
        // 按下标遍历：处理器里再挂的处理器从下一次事件起生效
        for (i in 0 until list.size) {
            list[i](event)
            if (event is Consumable && event.consumed) return
        }
    }

    override fun dispatchMouseEnter(event: MouseEvent) {
        hovered = true
        emit(UiEvents.ENTER, event)
    }

    override fun dispatchMouseLeave(event: MouseEvent) {
        hovered = false
        emit(UiEvents.LEAVE, event)
    }

    override fun getMount(point: MountPoint): IntArray {
        return mount[point.index]
    }

    override fun render(arg: GuiGraphics, i: Int, j: Int, f: Float) {
        if (_width != lastWidth || _height != lastHeight) {
            computeMount()
        }
    }

    override fun computeMount() {
        val w2 = _width / 2
        val h2 = _height / 2

        mount[MountPoint.MOUNT_1_FRONT.index] = intArrayOf(0, 0)
        mount[MountPoint.MOUNT_2_FRONT.index] = intArrayOf(0, h2)
        mount[MountPoint.MOUNT_3_FRONT.index] = intArrayOf(0, _height)

        mount[MountPoint.MOUNT_1_MIDDLE.index] = intArrayOf(w2, 0)
        mount[MountPoint.MOUNT_2_MIDDLE.index] = intArrayOf(w2, h2)
        mount[MountPoint.MOUNT_3_MIDDLE.index] = intArrayOf(w2, _height)

        mount[MountPoint.MOUNT_1_BACK.index] = intArrayOf(_width, 0)
        mount[MountPoint.MOUNT_2_BACK.index] = intArrayOf(_width, h2)
        mount[MountPoint.MOUNT_3_BACK.index] = intArrayOf(_width, _height)

        lastWidth = _width
        lastHeight = _height
    }
}