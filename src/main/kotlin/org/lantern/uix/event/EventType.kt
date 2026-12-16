package org.lantern.uix.event

/**
 * 一种组件事件：[name] 是界面脚本 `on` 用的名字，[E] 是处理器收到的载荷。
 * 每种事件全局只有一个实例、按身份比较；基础事件在 [UiEvents]，控件自己的扩展事件写在该控件类的 companion 里。
 */
class EventType<E : Any>(val name: String) {
    override fun toString(): String = name
}

/** 处理器可以拦下的事件：被 consume 后不再调用后面的处理器，也不执行组件或原版的默认行为。 */
interface Consumable {
    val consumed: Boolean

    fun consume()
}
