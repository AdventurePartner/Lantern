package org.lantern.uix.event

/** 所有组件都有的基础事件。控件在 [org.lantern.uix.IComponent.events] 里追加自己的扩展事件。 */
object UiEvents {

    /** 鼠标按下（不是松开）；没被 consume 时冒泡到下面重叠的组件与父组件 */
    val CLICK = EventType<MouseEvent>("click")

    /** 250 毫秒内在同一个组件上按两次同一个键，跟在第二次 click 之后，冒泡同 click */
    val DOUBLE_CLICK = EventType<MouseEvent>("dblclick")

    /** 按下，先于 click；consume 后组件捕获鼠标，之后的拖动与松开都发给它 */
    val POINTER_DOWN = EventType<MouseEvent>("pointerdown")

    /** 捕获鼠标期间每帧移动一次，带 deltaX / deltaY */
    val POINTER_DRAG = EventType<MouseEvent>("pointerdrag")

    /** 捕获鼠标后松开 */
    val POINTER_UP = EventType<MouseEvent>("pointerup")

    /** 鼠标移入；鼠标下的每个组件（含祖先）各收一次，不冒泡 */
    val ENTER = EventType<MouseEvent>("enter")

    /** 鼠标移出 */
    val LEAVE = EventType<MouseEvent>("leave")

    /** 鼠标停在组件上移动，每帧最多一次 */
    val MOVE = EventType<MouseEvent>("move")

    /** 滚轮，带 scrollX / scrollY；冒泡同 click，consume 后原版不滚动 */
    val WHEEL = EventType<MouseEvent>("wheel")

    val BASE: List<EventType<*>> = listOf(CLICK, DOUBLE_CLICK, POINTER_DOWN, POINTER_DRAG, POINTER_UP, ENTER, LEAVE, MOVE, WHEEL)
}
