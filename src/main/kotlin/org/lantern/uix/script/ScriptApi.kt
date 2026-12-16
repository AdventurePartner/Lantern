package org.lantern.uix.script

import net.minecraft.client.Minecraft
import net.minecraft.world.inventory.AbstractContainerMenu
import net.minecraft.world.inventory.ClickType
import net.minecraft.world.inventory.Slot
import org.lantern.Lantern
import org.lantern.core.protocol.LanternProtocol
import org.lantern.internal.action.UiActionHandler
import org.lantern.internal.network.NetworkParser
import org.lantern.internal.parser.UiParser
import org.lantern.internal.placeholder.PlaceholderStore
import org.lantern.internal.storage.ScreenType
import org.lantern.internal.storage.UiScreenStorage
import org.lantern.uix.hud.HudStat
import org.lantern.uix.interaction.InventorySlotInteraction
import org.lantern.uix.widget.IWidget
import org.lantern.uix.widget.slot.SlotTarget
import org.lantern.uix.widget.slot.SlotWidgetImpl
import org.mozilla.javascript.Context
import org.mozilla.javascript.Function
import org.mozilla.javascript.LambdaFunction
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject
import org.mozilla.javascript.SerializableCallable
import org.mozilla.javascript.Undefined

/**
 * 界面脚本的全局对象：`ui`、`server`、`console`、`player` 与定时器函数。
 * 都是 ScriptableObject，不暴露任何 Java 对象（见 [ScriptEngine] 的沙箱说明）。
 */
internal object ScriptApi {

    /** 每个界面 `ui.create` 最多建这么多组件（含子组件） */
    private const val MAX_CREATED_WIDGETS = 4096

    /** `ui.clickSlot` 每秒最多发这么多次点击，够一键存入这类批量操作，挡住写错的循环刷包 */
    private const val CLICK_SLOT_RATE_LIMIT = 20

    /** `keydown` / `keyup` 只在 gui 里、没有输入框聚焦时触发 */
    private val SCREEN_EVENTS = setOf("open", "close", "tick", "placeholders", "keydown", "keyup")

    /** `ui.clickSlot` 的操作 → (button, ClickType)，与原版容器界面里同一操作发出的点击一致 */
    private val SLOT_CLICKS: Map<String, Pair<Int, ClickType>> = HashMap<String, Pair<Int, ClickType>>().apply {
        put("left", 0 to ClickType.PICKUP)
        put("right", 1 to ClickType.PICKUP)
        put("shift", 0 to ClickType.QUICK_MOVE)
        put("double", 0 to ClickType.PICKUP_ALL)
        put("drop", 0 to ClickType.THROW)
        put("drop_all", 1 to ClickType.THROW)
        for (i in 0..8) put("hotbar_$i", i to ClickType.SWAP)
        put("offhand", 40 to ClickType.SWAP)
    }

    fun install(script: ScreenScript) {
        ScriptEngine.withContext(ScriptEngine.LOAD_BUDGET_MS) { _ ->
            val scope = script.scope
            constant(scope, "ui", uiObject(script))
            constant(scope, "server", serverObject(script))
            constant(scope, "console", consoleObject(script))
            constant(scope, "player", PlayerObject.instance)
            constant(scope, "setTimeout", function("setTimeout", 2) { _, args -> timer(script, args, repeat = false) })
            constant(scope, "setInterval", function("setInterval", 2) { _, args -> timer(script, args, repeat = true) })
            val clear = { _: Context, args: Array<Any?> ->
                ScriptRuntime.clearTimer(script, Context.toNumber(args.getOrNull(0)).toInt())
                Undefined.instance
            }
            constant(scope, "clearTimeout", function("clearTimeout", 1, clear))
            constant(scope, "clearInterval", function("clearInterval", 1, clear))
        }
    }

    // region ui

