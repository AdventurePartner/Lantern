package org.lantern.internal.parser

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import org.lantern.Lantern
import org.lantern.internal.storage.ScreenType
import org.lantern.internal.storage.UiScreenStorage
import org.lantern.internal.util.KeySpec
import org.lantern.uix.canvas.GuiOptions
import org.lantern.uix.event.EventDispatcher
import org.lantern.uix.layout.LayoutCache
import org.lantern.uix.layout.LayoutOverrides
import org.lantern.uix.renderer.SlotLayoutManager
import org.lantern.uix.style.Background
import org.lantern.uix.style.StyleProperty
import org.lantern.uix.style.StyleRule
import org.lantern.uix.style.StyleSheet
import org.lantern.internal.placeholder.PlaceholderStore
import org.lantern.uix.script.ScriptRuntime
import org.lantern.uix.script.ScriptSource
import org.lantern.uix.widget.IWidget
import org.lantern.uix.widget.button.ButtonWidgetImpl
import org.lantern.uix.widget.entity.DollRotation
import org.lantern.uix.widget.entity.EntityWidgetImpl
import org.lantern.uix.widget.image.ImageWidgetImpl
import org.lantern.uix.widget.input.InputWidgetImpl
import org.lantern.uix.widget.panel.PanelWidgetImpl
import org.lantern.uix.hud.HudStat
import org.lantern.uix.hud.VanillaHudElement
import org.lantern.uix.hud.VanillaHudPlacement
import org.lantern.uix.widget.slot.HotbarSelectionWidgetImpl
import org.lantern.uix.widget.slot.SlotWidgetImpl
import org.lantern.uix.widget.stat.IconBarWidgetImpl
import org.lantern.uix.widget.stat.ProgressBarWidgetImpl
import org.lantern.uix.widget.tabs.TabWidgetImpl
import org.lantern.uix.widget.tabs.TabsWidgetImpl
import org.lantern.uix.widget.text.TextWidgetImpl
import org.lantern.uix.widget.vanilla.VanillaElementWidgetImpl
import org.lantern.uix.properties.impl.ImageProperties
import java.util.EnumSet

/**
 * Parses a JSON "screens" array (as sent by the Bukkit plugin) into IWidget trees
 * and registers them in [UiScreenStorage].
 */
object UiParser {

    /** 每个界面的命名样式表（全局样式叠上界面自己的 styles），界面脚本 `ui.create` 解析 style-ref 用。 */
    private val styleSheets = mutableMapOf<String, StyleSheet>()

    private val STYLE_REF_SEPARATOR = Regex("\\s+")

    /** 清空全部服务端下发的 UI 状态（重新下发前、断线时调用）；原版 HUD 隐藏随之解除。 */
    fun resetAll() {
        // 脚本先停：后面的清理不该再触发脚本回调
        ScriptRuntime.reset()
        EventDispatcher.cancelCapture()
        PlaceholderStore.clear()
        LayoutCache.clear()
        LayoutOverrides.clearAll()
        SlotLayoutManager.resetAll()
        UiScreenStorage.clear()
        styleSheets.clear()
    }

