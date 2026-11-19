package org.lantern.uix.event

import org.lantern.uix.IComponent
import org.lantern.uix.interaction.ResizeHandles
import org.lantern.uix.layout.LayoutRect
import org.lantern.uix.layout.Overflow
import org.lantern.uix.layout.WidgetGeometry
import org.lantern.uix.style.Display
import org.lantern.uix.style.StyleProperty
import org.lantern.uix.widget.IWidget
import org.lantern.uix.widget.slot.HotbarSelectionWidgetImpl
import org.lwjgl.glfw.GLFW
import java.util.Collections

/**
 * 鼠标命中：区域与渲染器一致（[WidgetGeometry.box]），不可见容器的子组件不画也不参与命中；
 * 兄弟组件按列表顺序绘制、后画的盖在上面，所以点击与查找从最后一个子组件开始。
 * 按下后被组件捕获的鼠标（拖动、resize 把手）只有一份，全局共用。
 */
object EventDispatcher {

    private val hoveredComponents: MutableSet<IComponent> =
        Collections.newSetFromMap(java.util.IdentityHashMap())

    // Reusable scratch set, swapped each frame to avoid per-frame allocation
    private val scratchSet: MutableSet<IComponent> =
        Collections.newSetFromMap(java.util.IdentityHashMap())

    /**
     * 分发点击并返回是否命中了可见控件且事件被消费。
     * overlay 依据该返回值决定是否拦截原版界面的鼠标事件。
     */
    fun dispatchClick(root: IComponent, mouseX: Int, mouseY: Int, button: Int = 0): Boolean =
        dispatchClickRecursive(root, mouseX, mouseY, button)

    private fun dispatchClickRecursive(
        component: IComponent,
        mouseX: Int,
        mouseY: Int,
        button: Int
    ): Boolean {
        if (isClippedOut(component, mouseX, mouseY) || !isVisible(component)) return false
        val rect = findRect(component)
        val cx = rect?.x ?: styleX(component)
        val cy = rect?.y ?: styleY(component)

        // Children first (depth-first, topmost child first)
        for (child in childrenTopFirst(component)) {
            if (dispatchClickRecursive(child, mouseX - cx, mouseY - cy, button)) {
                return true
            }
        }

        // Hit test on current component
        if (rect == null || !contains(rect, mouseX, mouseY)) return false
        val event = MouseEvent(mouseX - rect.x, mouseY - rect.y, button)
        component.dispatchClick(event)
        return event.consumed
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
        val resize: ResizeHandles.Drag?
    )

    private var capture: Capture? = null

    /**
     * 按下（屏幕坐标）：命中顺序同点击（子组件优先、上层优先），每个组件先判断自己右下角的 resize 把手（把手画在子组件之上）。
     * 把手或 onPointerDown 处理器消费了事件就捕获鼠标，之后的拖动与松开都发给它；
     * 没被把手接走时照常分发 onClick（按钮、输入框沿用按下即触发）。返回是否有组件消费了事件。
     */
    fun pointerDown(root: IComponent, mouseX: Int, mouseY: Int, button: Int = 0): Boolean {
        cancelCapture()
        return pointerDownRecursive(root, mouseX, mouseY, mouseX, mouseY, button)
    }

    private fun pointerDownRecursive(
        component: IComponent,
        localX: Int,
        localY: Int,
        mouseX: Int,
        mouseY: Int,
        button: Int
    ): Boolean {
        if (isClippedOut(component, localX, localY) || !isVisible(component)) return false
        val rect = findRect(component)
        if (button == 0 && component is IWidget && rect != null) {
            ResizeHandles.begin(component, rect, localX, localY, mouseX, mouseY)?.let { drag ->
                capture = Capture(component, button, mouseX, mouseY, drag)
                return true
            }
        }
        val cx = rect?.x ?: styleX(component)
        val cy = rect?.y ?: styleY(component)

        for (child in childrenTopFirst(component)) {
            if (pointerDownRecursive(child, localX - cx, localY - cy, mouseX, mouseY, button)) {
                return true
            }
        }

        if (rect == null || !contains(rect, localX, localY)) return false
        val down = MouseEvent(localX - rect.x, localY - rect.y, button)
        if (component is IWidget) {
            component.dispatchPointerDown(down)
            if (down.consumed) capture = Capture(component, button, mouseX, mouseY, null)
        }
        val click = MouseEvent(localX - rect.x, localY - rect.y, button)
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
        current.widget.dispatchPointerDrag(localEvent(current.widget, mouseX, mouseY, current.button, deltaX, deltaY))
    }