    private fun uiObject(script: ScreenScript): HostObject = HostObject("Ui").apply {
        getter("id") { script.screenId }
        getter("isOpen") { script.active }
        getter("root") { WidgetHandle.of(script.root) }
        method("find", 1) { _, args -> WidgetHandle.findWidget(script.root, string(args, 0))?.let { WidgetHandle.of(it) } }
        method("screen", 1) { _, args -> screenView(string(args, 0)) }
        method("on", 2) { _, args ->
            val event = screenEvent(args)
            script.handlers.getOrPut(event) { mutableListOf() }.add(function(args, 1))
            Undefined.instance
        }
        method("off", 2) { _, args ->
            val event = screenEvent(args)
            val fn = args.getOrNull(1) as? Function
            script.handlers[event]?.let { list -> if (fn == null) list.clear() else list.removeAll { it === fn } }
            Undefined.instance
        }
        method("open", 1) { _, args ->
            val id = string(args, 0)
            Minecraft.getInstance().execute { UiActionHandler.openGui(id) }
            Undefined.instance
        }
        method("close", 0) { _, _ ->
            val mc = Minecraft.getInstance()
            mc.execute { mc.setScreen(null) }
            Undefined.instance
        }
        // 与按钮的 command: 不同，不会顺带关闭界面；要关就自己调 ui.close()
        method("command", 1) { _, args ->
            ScriptRuntime.checkRate("ui.command")
            val command = string(args, 0).trimStart('/')
            Minecraft.getInstance().player?.connection?.sendCommand(command)
            Undefined.instance
        }
        // 界面没打开、格子不在当前菜单里时返回 false
        method("clickSlot", 2) { _, args ->
            if (script.type == ScreenType.HUD) throw Context.reportRuntimeError("只有 gui / overlay 界面的脚本能点击槽位")
            val resolve = slotResolver(args.getOrNull(0))
            val (button, type) = slotClick(args.getOrNull(1))
            if (!script.active) {
                false
            } else {
                ScriptRuntime.checkRate("ui.clickSlot", CLICK_SLOT_RATE_LIMIT)
                InventorySlotInteraction.scriptClick(resolve, button, type)
            }
        }
        method("create", 1) { cx, args ->
            val spec = ScriptEngine.toJson(cx, script.scope, args.getOrNull(0))
            if (!spec.isJsonObject) throw Context.reportRuntimeError("ui.create 的参数必须是对象，写法同 YAML 节点")
            val widget = UiParser.createWidget(script.screenId, spec.asJsonObject)
            script.createdWidgets += count(widget)
            if (script.createdWidgets > MAX_CREATED_WIDGETS) {
                throw Context.reportRuntimeError("ui.create 建的组件太多（每个界面最多 $MAX_CREATED_WIDGETS 个）")
            }
            WidgetHandle.of(widget)
        }
        method("placeholder", 1) { _, args -> PlaceholderStore.valueOf(script.screenId, string(args, 0)) }
    }

    /** `ui.screen(id)`：别的界面（不论有没有脚本）的组件 */
    private fun screenView(screenId: String): HostObject? {
        val entry = UiScreenStorage.get(screenId) ?: return null
        return HostObject("Screen").apply {
            getter("id") { screenId }
            getter("isOpen") { ScriptRuntime.script(screenId)?.active ?: false }
            getter("root") { WidgetHandle.of(entry.rootWidget) }
            method("find", 1) { _, args ->
                WidgetHandle.findWidget(entry.rootWidget, string(args, 0))?.let { WidgetHandle.of(it) }
            }
        }
    }

    private fun screenEvent(args: Array<Any?>): String {
        val event = string(args, 0).lowercase()
        if (event !in SCREEN_EVENTS) {
            throw Context.reportRuntimeError("未知的界面事件 '$event'，可用: ${SCREEN_EVENTS.joinToString()}")
        }
        return event
    }

    private fun count(widget: IWidget): Int =
        1 + widget.getChildren().sumOf { child -> if (child is IWidget) count(child) else 0 }

