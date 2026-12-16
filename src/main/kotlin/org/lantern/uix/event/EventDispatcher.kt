package org.lantern.uix.event

import org.lantern.uix.IComponent
import org.lantern.uix.interaction.ResizeHandles
import org.lantern.uix.interaction.Scrollbars
import org.lantern.uix.layout.LayoutRect
import org.lantern.uix.layout.Overflow
import org.lantern.uix.layout.WidgetGeometry
import org.lantern.uix.style.Display
import org.lantern.uix.style.StyleProperty
import org.lantern.uix.widget.IWidget
import org.lantern.uix.widget.panel.PanelWidgetImpl
import org.lantern.uix.widget.slot.HotbarSelectionWidgetImpl
import org.lwjgl.glfw.GLFW
import java.util.Collections
import java.util.IdentityHashMap

/**
 * 鼠标命中：区域与渲染器一致（[WidgetGeometry.box]），不可见容器的子组件不画也不参与命中；
 * 兄弟组件按列表顺序绘制、后画的盖在上面，所以点击与查找从最后一个子组件开始。
 * 按下后被组件捕获的鼠标（拖动、resize 把手、滚动条）只有一份，全局共用。
 *
 * 点击、双击、滚轮由深到浅送达（[bubble]）：没被消费就继续交给下面重叠的兄弟组件、再交给父组件，
 * 每一层的坐标相对该层组件，[MouseEvent.target] 始终是最初命中的组件。
 */
object EventDispatcher {

    /** 悬停中的组件 → 上次发 enter / move 时的屏幕坐标（[pack]），坐标变了才发 move */
    private val hoveredComponents = IdentityHashMap<IComponent, Long>()

    // Reusable scratch set, swapped each frame to avoid per-frame allocation
    private val scratchSet: MutableSet<IComponent> =
        Collections.newSetFromMap(IdentityHashMap())

    /** 一次分发最初命中的组件：第一次送达时记下，之后冒泡到的组件沿用它 */
    private class Origin {
        var target: IComponent? = null
    }

    /**
     * 分发点击并返回是否命中了可见控件且事件被消费。
     * overlay 依据该返回值决定是否拦截原版界面的鼠标事件。
     */
    fun dispatchClick(root: IComponent, mouseX: Int, mouseY: Int, button: Int = 0): Boolean =
        bubble(root, mouseX, mouseY, Origin()) { component, x, y, target ->
            MouseEvent(x, y, button, target = target).also { component.dispatchClick(it) }
        }

    /** 滚轮（屏幕坐标），冒泡同点击；返回是否被消费（调用方据此拦下原版的滚动）。 */
    fun wheel(root: IComponent, mouseX: Int, mouseY: Int, scrollX: Double, scrollY: Double): Boolean =
        bubble(root, mouseX, mouseY, Origin()) { component, x, y, target ->
            MouseEvent(x, y, target = target, scrollX = scrollX, scrollY = scrollY).also { component.dispatchWheel(it) }
        }

    /**
     * 子组件优先（上层优先），命中的组件经 [deliver] 收到事件（组件本地坐标 + 最初命中的组件），
     * 没被消费就往下、往外继续。返回是否有组件消费了事件。
     */
    private fun bubble(
        component: IComponent,
        localX: Int,
        localY: Int,
        origin: Origin,
        deliver: (IComponent, Int, Int, IComponent) -> MouseEvent
    ): Boolean {
        if (isClippedOut(component, localX, localY) || !isVisible(component)) return false
        val rect = findRect(component)
        val cx = rect?.x ?: styleX(component)
        val cy = rect?.y ?: styleY(component)

        for (child in childrenTopFirst(component)) {
            if (bubble(child, localX - cx, localY - cy, origin, deliver)) return true
        }

        if (rect == null || !contains(rect, localX, localY)) return false
        val target = origin.target ?: component.also { origin.target = it }
        return deliver(component, localX - rect.x, localY - rect.y, target).consumed
    }

