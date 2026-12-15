package org.lantern.internal.storage

import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.inventory.InventoryScreen
import org.lantern.uix.canvas.GuiOptions
import org.lantern.uix.hud.VanillaHudElement
import org.lantern.uix.hud.VanillaHudPlacement
import org.lantern.uix.hud.VanillaHudVisibility
import org.lantern.uix.widget.IWidget
import java.util.EnumSet

enum class ScreenType { HUD, GUI, OVERLAY }

/**
 * HUD 的两个渲染层（与 overlay 的 index 语义一致，数值越大越靠前）：
 * - [BASE]：index < 0，画进原版 HUD 图层栈（相机覆盖层之上、准星/快捷栏/聊天之下），
 *   可见性跟随原版 HUD（界面打开时仍绘制），不接收点击/悬停——替代原版元素的配置放这里；
 * - [TOP]：index >= 0（默认），画在全部原版 HUD 之上，任何界面打开时隐藏；
 *   写了 `show-in-chat: true` 的在聊天栏打开时照常绘制，并能点击、拖拽。
 */
enum class HudLayer { BASE, TOP }

/**
 * z 轴语义（数值越大渲染越靠前/越晚画/越在上）：
 * - index < 0：背景层，画在容器物品/槽位之下（仅容器类界面有此锚点）；HUD 则为原版层；
 * - index >= 0：顶层，画在物品/tooltip 之上（默认 0，兼容旧配置）。
 */
data class UiScreenEntry(
    val rootWidget: IWidget,
    val type: ScreenType,
    val matchTitle: String? = null,
    val matchScreen: String? = null,
    val index: Int = 0,
    val cancelVanillaBg: Boolean = false,
    val hideVanilla: Set<VanillaHudElement> = emptySet(),
    val showInChat: Boolean = false,
    val cancelVanillaLabels: Boolean = false,
    val hideVanillaSlots: Boolean = false,
    /** 只对 gui 生效：背景遮罩、ESC 是否关闭 */
    val gui: GuiOptions = GuiOptions.DEFAULT
)

/**
 * 一条命中的 overlay 及其定位模式。
 * [containerAnchored] 为 true 时布局原点平移到容器面板左上角
 * （AbstractContainerScreen 的 leftPos/topPos），y 取负值即可放到面板上方。
 * [hideVanillaSlots] 为 true 时没被 slot 节点声明的原版槽位全部隐藏（[org.lantern.uix.renderer.SlotLayoutManager]）。
 */
data class OverlayMatch(
    val rootWidget: IWidget,
    val containerAnchored: Boolean,
    val index: Int = 0,
    val cancelVanillaBg: Boolean = false,
    val cancelVanillaLabels: Boolean = false,
    val hideVanillaSlots: Boolean = false
)

/**
 * Client-side store for all UI screens received from the server.
 * Key is the screen id defined in the config YAML.
 */
object UiScreenStorage {

    private val screens = mutableMapOf<String, UiScreenEntry>()

    // Pre-built cache by ScreenType, rebuilt on mutation
    private val byType = mutableMapOf<ScreenType, Map<String, IWidget>>()

    private var hudBase: List<IWidget> = emptyList()
    private var hudTop: List<IWidget> = emptyList()
    private var hudTopInChat: List<IWidget> = emptyList()

    private val loadedListeners = mutableListOf<() -> Unit>()

    fun put(
        id: String,
        rootWidget: IWidget,
        type: ScreenType,
        matchTitle: String? = null,
        matchScreen: String? = null,
        index: Int = 0,
        cancelVanillaBg: Boolean = false,
        hideVanilla: Set<VanillaHudElement> = emptySet(),
        showInChat: Boolean = false,
        cancelVanillaLabels: Boolean = false,
        hideVanillaSlots: Boolean = false,
        gui: GuiOptions = GuiOptions.DEFAULT
    ) {
        screens[id] = UiScreenEntry(
            rootWidget, type, matchTitle, matchScreen, index, cancelVanillaBg, hideVanilla, showInChat,
            cancelVanillaLabels, hideVanillaSlots, gui
        )
        rebuildCache()
    }

    fun get(id: String): UiScreenEntry? = screens[id]

    /** 按配置里节点的 `id` 找组件（深度优先，同名取第一个）；扩展代码挂事件、改尺寸用。 */
    fun findWidget(screenId: String, widgetId: String): IWidget? {
        val root = screens[screenId]?.rootWidget ?: return null
        return findWidget(root, widgetId)
    }