    /** `ui.clickSlot` 的槽位：slot 组件，或写法同 slot 节点 `source` 的字符串 / 数字 */
    private fun slotResolver(value: Any?): (AbstractContainerMenu) -> Slot? {
        if (value is WidgetHandle) {
            val slot = value.widget as? SlotWidgetImpl ?: throw Context.reportRuntimeError("ui.clickSlot 只能点 slot 组件")
            return slot::resolve
        }
        if (value == null || Undefined.isUndefined(value)) throw Context.reportRuntimeError("缺少第 1 个参数")
        val source = Context.toString(value)
        val target = SlotTarget.parse(source)
            ?: throw Context.reportRuntimeError("无法识别的槽位 '$source'，写法同 slot 节点的 source，如 slot_10、hotbar_0")
        return target::resolve
    }

    /** `ui.clickSlot` 的操作，不写时左键 */
    private fun slotClick(value: Any?): Pair<Int, ClickType> {
        if (value == null || Undefined.isUndefined(value)) return SLOT_CLICKS.getValue("left")
        val action = Context.toString(value).lowercase()
        return SLOT_CLICKS[action] ?: throw Context.reportRuntimeError(
            "未知的槽位操作 '$action'，可用: left, right, shift, double, drop, drop_all, hotbar_0..hotbar_8, offhand"
        )
    }

    // endregion

    // region server

    private fun serverObject(script: ScreenScript): HostObject = HostObject("Server").apply {
        method("send", 2) { cx, args ->
            ScriptRuntime.checkRate("server.send")
            val name = string(args, 0)
            val data = ScriptEngine.toJson(cx, script.scope, args.getOrNull(1)).toString()
            val frame = LanternProtocol.encodeUiScriptC2S(script.screenId, name, data)
                ?: throw Context.reportRuntimeError(
                    "server.send 的消息名要在 1..${LanternProtocol.MAX_UI_SCRIPT_NAME_CHARS} 字之间，" +
                        "数据不超过 ${LanternProtocol.MAX_UI_SCRIPT_DATA_BYTES} 字节"
                )
            // 服务端没有 Lantern 插件（没注册 lantern:main）时返回 false
            NetworkParser.uiScriptSender?.invoke(frame) ?: false
        }
        method("on", 2) { _, args ->
            script.serverHandlers.getOrPut(string(args, 0)) { mutableListOf() }.add(function(args, 1))
            Undefined.instance
        }
        method("off", 2) { _, args ->
            val fn = args.getOrNull(1) as? Function
            script.serverHandlers[string(args, 0)]?.let { list -> if (fn == null) list.clear() else list.removeAll { it === fn } }
            Undefined.instance
        }
    }

    // endregion

    // region console / 定时器

    private fun consoleObject(script: ScreenScript): HostObject = HostObject("Console").apply {
        method("log", 1) { cx, args -> log(cx, script, "info", args) }
        method("info", 1) { cx, args -> log(cx, script, "info", args) }
        method("warn", 1) { cx, args -> log(cx, script, "warn", args) }
        method("error", 1) { cx, args -> log(cx, script, "error", args) }
    }

    private fun log(cx: Context, script: ScreenScript, level: String, args: Array<Any?>): Any {
        val message = args.joinToString(" ") { value ->
            when {
                value is Scriptable && value !is Function ->
                    runCatching { ScriptEngine.toJson(cx, script.scope, value).toString() }.getOrElse { Context.toString(value) }
                else -> Context.toString(value)
            }
        }
        when (level) {
            "warn" -> Lantern.logger.warn("[Lantern/Script] [{}] {}", script.screenId, message)
            "error" -> Lantern.logger.error("[Lantern/Script] [{}] {}", script.screenId, message)
            else -> Lantern.logger.info("[Lantern/Script] [{}] {}", script.screenId, message)
        }
        return Undefined.instance
    }

    private fun timer(script: ScreenScript, args: Array<Any?>, repeat: Boolean): Any =
        ScriptRuntime.addTimer(script, function(args, 0), Context.toNumber(args.getOrNull(1)), repeat)

    // endregion

    // region 工具

    private fun constant(scope: ScriptableObject, name: String, value: Any) {
        scope.defineProperty(name, value, ScriptableObject.READONLY or ScriptableObject.PERMANENT)
    }

