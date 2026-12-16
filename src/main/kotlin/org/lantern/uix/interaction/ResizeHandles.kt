package org.lantern.uix.interaction

import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphics
import org.lantern.uix.enums.ResizeMode
import org.lantern.uix.layout.Edges
import org.lantern.uix.layout.LayoutCache
import org.lantern.uix.layout.LayoutOverrides
import org.lantern.uix.layout.LayoutRect
import org.lantern.uix.layout.LayoutResult
import org.lantern.uix.layout.Scrolling
import org.lantern.uix.layout.WidgetGeometry
import org.lantern.uix.renderer.UixRenderContext
import org.lantern.uix.style.Display
import org.lantern.uix.style.StyleProperty
import org.lantern.uix.util.ColorUtil
import org.lantern.uix.widget.IWidget
import org.lantern.uix.widget.panel.PanelWidgetImpl
import kotlin.math.roundToInt

/**
 * 样式 `resize` 的内置拖拽调整大小：组件右下角画把手，按住拖动改宽高（写进 [LayoutOverrides]），
 * flex 容器随之重排——文字按新宽度折行，后面的兄弟组件被挤开。尺寸受 min/max 宽高约束，不超出屏幕。
 *
 * 把手要跟着鼠标走：居中锚定或 justify 居中的组件，尺寸每变 1 右下角只挪 0.5，
 * 所以按下时先试排一次（尺寸 +[PROBE_STEP]）量出右下角实际移动的比例，拖动位移按这个比例放大。
 * 右侧/底部锚定的组件右下角不随尺寸移动，只能按 1:1 改尺寸，把手不会跟手。
 */
object ResizeHandles {

    const val GRIP_SIZE = 6
    private const val MIN_SIZE = 12
    private const val PROBE_STEP = 16
    private const val DEFAULT_COLOR = 0x80FFFFFF.toInt()

    class Drag internal constructor(
        val widget: IWidget,
        internal val mode: ResizeMode,
        internal val startMouseX: Int,
        internal val startMouseY: Int,
        internal val startWidth: Int,
        internal val startHeight: Int,
        internal val gainX: Float,
        internal val gainY: Float,
        internal val widthRange: IntRange,
        internal val heightRange: IntRange
    )

    /** 正在拖的组件，把手保持高亮。 */
    private var active: IWidget? = null

    /** [box] 是组件区域，([x], [y]) 与它同一坐标系（父容器坐标）。 */
    fun gripContains(box: LayoutRect, x: Int, y: Int): Boolean =
        x in box.x + box.width - GRIP_SIZE until box.x + box.width &&
            y in box.y + box.height - GRIP_SIZE until box.y + box.height

    /**
     * 按下点在 [widget] 的把手上就开始拖拽。[box]/[localX]/[localY] 是父容器坐标，
     * [mouseX]/[mouseY] 是屏幕坐标（拖动时按它算位移）。
     */
    internal fun begin(widget: IWidget, box: LayoutRect, localX: Int, localY: Int, mouseX: Int, mouseY: Int): Drag? {
        val mode = ResizeMode.of(widget.style)
        if (mode == ResizeMode.NONE || Display.isHidden(widget)) return null
        if (box.width < GRIP_SIZE || box.height < GRIP_SIZE || !gripContains(box, localX, localY)) return null

        val (gainX, gainY) = probeGain(widget, box)
        val (baseW, baseH) = percentBase(widget)
        val window = Minecraft.getInstance().window
        active = widget
        return Drag(
            widget = widget,
            mode = mode,
            startMouseX = mouseX,
            startMouseY = mouseY,
            startWidth = box.width,
            startHeight = box.height,
            gainX = gainX,
            gainY = gainY,
            widthRange = range(widget, StyleProperty.MIN_WIDTH, StyleProperty.MAX_WIDTH, baseW, window.guiScaledWidth),
            heightRange = range(widget, StyleProperty.MIN_HEIGHT, StyleProperty.MAX_HEIGHT, baseH, window.guiScaledHeight)
        )
    }

    internal fun drag(drag: Drag, mouseX: Int, mouseY: Int) {
        val widget = drag.widget
        val width = if (drag.mode.horizontal) {
            (drag.startWidth + (mouseX - drag.startMouseX) * drag.gainX).roundToInt().coerceIn(drag.widthRange)
        } else {
            LayoutOverrides.width(widget)
        }
        val height = if (drag.mode.vertical) {
            (drag.startHeight + (mouseY - drag.startMouseY) * drag.gainY).roundToInt().coerceIn(drag.heightRange)
        } else {
            LayoutOverrides.height(widget)
        }
        if (width == LayoutOverrides.width(widget) && height == LayoutOverrides.height(widget)) return
        LayoutOverrides.setSize(widget, width, height)
    }