    /** [globalStyles] 是服务端 styles/ 目录的命名样式，所有界面共用，界面自己的同名样式逐项覆盖它。 */
    fun parseScreens(screensArray: JsonArray, globalStyles: JsonObject?) {
        resetAll()
        val globalSheet = globalStyles?.let { StyleSheet.fromJson(it) } ?: StyleSheet.EMPTY
        val scripts = LinkedHashMap<String, List<ScriptSource>>()
        screensArray.map { it as JsonObject }.forEach { screenObj ->
            val id = screenObj.get("id")?.asString ?: return@forEach
            val screenType = when (screenObj.get("screen-type")?.asString) {
                "gui" -> ScreenType.GUI
                "overlay" -> ScreenType.OVERLAY
                else -> ScreenType.HUD
            }
            val matchTitle = screenObj.get("match-title")?.asString
            val matchScreen = screenObj.get("match-screen")?.asString
            val index = screenObj.get("index")?.takeIf { it.isJsonPrimitive }?.asInt ?: 0
            val cancelVanillaBg = screenObj.get("cancel-vanilla-bg")?.takeIf { it.isJsonPrimitive }?.asBoolean ?: false
            val cancelVanillaLabels = screenObj.get("cancel-vanilla-labels")?.takeIf { it.isJsonPrimitive }?.asBoolean ?: false
            val hideVanillaSlots = screenObj.get("hide-vanilla-slots")?.takeIf { it.isJsonPrimitive }?.asBoolean ?: false
            val hideVanilla = parseHideVanilla(id, screenObj.get("hide-vanilla"))
            val showInChat = screenObj.get("show-in-chat")?.takeIf { it.isJsonPrimitive }?.asBoolean ?: false
            val guiOptions = GuiOptions(
                backdrop = Background.of(screenObj.get("backdrop")?.takeIf { it.isJsonPrimitive }?.asString)
                    ?: GuiOptions.DEFAULT_BACKDROP,
                closeOnEsc = screenObj.get("close-on-esc")?.takeIf { it.isJsonPrimitive }?.asBoolean ?: true
            )
            val styleSheet = screenObj.getAsJsonObject("styles")
                ?.let { globalSheet.cascade(StyleSheet.fromJson(it)) } ?: globalSheet
            val rootObj = screenObj.getAsJsonObject("root") ?: return@forEach
            val rootWidget = parseNode(rootObj, styleSheet)
            UiScreenStorage.put(
                id, rootWidget, screenType, matchTitle, matchScreen, index,
                cancelVanillaBg, hideVanilla, showInChat, cancelVanillaLabels, hideVanillaSlots, guiOptions
            )
            styleSheets[id] = styleSheet
            parseScripts(screenObj.get("scripts")).takeIf { it.isNotEmpty() }?.let { scripts[id] = it }
        }
        VanillaHudPlacement.duplicates().forEach { element ->
            Lantern.logger.warn(
                "[Lantern] 原版 HUD 元素 '{}' 被多个 vanilla 节点摆放，只有 index 最小的 HUD 里的第一个生效",
                element.key
            )
        }
        UiScreenStorage.notifyLoaded()
        // 组件树全部就绪后再跑脚本：脚本可能查别的界面的组件
        ScriptRuntime.load(scripts)
    }

    /** 界面脚本 `ui.create`：按与下发节点相同的规则建组件，style-ref 按 [screenId] 的样式表解析。 */
    fun createWidget(screenId: String, node: JsonObject): IWidget =
        parseNode(node, styleSheets[screenId] ?: StyleSheet.EMPTY)

    /** 服务端整理好的 `scripts: [{name, source}]`。 */
    private fun parseScripts(element: JsonElement?): List<ScriptSource> {
        if (element == null || !element.isJsonArray) return emptyList()
        return element.asJsonArray.mapNotNull { entry ->
            val obj = entry.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
            val source = obj.get("source")?.takeIf { it.isJsonPrimitive }?.asString ?: return@mapNotNull null
            ScriptSource(obj.get("name")?.takeIf { it.isJsonPrimitive }?.asString ?: "inline", source)
        }
    }

    /** `hide-vanilla` 接受字符串数组或单个字符串；未知 id 告警后忽略。 */
    private fun parseHideVanilla(screenId: String, element: JsonElement?): Set<VanillaHudElement> {
        if (element == null || element.isJsonNull) return emptySet()
        val keys = when {
            element.isJsonArray -> element.asJsonArray.mapNotNull { it.takeIf { e -> e.isJsonPrimitive }?.asString }
            element.isJsonPrimitive -> listOf(element.asString)
            else -> emptyList()
        }
        val result = EnumSet.noneOf(VanillaHudElement::class.java)
        for (key in keys) {
            val parsed = VanillaHudElement.parse(key)
            if (parsed.isEmpty()) {
                Lantern.logger.warn(
                    "[Lantern] 界面 '{}' 的 hide-vanilla 含未知元素 '{}'，可用值: {}, {}",
                    screenId, key, VanillaHudElement.entries.joinToString { it.key }, VanillaHudElement.ALL
                )
            }
            result.addAll(parsed)
        }
        return result
    }

