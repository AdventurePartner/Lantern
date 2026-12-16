package org.lantern.uix.renderer

import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.world.inventory.AbstractContainerMenu
import org.lantern.internal.storage.OverlayMatch
import org.lantern.uix.layout.LayoutCache
import org.lantern.uix.layout.LayoutRect
import org.lantern.uix.layout.Overflow
import org.lantern.uix.layout.WidgetGeometry
import org.lantern.uix.style.Display
import org.lantern.uix.style.StyleProperty
import org.lantern.uix.widget.IWidget
import org.lantern.uix.widget.panel.PanelWidgetImpl
import org.lantern.uix.widget.slot.SlotWidgetImpl
import java.util.WeakHashMap

/**
 * 槽位重定位：容器界面 overlay 中的 slot 节点是"位置声明"——
 * 把 source 指向的原版槽位（`slot_N` 是菜单第 N 格，`hotbar_N` 等按玩家背包定位）
 * 移动到节点布局位置（容器锚定坐标系，支持嵌套 panel 偏移累加）。
 * 原版的渲染、点击命中、拖拽、shift 快移、tooltip 全部实时读取 Slot.x/y，移动后原位逻辑自动跟随。
 * 命中的 overlay 写了 `hide-vanilla-slots` 时，没被声明的槽位（含玩家背包）全部移出屏幕。
 *
 * 每帧幂等应用：先把已触碰 menu 的全部槽位恢复原始坐标，再按声明写入——
 * 配置热更新（坐标变更/节点删除）在下一帧即时生效；[resetAll] 供配置整体重载时调用。
 */
object SlotLayoutManager {

    private const val HIDDEN = -9999

    /** 原版槽位的物品格：从 Slot.x/y 起 16×16 */
    private const val ITEM_SIZE = 16

    // menu -> 原始 x/y（首次触碰时快照；WeakHashMap 随 menu 实例回收）
    private val originals = WeakHashMap<AbstractContainerMenu, IntArray>()

    fun apply(
        container: AbstractContainerScreen<*>,
        panel: ContainerPanelBridge?,
        matches: List<OverlayMatch>
    ) {
        if (panel == null) return
        val hideUndeclared = matches.any { it.hideVanillaSlots }
        if (!hideUndeclared && matches.none { SlotWidgetImpl.containsSlot(it.rootWidget) }) return
        val menu = container.menu

        restore(menu)
        if (hideUndeclared) {
            for (slot in menu.slots) {
                val bridge = slot as? SlotMutableBridge ?: continue
                bridge.`lantern$setSlotX`(HIDDEN)
                bridge.`lantern$setSlotY`(HIDDEN)
            }
        }

        for (match in matches) {
            if (!SlotWidgetImpl.containsSlot(match.rootWidget)) continue
            OverlayRenderer.layoutMatch(match, container, panel)
            walk(match.rootWidget, 0, 0, false, null) { widget, absX, absY, hidden ->
                val bridge = widget.resolve(menu) as? SlotMutableBridge ?: return@walk
                if (!hidden && !Display.isHidden(widget)) {
                    bridge.`lantern$setSlotX`(absX - panel.`lantern$getLeftPos`())
                    bridge.`lantern$setSlotY`(absY - panel.`lantern$getTopPos`())
                } else {
                    bridge.`lantern$setSlotX`(HIDDEN)
                    bridge.`lantern$setSlotY`(HIDDEN)
                }
            }
        }
    }

    /** 恢复所有已触碰 menu 的原始槽位坐标（配置整体重载时调用，防止旧声明残留）。 */
    fun resetAll() {
        for ((menu, _) in originals) restore(menu)
        originals.clear()
    }

    /** 恢复单个 menu 的原始坐标；首次触碰时快照原始值。 */
    private fun restore(menu: AbstractContainerMenu) {
        val snapshot = originals.getOrPut(menu) {
            IntArray(menu.slots.size * 2).also { arr ->
                menu.slots.forEachIndexed { i, slot ->
                    arr[i * 2] = slot.x
                    arr[i * 2 + 1] = slot.y
                }
            }
        }
        menu.slots.forEachIndexed { i, slot ->
            val bridge = slot as? SlotMutableBridge ?: return@forEachIndexed
            bridge.`lantern$setSlotX`(snapshot[i * 2])
            bridge.`lantern$setSlotY`(snapshot[i * 2 + 1])
        }
    }

    /**
     * 递归累加布局坐标：根 rect 为绝对屏幕坐标（容器锚定时已含 leftPos/topPos），
     * 子组件 rect 为父容器局部坐标（与 EventDispatcher 命中测试同一坐标系约定，已扣掉滚动偏移）。
     * [ancestorNone]：祖先里有 `display: none`，整棵子树都不画，槽位跟着藏起来。
     * [clip]：祖先裁切容器（overflow: hidden / auto / scroll）可见区域的交集（绝对坐标）。原版槽位不受裁切，
     * 物品格没有整个落在里面（滚出去了）就藏起来。
     * [visit] 的最后一个参数为 true 表示槽位该藏起来。
     */
    private fun walk(
        widget: IWidget,
        accX: Int,
        accY: Int,
        ancestorNone: Boolean,
        clip: LayoutRect?,
        visit: (SlotWidgetImpl, Int, Int, Boolean) -> Unit
    ) {
        val rect = LayoutCache.findRect(widget)
        val x = accX + (rect?.x ?: widget.style.getInt(StyleProperty.X))
        val y = accY + (rect?.y ?: widget.style.getInt(StyleProperty.Y))
        if (widget is SlotWidgetImpl) {
            val clipped = clip != null && !(x >= clip.x && y >= clip.y &&
                x + ITEM_SIZE <= clip.x + clip.width && y + ITEM_SIZE <= clip.y + clip.height)
            visit(widget, x, y, ancestorNone || clipped)
        }
        if (widget is PanelWidgetImpl) {
            val none = ancestorNone || Display.isNone(widget)
            val box = WidgetGeometry.box(widget)
            val childClip = if (Overflow.clips(widget)) intersect(clip, LayoutRect(x, y, box.width, box.height)) else clip
            for (child in widget.children) walk(child, x, y, none, childClip, visit)
        }
    }

    private fun intersect(a: LayoutRect?, b: LayoutRect): LayoutRect {
        if (a == null) return b
        val left = maxOf(a.x, b.x)
        val top = maxOf(a.y, b.y)
        val right = minOf(a.x + a.width, b.x + b.width)
        val bottom = minOf(a.y + a.height, b.y + b.height)
        return LayoutRect(left, top, (right - left).coerceAtLeast(0), (bottom - top).coerceAtLeast(0))
    }
}