    internal fun end(drag: Drag) {
        if (active === drag.widget) active = null
    }

    /** 在组件绘制之后画把手（父容器坐标）；`resize-handle-color` 写全透明可隐藏，改用自己的贴图。 */
    fun renderGrip(widget: IWidget, graphics: GuiGraphics, mouseX: Int, mouseY: Int) {
        val style = widget.style
        if (ResizeMode.of(style) == ResizeMode.NONE || Display.isHidden(widget)) return
        if (!UixRenderContext.interactive) return
        val box = WidgetGeometry.box(widget)
        if (box.width < GRIP_SIZE || box.height < GRIP_SIZE) return
        val base = ColorUtil.parseColor(style.getString(StyleProperty.RESIZE_HANDLE_COLOR), DEFAULT_COLOR)
        if ((base ushr 24) == 0) return
        val color = if (active === widget || gripContains(box, mouseX, mouseY)) base or 0xFF000000.toInt() else base

        // 右下角三道斜纹
        val right = box.x + box.width
        val bottom = box.y + box.height
        for (diagonal in 1..5 step 2) {
            for (i in 0..diagonal) {
                val px = right - 1 - i
                val py = bottom - 1 - (diagonal - i)
                graphics.fill(px, py, px + 1, py + 1, color)
            }
        }
    }

    /** 组件右下角随尺寸变化移动的比例（试排一次比较），换算成拖动增益。 */
    private fun probeGain(widget: IWidget, box: LayoutRect): Pair<Float, Float> {
        val root = LayoutOverrides.rootOf(widget)
        val savedWidth = LayoutOverrides.width(widget)
        val savedHeight = LayoutOverrides.height(widget)
        LayoutOverrides.put(widget, box.width + PROBE_STEP, box.height + PROBE_STEP)
        val probe = try {
            LayoutCache.layoutDetached(root)
        } finally {
            LayoutOverrides.put(widget, savedWidth, savedHeight)
        }
        val probeRect = probe?.get(widget) ?: return 1f to 1f
        val movedX = absolute(probe, widget, horizontal = true) + probeRect.width -
            (WidgetGeometry.absoluteX(widget) + box.width)
        val movedY = absolute(probe, widget, horizontal = false) + probeRect.height -
            (WidgetGeometry.absoluteY(widget) + box.height)
        return gain(movedX) to gain(movedY)
    }

    private fun gain(moved: Int): Float {
        val ratio = moved.toFloat() / PROBE_STEP
        return if (ratio > 0.25f) 1f / ratio else 1f
    }

    /** 试排结果里的绝对位置；与 [WidgetGeometry.absoluteX] 一样扣掉各层滚动容器的偏移，两边才能相减。 */
    private fun absolute(result: LayoutResult, widget: IWidget, horizontal: Boolean): Int {
        var sum = 0
        var current: IWidget? = widget
        while (current != null) {
            val rect = result.get(current)
            val parent = current.parent as? PanelWidgetImpl
            sum += if (horizontal) {
                (rect?.x ?: current.style.getInt(StyleProperty.X)) - (parent?.let(Scrolling::offsetX) ?: 0)
            } else {
                (rect?.y ?: current.style.getInt(StyleProperty.Y)) - (parent?.let(Scrolling::offsetY) ?: 0)
            }
            current = current.parent as? IWidget
        }
        return sum
    }

    /** min/max 百分比的基准：父容器内容区，根节点取布局时的可用尺寸。 */
    private fun percentBase(widget: IWidget): Pair<Int?, Int?> {
        val parent = widget.parent as? IWidget
        if (parent == null) {
            val available = LayoutCache.availableSize(widget)
            return available?.first to available?.second
        }
        val rect = LayoutCache.findRect(parent) ?: return null to null
        val padding = Edges.parsePadding(parent.style)
        return (rect.width - padding.horizontal) to (rect.height - padding.vertical)
    }

    private fun range(widget: IWidget, minProperty: StyleProperty, maxProperty: StyleProperty, base: Int?, screen: Int): IntRange {
        val min = maxOf(MIN_SIZE, widget.style.getLength(minProperty, base) ?: 0)
        val max = maxOf(min, minOf(widget.style.getLength(maxProperty, base) ?: screen, screen))
        return min..max
    }
}