    fun function(name: String, arity: Int, body: (Context, Array<Any?>) -> Any?): LambdaFunction =
        LambdaFunction(ScriptEngine.shared, name, arity, SerializableCallable { cx, _, _, args -> body(cx, args) })

    private fun string(args: Array<Any?>, index: Int): String {
        val value = args.getOrNull(index)
        if (value == null || Undefined.isUndefined(value)) throw Context.reportRuntimeError("缺少第 ${index + 1} 个参数")
        return Context.toString(value)
    }

    private fun function(args: Array<Any?>, index: Int): Function =
        args.getOrNull(index) as? Function ?: throw Context.reportRuntimeError("第 ${index + 1} 个参数必须是函数")

    // endregion
}

/**
 * 只读属性与方法组成的宿主对象。属性每次读取时现取（比如 `ui.isOpen`），方法是封存的 LambdaFunction。
 */
internal class HostObject(private val className: String) : ScriptableObject() {

    private val getters = LinkedHashMap<String, () -> Any?>()

    init {
        parentScope = ScriptEngine.shared
        prototype = ScriptableObject.getObjectPrototype(ScriptEngine.shared)
    }

    override fun getClassName(): String = className

    fun getter(name: String, read: () -> Any?) {
        getters[name] = read
    }

    fun method(name: String, arity: Int, body: (Context, Array<Any?>) -> Any?) {
        defineProperty(name, ScriptApi.function(name, arity, body), ScriptableObject.DONTENUM or ScriptableObject.READONLY or ScriptableObject.PERMANENT)
    }

    override fun get(name: String, start: Scriptable): Any? {
        val read = getters[name] ?: return super.get(name, start)
        return read()
    }

    override fun has(name: String, start: Scriptable): Boolean = name in getters || super.has(name, start)

    /** 只读：写入忽略 */
    override fun put(name: String, start: Scriptable, value: Any?) {
        if (name in getters) return
        super.put(name, start, value)
    }

    override fun getIds(): Array<Any> = (getters.keys.toList() + super.getIds()).toTypedArray()
}

/** `player`：本地玩家的状态，只读；不在世界里时各项为 null */
internal class PlayerObject private constructor() : ScriptableObject() {

    override fun getClassName(): String = "Player"

    override fun get(name: String, start: Scriptable): Any? {
        if (name !in NAMES) return super.get(name, start)
        val player = Minecraft.getInstance().player ?: return null
        return when (name) {
            "name" -> player.name.string
            "uuid" -> player.stringUUID
            "health" -> HudStat.HEALTH.value(player)
            "maxHealth" -> player.maxHealth
            "absorption" -> HudStat.ABSORPTION.value(player)
            "food" -> HudStat.FOOD.value(player)
            "saturation" -> HudStat.SATURATION.value(player)
            "armor" -> HudStat.ARMOR.value(player)
            "armorToughness" -> HudStat.ARMOR_TOUGHNESS.value(player)
            "air" -> player.airSupply
            "maxAir" -> player.maxAirSupply
            "level" -> player.experienceLevel
            "expProgress" -> player.experienceProgress
            "x" -> player.x
            "y" -> player.y
            "z" -> player.z
            "yaw" -> player.yRot
            "pitch" -> player.xRot
            else -> null
        }
    }

    override fun has(name: String, start: Scriptable): Boolean = name in NAMES || super.has(name, start)

    override fun put(name: String, start: Scriptable, value: Any?) {}

    override fun getIds(): Array<Any> = NAMES.toTypedArray()

    companion object {
        private val NAMES = listOf(
            "name", "uuid", "health", "maxHealth", "absorption", "food", "saturation", "armor", "armorToughness",
            "air", "maxAir", "level", "expProgress", "x", "y", "z", "yaw", "pitch"
        )

        val instance: PlayerObject by lazy {
            PlayerObject().also {
                it.parentScope = ScriptEngine.shared
                it.prototype = ScriptableObject.getObjectPrototype(ScriptEngine.shared)
            }
        }
    }
}