    /**
     * 鼠标下方第一个满足 [filter] 的可见组件（子组件优先、上层优先），坐标换算与裁切规则同点击分发。
     */
    fun findDeepest(root: IComponent, mouseX: Int, mouseY: Int, filter: (IComponent) -> Boolean): IComponent? {
        if (isClippedOut(root, mouseX, mouseY) || !isVisible(root)) return null
        val rect = findRect(root)
        val cx = rect?.x ?: styleX(root)
        val cy = rect?.y ?: styleY(root)
        for (child in root.getChildren().asReversed()) {
            findDeepest(child, mouseX - cx, mouseY - cy, filter)?.let { return it }
        }
        if (!filter(root) || rect == null) return null
        return root.takeIf { contains(rect, mouseX, mouseY) }
    }

    // region 按下 / 拖动 / 松开

    private class Capture(
        val widget: IWidget,
        val button: Int,
        var lastX: Int,
        var lastY: Int,
        val resize: ResizeHandles.Drag? = null,
        val scrollbar: Scrollbars.Drag? = null
    )

    private var capture: Capture? = null

    /** 上一次按下最初命中的组件，判断双击用 */
    private class Press(val target: IComponent, val button: Int, val time: Long)

    private var lastPress: Press? = null

    /** 与原版容器界面的双击间隔一致 */
    private const val DOUBLE_CLICK_MS = 250L

    /**
     * 按下（屏幕坐标）：命中顺序同点击（子组件优先、上层优先），每个组件先判断自己右下角的 resize 把手、再判断滚动条
     * （两者都画在子组件之上）。把手、滚动条或 onPointerDown 处理器消费了事件就捕获鼠标，之后的拖动与松开都发给它；
     * 没被把手或滚动条接走时照常分发 click（按钮、输入框沿用按下即触发）。
     * 与上一次按下命中同一个组件、同一个键且间隔不超过 [DOUBLE_CLICK_MS] 时，再沿同样的路径分发 dblclick。
     * 返回是否有组件消费了事件。
     */
    fun pointerDown(root: IComponent, mouseX: Int, mouseY: Int, button: Int = 0): Boolean {
        cancelCapture()
        val origin = Origin()
        val consumed = pointerDownRecursive(root, mouseX, mouseY, mouseX, mouseY, button, origin)
        val target = origin.target
        if (target == null) {
            lastPress = null
            return consumed
        }
        val now = System.currentTimeMillis()
        val previous = lastPress
        if (previous == null || previous.target !== target || previous.button != button || now - previous.time > DOUBLE_CLICK_MS) {
            lastPress = Press(target, button, now)
            return consumed
        }
        // 第三次按下不再算双击
        lastPress = null
        val double = bubble(root, mouseX, mouseY, Origin()) { component, x, y, hit ->
            MouseEvent(x, y, button, target = hit).also { component.dispatchDoubleClick(it) }
        }
        return consumed || double
    }

    private fun pointerDownRecursive(
        component: IComponent,
        localX: Int,
        localY: Int,
        mouseX: Int,
        mouseY: Int,
        button: Int,
        origin: Origin
    ): Boolean {
        if (isClippedOut(component, localX, localY) || !isVisible(component)) return false
        val rect = findRect(component)
        if (button == 0 && component is IWidget && rect != null) {
            ResizeHandles.begin(component, rect, localX, localY, mouseX, mouseY)?.let { drag ->
                capture = Capture(component, button, mouseX, mouseY, resize = drag)
                return true
            }
            if (component is PanelWidgetImpl && Overflow.scrolls(component)) {
                Scrollbars.begin(component, rect, localX, localY, mouseX, mouseY)?.let { drag ->
                    capture = Capture(component, button, mouseX, mouseY, scrollbar = drag)
                    return true
                }
            }
        }
        val cx = rect?.x ?: styleX(component)
        val cy = rect?.y ?: styleY(component)

        for (child in childrenTopFirst(component)) {
            if (pointerDownRecursive(child, localX - cx, localY - cy, mouseX, mouseY, button, origin)) {
                return true
            }
        }

        if (rect == null || !contains(rect, localX, localY)) return false
        val target = origin.target ?: component.also { origin.target = it }
        val down = MouseEvent(localX - rect.x, localY - rect.y, button, target = target)
        component.dispatchPointerDown(down)
        if (down.consumed && component is IWidget) capture = Capture(component, button, mouseX, mouseY)
        val click = MouseEvent(localX - rect.x, localY - rect.y, button, target = target)
        component.dispatchClick(click)
        return down.consumed || click.consumed
    }