    private fun parseNode(node: JsonObject, styleSheet: StyleSheet): IWidget {
        val type = node.get("type")?.asString ?: "panel"

        val baseStyle = styleSheet.resolve(parseStyleRef(node.get("style-ref")))
        val inlineStyle = node.getAsJsonObject("style")
            ?.let { StyleRule.fromJson(it) } ?: StyleRule.EMPTY
        val resolvedStyle = baseStyle.merge(inlineStyle)

        val widget: IWidget = when (type) {
            "text" -> TextWidgetImpl(
                text = readText(node, "text")
            )
            "button" -> ButtonWidgetImpl(
                text = readText(node, "text"),
                action = node.get("action")?.asString ?: ""
            ).also { button ->
                button.key = parseKey(node.get("key")?.takeIf { it.isJsonPrimitive }?.asString)
            }
            "input" -> InputWidgetImpl(
                value = node.get("value")?.asString ?: "",
                placeholder = node.get("placeholder")?.asString ?: "",
                maxLength = node.get("max-length")?.asInt ?: 256,
                onChange = node.get("on-change")?.asString ?: "",
                password = node.get("password")?.takeIf { it.isJsonPrimitive }?.asBoolean ?: false
            )
            "image" -> ImageWidgetImpl(ImageProperties()).also { w ->
                w.texture = node.get("texture")?.asString ?: ""
            }
            "slot" -> SlotWidgetImpl(source = node.get("source")?.asString)
            "hotbar-selection" -> HotbarSelectionWidgetImpl(
                texture = node.get("texture")?.asString ?: ""
            )
            "vanilla" -> VanillaElementWidgetImpl(parseVanillaElement(node))
            "icon-bar" -> IconBarWidgetImpl(parseStat(type, node), parseTextures(node))
            "progress-bar" -> ProgressBarWidgetImpl(parseStat(type, node), parseTextures(node))
            "entity" -> parseEntity(node)
            "div" -> PanelWidgetImpl("div")
            "tabs" -> TabsWidgetImpl()
            "tab" -> TabWidgetImpl()
            else -> PanelWidgetImpl()
        }

        widget.style = if (widget is SlotWidgetImpl) withLegacySlotTexture(node, resolvedStyle) else resolvedStyle
        widget.tooltip = readText(node, "tooltip")
        widget.id = node.get("id")?.takeIf { it.isJsonPrimitive }?.asString ?: ""

        if (widget is TabsWidgetImpl) {
            parseTabs(widget, node, resolvedStyle, styleSheet)
        } else if (widget is PanelWidgetImpl) {
            if (widget is TabWidgetImpl) parseTab(widget, node, resolvedStyle, styleSheet)
            // 节点级 index：兄弟节点间升序稳定排序（同值保持书写顺序），不改变所属渲染层
            node.getAsJsonArray("children")
                ?.map { it as JsonObject }
                ?.sortedBy { it.get("index")?.takeIf { p -> p.isJsonPrimitive }?.asInt ?: 0 }
                ?.forEach { childObj ->
                    val child = parseNode(childObj, styleSheet)
                    child.parent = widget
                    widget.children.add(child)
                }
        }

        return widget
    }

    /**
     * tabs：子节点只认 tab（标签头随 tab 一起放进标签栏），其他类型告警后丢掉；
     * `selected` 是默认选中的 tab id，没写或对不上时选第一个没禁用的。
     */
    private fun parseTabs(tabs: TabsWidgetImpl, node: JsonObject, style: StyleRule, styleSheet: StyleSheet) {
        tabs.rule = style
        node.getAsJsonArray("children")
            ?.map { it as JsonObject }
            ?.sortedBy { it.get("index")?.takeIf { p -> p.isJsonPrimitive }?.asInt ?: 0 }
            ?.forEach { childObj ->
                val child = parseNode(childObj, styleSheet)
                if (child is TabWidgetImpl) {
                    tabs.addTab(child)
                } else {
                    Lantern.logger.warn("[Lantern] tabs '{}' 里只能放 tab，忽略了一个 {} 节点", tabs.id, child.widgetType)
                }
            }
        tabs.selectInitial(node.get("selected")?.takeIf { it.isJsonPrimitive }?.asString)
    }

    /** tab：`header` 节点（一个或列表）当标签头，没写时用 `title` 文字，都没写时用 id。 */
    private fun parseTab(tab: TabWidgetImpl, node: JsonObject, style: StyleRule, styleSheet: StyleSheet) {
        tab.rule = style
        tab.disabled = node.get("disabled")?.takeIf { it.isJsonPrimitive }?.asBoolean ?: false
        val headerNodes = when (val header = node.get("header")) {
            null -> emptyList()
            is JsonArray -> header.filterIsInstance<JsonObject>()
            is JsonObject -> listOf(header)
            else -> emptyList()
        }
        if (headerNodes.isEmpty()) {
            tab.setTitle(readText(node, "title").ifEmpty { tab.id })
            return
        }
        headerNodes.forEach { headerObj ->
            val child = parseNode(headerObj, styleSheet)
            child.parent = tab.header
            tab.header.children.add(child)
        }
    }

    /** `style-ref`：服务端下发空格分隔的名字（`ui.create` 也可以传数组），从左到右叠加。 */
    private fun parseStyleRef(element: JsonElement?): List<String> {
        val raw = when {
            element == null -> return emptyList()
            element.isJsonPrimitive -> listOf(element.asString)
            element.isJsonArray -> element.asJsonArray.mapNotNull { it.takeIf { e -> e.isJsonPrimitive }?.asString }
            else -> return emptyList()
        }
        return raw.flatMap { it.trim().split(STYLE_REF_SEPARATOR) }.filter { it.isNotEmpty() }
    }