    /** 松开：只发给捕获鼠标的组件。返回是否有捕获（调用方据此拦下原版的松开处理）。 */
    fun pointerUp(mouseX: Int, mouseY: Int, button: Int): Boolean {
        val current = capture ?: return false
        if (button != current.button) return false
        capture = null
        val drag = current.resize
        if (drag != null) {
            ResizeHandles.end(drag)
        } else {
            current.widget.dispatchPointerUp(localEvent(current.widget, mouseX, mouseY, button, 0, 0))
        }
        return true
    }

    /** 界面关闭、断线、重新下发界面时结束捕获，按最后的位置补发 onPointerUp。 */
    fun cancelCapture() {
        val current = capture ?: return
        pointerUp(current.lastX, current.lastY, current.button)
    }

    /**
     * [subtree] 被移出组件树（扩展代码删组件）：捕获在它里面就结束捕获，悬停集合里的成员直接丢掉、不补发 leave，
     * 免得已经不在树上的组件还收到拖动与离开事件。
     */
    fun forget(subtree: IWidget) {
        capture?.let { if (isWithin(it.widget, subtree)) cancelCapture() }
        hoveredComponents.removeIf { it is IWidget && isWithin(it, subtree) }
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
            deltaY = deltaY
        )

    /** 读窗口当前的按键状态：有界面打开时原版不更新 MouseHandler 的按下标记，不能用它判断。 */
    private fun isButtonDown(button: Int): Boolean {
        val window = GLFW.glfwGetCurrentContext()
        if (window == 0L) return true
        return GLFW.glfwGetMouseButton(window, button) == GLFW.GLFW_PRESS
    }

    // endregion

    fun updateHover(root: IComponent, mouseX: Int, mouseY: Int) = updateHover(listOf(root), mouseX, mouseY)

    /** 同一帧的多个根节点（多个 overlay、多个 HUD）一起算，逐个调用时会互相触发 leave。 */
    fun updateHover(roots: List<IComponent>, mouseX: Int, mouseY: Int) {
        scratchSet.clear()
        roots.forEach { collectHovered(it, mouseX, mouseY, scratchSet) }

        // Components that were hovered but no longer are -> leave
        // 先结算再分发：enter/leave 处理器里可能删组件（[forget] 会改悬停集合）
        val left = hoveredComponents.filter { it !in scratchSet }
        left.forEach { hoveredComponents.remove(it) }
        val entered = scratchSet.filter { it !in hoveredComponents }
        hoveredComponents.addAll(entered)

        left.forEach { it.dispatchMouseLeave(MouseEvent(mouseX, mouseY)) }
        // Components that are now hovered but weren't before -> enter
        entered.forEach { it.dispatchMouseEnter(MouseEvent(mouseX, mouseY)) }
    }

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

    /** 鼠标落在 overflow: hidden 组件的区域外：它和子组件都已被裁掉，不参与命中。 */
    private fun isClippedOut(component: IComponent, mouseX: Int, mouseY: Int): Boolean =
        component is IWidget && Overflow.isHidden(component) && !Overflow.contains(component, mouseX, mouseY)

    // 未参与布局的容器在 PanelRenderer 里按 style 的 x/y 平移子组件，命中换算要与之一致
    private fun styleX(component: IComponent): Int =
        (component as? IWidget)?.style?.getInt(StyleProperty.X) ?: 0

    private fun styleY(component: IComponent): Int =
        (component as? IWidget)?.style?.getInt(StyleProperty.Y) ?: 0

    private fun isVisible(component: IComponent): Boolean =
        component !is IWidget || !Display.isHidden(component)
}