    /**
     * 每帧由渲染入口调用（屏幕坐标）：捕获中且鼠标动了就发拖动。
     * 按键其实已经松开（比如在窗口外松手、松开事件没送到）时按松开处理。
     */
    fun pointerFrame(mouseX: Int, mouseY: Int) {
        val current = capture ?: return
        if (!isButtonDown(current.button)) {
            pointerUp(mouseX, mouseY, current.button)
            return
        }
        if (mouseX == current.lastX && mouseY == current.lastY) return
        val deltaX = mouseX - current.lastX
        val deltaY = mouseY - current.lastY
        current.lastX = mouseX
        current.lastY = mouseY

        val drag = current.resize
        if (drag != null) {
            ResizeHandles.drag(drag, mouseX, mouseY)
            return
        }
        val scrollbar = current.scrollbar
        if (scrollbar != null) {
            Scrollbars.drag(scrollbar, mouseX, mouseY)
            return
        }
        current.widget.dispatchPointerDrag(localEvent(current.widget, mouseX, mouseY, current.button, deltaX, deltaY))
    }

    /** 松开：只发给捕获鼠标的组件。返回是否有捕获（调用方据此拦下原版的松开处理）。 */
    fun pointerUp(mouseX: Int, mouseY: Int, button: Int): Boolean {
        val current = capture ?: return false
        if (button != current.button) return false
        capture = null
        val drag = current.resize
        val scrollbar = current.scrollbar
        when {
            drag != null -> ResizeHandles.end(drag)
            scrollbar != null -> Scrollbars.end(scrollbar)
            else -> current.widget.dispatchPointerUp(localEvent(current.widget, mouseX, mouseY, button, 0, 0))
        }
        return true
    }

    /** 界面关闭、断线、重新下发界面时结束捕获，按最后的位置补发 pointerup。 */
    fun cancelCapture() {
        val current = capture ?: return
        pointerUp(current.lastX, current.lastY, current.button)
    }

    /**
     * [subtree] 被移出组件树（扩展代码删组件）：捕获在它里面就结束捕获，悬停表里的成员直接丢掉、不补发 leave，
     * 免得已经不在树上的组件还收到拖动与离开事件。
     */
    fun forget(subtree: IWidget) {
        capture?.let { if (isWithin(it.widget, subtree)) cancelCapture() }
        hoveredComponents.keys.removeIf { it is IWidget && isWithin(it, subtree) }
        lastPress?.let { if (it.target is IWidget && isWithin(it.target, subtree)) lastPress = null }
    }

    private fun isWithin(widget: IWidget, ancestor: IWidget): Boolean {
        var current: IWidget? = widget
        while (current != null) {
            if (current === ancestor) return true
            current = current.parent as? IWidget
        }
        return false
    }

    /**
     * 上层（后画的）子组件在前。分发途中处理器可能增删兄弟组件（界面脚本），按快照遍历，
     * 改动从下一次分发起生效。
     */
    private fun childrenTopFirst(component: IComponent): List<IComponent> = component.getChildren().toList().asReversed()

    private fun localEvent(widget: IWidget, mouseX: Int, mouseY: Int, button: Int, deltaX: Int, deltaY: Int): MouseEvent =
        MouseEvent(
            mouseX - WidgetGeometry.absoluteX(widget),
            mouseY - WidgetGeometry.absoluteY(widget),
            button,
            deltaX = deltaX,
            deltaY = deltaY,
            target = widget
        )

    /** 读窗口当前的按键状态：有界面打开时原版不更新 MouseHandler 的按下标记，不能用它判断。 */
    private fun isButtonDown(button: Int): Boolean {
        val window = GLFW.glfwGetCurrentContext()
        if (window == 0L) return true
        return GLFW.glfwGetMouseButton(window, button) == GLFW.GLFW_PRESS
    }

    // endregion

    // region 悬停