    private fun findWidget(widget: IWidget, widgetId: String): IWidget? {
        if (widget.id == widgetId) return widget
        for (child in widget.getChildren()) {
            if (child is IWidget) findWidget(child, widgetId)?.let { return it }
        }
        return null
    }

    /** 组件所在界面的 id。 */
    fun screenIdOf(widget: IWidget): String? {
        var root = widget
        while (true) root = root.parent as? IWidget ?: break
        return screens.entries.firstOrNull { it.value.rootWidget === root }?.key
    }

    /**
     * 服务端（重新）下发的界面全部解析完后调用 [listener]。组件树每次下发都会重建，
     * 扩展代码要在这里重新查找组件、挂事件处理器。
     */
    fun addLoadedListener(listener: () -> Unit) {
        loadedListeners.add(listener)
    }

    fun notifyLoaded() {
        loadedListeners.forEach { it() }
    }

    fun getAllOfType(type: ScreenType): Map<String, IWidget> =
        byType[type] ?: emptyMap()

    /** 指定层的 HUD 根节点，按 index 升序（稳定排序，同 index 保持下发顺序）。 */
    fun hudRoots(layer: HudLayer): List<IWidget> =
        if (layer == HudLayer.BASE) hudBase else hudTop

    /** 聊天栏打开时照常绘制、接收鼠标的顶层 HUD（`show-in-chat: true`），按 index 升序。 */
    fun hudRootsInChat(): List<IWidget> = hudTopInChat

    /**
     * 返回所有命中当前 Screen 的 overlay，按 index 升序排列
     * （数值越大越靠前=越晚画；稳定排序，同 index 保持下发顺序）。
     * 优先按 [match-screen] 界面类型匹配（不受客户端语言影响），
     * 否则回退到 [match-title] 标题精确匹配（沿用旧语义，原点为屏幕左上角）。
     */
    fun getOverlaysFor(screen: Screen): List<OverlayMatch> =
        screens.values
            .filter { it.type == ScreenType.OVERLAY }
            .mapNotNull { entry ->
                if (matches(entry, screen)) {
                    OverlayMatch(
                        entry.rootWidget,
                        containerAnchored = entry.matchScreen != null,
                        index = entry.index,
                        cancelVanillaBg = entry.cancelVanillaBg,
                        cancelVanillaLabels = entry.cancelVanillaLabels,
                        hideVanillaSlots = entry.hideVanillaSlots
                    )
                } else {
                    null
                }
            }
            .sortedBy { it.index }

    /** 命中 [screen] 的 overlay 的界面 id（界面脚本的 open / close 用）。 */
    fun overlayIdsFor(screen: Screen): Set<String> =
        screens.filter { (_, entry) -> entry.type == ScreenType.OVERLAY && matches(entry, screen) }.keys

    private fun matches(entry: UiScreenEntry, screen: Screen): Boolean {
        if (entry.matchScreen != null) {
            return entry.matchScreen == screenKey(screen)
        }
        if (entry.matchTitle != null) {
            return entry.matchTitle == screen.title.string
        }
        return false
    }

    /** match-screen 取值与 Screen 类型的映射；新增可接管界面时在此登记。 */
    fun screenKey(screen: Screen): String? = when (screen) {
        is InventoryScreen -> "player_inventory"
        else -> null
    }

    fun clear() {
        screens.clear()
        byType.clear()
        hudBase = emptyList()
        hudTop = emptyList()
        hudTopInChat = emptyList()
        VanillaHudVisibility.update(emptySet())
        VanillaHudPlacement.clear()
    }

    private fun rebuildCache() {
        byType.clear()
        for (type in ScreenType.entries) {
            val filtered = screens.filter { it.value.type == type }
            if (filtered.isNotEmpty()) {
                byType[type] = filtered.mapValues { it.value.rootWidget }
            }
        }
        val huds = screens.values.filter { it.type == ScreenType.HUD }.sortedBy { it.index }
        hudBase = huds.filter { it.index < 0 }.map { it.rootWidget }
        hudTop = huds.filter { it.index >= 0 }.map { it.rootWidget }
        hudTopInChat = huds.filter { it.index >= 0 && it.showInChat }.map { it.rootWidget }
        VanillaHudVisibility.update(
            huds.flatMapTo(EnumSet.noneOf(VanillaHudElement::class.java)) { it.hideVanilla }
        )
        VanillaHudPlacement.rebuild(huds.map { it.rootWidget })
    }
}