    /** 按钮的 `key`（写法同 keys.yml）；认不出的键名告警后忽略。 */
    private fun parseKey(raw: String?): KeySpec? {
        if (raw.isNullOrBlank()) return null
        val spec = KeySpec.parse(raw)
        if (!spec.isValid) {
            Lantern.logger.warn("[Lantern] 按钮的 key '{}' 认不出，写法同 keys.yml（如 1、a、f5、enter、esc、ctrl+s）", raw)
            return null
        }
        return spec
    }

    /** 多行文字：服务端把列表拼成带 `\n` 的字符串下发，收到数组时同样按行拼接。 */
    private fun readText(node: JsonObject, key: String): String {
        val element = node.get(key) ?: return ""
        return when {
            element.isJsonPrimitive -> element.asString
            element.isJsonArray -> element.asJsonArray.joinToString("\n") { line ->
                if (line.isJsonPrimitive) line.asString else ""
            }
            else -> ""
        }
    }

    private fun sourceOf(node: JsonObject): String? =
        node.get("source")?.takeIf { it.isJsonPrimitive }?.asString

    /** vanilla 节点的 `source` 取值同 hide-vanilla（不含 all）；未知值告警，节点只占位不摆放。 */
    private fun parseVanillaElement(node: JsonObject): VanillaHudElement? {
        val source = sourceOf(node)
        val element = VanillaHudElement.fromKey(source)
        if (element == null) {
            Lantern.logger.warn(
                "[Lantern] vanilla 节点的 source '{}' 无效，可用值: {}",
                source, VanillaHudElement.entries.joinToString { it.key }
            )
        }
        return element
    }

    private fun parseStat(type: String, node: JsonObject): HudStat? {
        val source = sourceOf(node)
        val stat = HudStat.fromKey(source)
        if (stat == null) {
            Lantern.logger.warn(
                "[Lantern] {} 节点的 source '{}' 无效，可用值: {}",
                type, source, HudStat.entries.joinToString { it.key }
            )
        }
        return stat
    }

    /** 纸娃娃：`entity` 没写时画自己；`rotate` 认不出时告警，按跟随鼠标处理。 */
    private fun parseEntity(node: JsonObject): EntityWidgetImpl = EntityWidgetImpl().also { widget ->
        node.get("entity")?.takeIf { it.isJsonPrimitive }?.asString?.let { widget.source = it }
        node.get("rotate")?.takeIf { it.isJsonPrimitive }?.asString?.let { raw ->
            val rotate = DollRotation.fromKey(raw)
            if (rotate == null) {
                Lantern.logger.warn(
                    "[Lantern] entity 节点的 rotate '{}' 无效，可用值: {}",
                    raw, DollRotation.entries.joinToString { it.key }
                )
            }
            widget.rotate = rotate ?: DollRotation.MOUSE
        }
        widget.yaw = floatOf(node, "yaw") ?: 0f
        widget.pitch = floatOf(node, "pitch") ?: 0f
        widget.scale = floatOf(node, "scale") ?: 1f
    }

    private fun floatOf(node: JsonObject, key: String): Float? =
        node.get(key)?.takeIf { it.isJsonPrimitive }
            ?.let { runCatching { it.asFloat }.getOrNull() }
            ?.takeIf { it.isFinite() }

    /** `textures` 映射：键统一小写（empty/half/full、fill/background，可带 `<状态>-` 前缀）。 */
    private fun parseTextures(node: JsonObject): Map<String, String> {
        val obj = node.get("textures")?.takeIf { it.isJsonObject }?.asJsonObject ?: return emptyMap()
        return obj.entrySet()
            .filter { (_, value) -> value.isJsonPrimitive }
            .associate { (key, value) -> key.trim().lowercase() to value.asString.trim() }
    }

    /** slot 旧写法 `texture: none|路径` 等同 `style.background`；两者都写时以 style 为准。 */
    private fun withLegacySlotTexture(node: JsonObject, style: StyleRule): StyleRule {
        val texture = node.get("texture")?.takeIf { it.isJsonPrimitive }?.asString?.trim()
        if (texture.isNullOrEmpty() || style.get(StyleProperty.BACKGROUND) != null) return style
        val background = if (texture.equals("none", ignoreCase = true)) "none" else "url($texture)"
        return style.merge(StyleRule(mapOf(StyleProperty.BACKGROUND to background)))
    }
}