    fun updateHover(root: IComponent, mouseX: Int, mouseY: Int) = updateHover(listOf(root), mouseX, mouseY)

    /**
     * 同一帧的多个根节点（多个 overlay、多个 HUD）一起算，逐个调用时会互相触发 leave。
     * 鼠标下的每个组件（含祖先）各自收到 enter / leave；仍在悬停中且鼠标动了的收到 move。坐标都相对组件。
     */
    fun updateHover(roots: List<IComponent>, mouseX: Int, mouseY: Int) {
        scratchSet.clear()
        roots.forEach { collectHovered(it, mouseX, mouseY, scratchSet) }

        // 先结算再分发：enter / leave / move 处理器里可能删组件（[forget] 会改悬停表）
        val position = pack(mouseX, mouseY)
        val left = hoveredComponents.keys.filter { it !in scratchSet }
        left.forEach { hoveredComponents.remove(it) }
        val entered = ArrayList<IComponent>()
        val moved = ArrayList<IComponent>()
        for (component in scratchSet) {
            when (hoveredComponents.put(component, position)) {
                null -> entered.add(component)
                position -> {}
                else -> moved.add(component)
            }
        }

        left.forEach { it.dispatchMouseLeave(hoverEvent(it, mouseX, mouseY)) }
        entered.forEach { it.dispatchMouseEnter(hoverEvent(it, mouseX, mouseY)) }
        moved.forEach { it.dispatchMouseMove(hoverEvent(it, mouseX, mouseY)) }
    }

    private fun hoverEvent(component: IComponent, mouseX: Int, mouseY: Int): MouseEvent {
        val widget = component as? IWidget ?: return MouseEvent(mouseX, mouseY, target = component)
        return MouseEvent(mouseX - WidgetGeometry.absoluteX(widget), mouseY - WidgetGeometry.absoluteY(widget), target = widget)
    }

    private fun pack(x: Int, y: Int): Long = (x.toLong() shl 32) or (y.toLong() and 0xFFFFFFFFL)

    private fun collectHovered(
        component: IComponent,
        mouseX: Int,
        mouseY: Int,
        result: MutableSet<IComponent>
    ) {
        if (isClippedOut(component, mouseX, mouseY) || !isVisible(component)) return
        val rect = findRect(component)
        val cx = rect?.x ?: styleX(component)
        val cy = rect?.y ?: styleY(component)

        // Check children with local coordinates
        for (child in component.getChildren()) {
            collectHovered(child, mouseX - cx, mouseY - cy, result)
        }

        // Hit test on current component
        if (rect != null && contains(rect, mouseX, mouseY)) {
            result.add(component)
        }
    }

    // endregion

    /**
     * 组件区域，也是子组件的坐标原点；hotbar-selection 画在选中槽位上而不在自己的区域里，不参与命中。
     * 宽或高为 0 的区域由 [contains] 判为不命中，但原点仍要用它（比如子组件全是 absolute 的 flex 容器）。
     */
    private fun findRect(component: IComponent): LayoutRect? {
        if (component !is IWidget || component is HotbarSelectionWidgetImpl) return null
        return WidgetGeometry.box(component)
    }

    private fun contains(rect: LayoutRect, mouseX: Int, mouseY: Int): Boolean =
        mouseX in rect.x until rect.x + rect.width && mouseY in rect.y until rect.y + rect.height

    /** 鼠标落在裁切组件（overflow: hidden / auto / scroll）的区域外：它和子组件都已被裁掉，不参与命中。 */
    private fun isClippedOut(component: IComponent, mouseX: Int, mouseY: Int): Boolean =
        component is IWidget && Overflow.clips(component) && !Overflow.contains(component, mouseX, mouseY)

    // 未参与布局的容器在 PanelRenderer 里按 style 的 x/y 平移子组件，命中换算要与之一致
    private fun styleX(component: IComponent): Int =
        (component as? IWidget)?.style?.getInt(StyleProperty.X) ?: 0

    private fun styleY(component: IComponent): Int =
        (component as? IWidget)?.style?.getInt(StyleProperty.Y) ?: 0

    private fun isVisible(component: IComponent): Boolean =
        component !is IWidget || !Display.isHidden(component)
}
