package org.lantern.uix.script

import com.google.gson.JsonElement
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.Screen
import org.lantern.Lantern
import org.lantern.internal.storage.ScreenType
import org.lantern.internal.storage.UiScreenStorage
import org.lantern.uix.canvas.impl.GuiCanvas
import org.lantern.uix.event.KeyPressEvent
import org.lantern.uix.layout.LayoutCache
import org.lantern.uix.layout.LayoutOverrides
import org.lantern.uix.widget.IWidget
import org.mozilla.javascript.Function
import org.mozilla.javascript.RhinoException
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject
import java.util.Collections
import java.util.IdentityHashMap

/** 服务端整理好的一段界面脚本；[name] 是报错时显示的文件名。 */
data class ScriptSource(val name: String, val source: String)

/**
 * 界面脚本（screens / huds 的 `script`）的生命周期。每个写了脚本的界面一个 [ScreenScript]：
 * 界面下发（packet 5）后按顺序执行它的脚本，脚本在顶层代码里查组件、挂事件；重新下发或断线时整体作废。
 *
 * - gui：GuiCanvas 打开（added）与关闭（removed）时触发 open / close，打开期间每 tick 触发 tick；
 * - overlay：命中的原版界面出现与离开时触发 open / close，打开期间触发 tick；
 * - hud：加载即生效，每 tick 触发 tick。
 *
 * 定时器与服务端消息不看界面是否打开。所有入口都在客户端主线程。
 */
object ScriptRuntime {

    private const val MAX_TIMERS_PER_SCREEN = 64
    private const val MAX_ERRORS_PER_SCREEN = 20
    private const val RATE_WINDOW_MS = 1000L
    private const val RATE_LIMIT = 10

    internal class Listener(val script: ScreenScript, val fn: Function)

    private class Timer(
        val id: Int,
        val script: ScreenScript,
        val fn: Function,
        val intervalTicks: Long,
        var dueTick: Long
    )

    private val scripts = LinkedHashMap<String, ScreenScript>()
    private val timers = ArrayList<Timer>()
    private var nextTimerId = 1
    private var tickCount = 0L

    /** 正在执行的界面脚本（嵌套回调时最内层在末尾） */
    private val running = ArrayList<ScreenScript>()
    private val dirtyRoots: MutableSet<IWidget> = Collections.newSetFromMap(IdentityHashMap())

    /** overlay 的 open / close 按原版界面实例判断 */
    private var observedScreen: Screen? = null
    private val openOverlays = LinkedHashSet<String>()

    private val rateWindows = HashMap<String, LongArray>()
    private var selfCheckDone = false

    /** 当前执行中的界面脚本；宿主 API 用它找调用方 */
    internal val current: ScreenScript? get() = running.lastOrNull()

    internal fun script(screenId: String): ScreenScript? = scripts[screenId]

    // region 生命周期

    /** 界面重新下发、断线：旧脚本全部作废（它们挂在旧组件上的处理器随之失效） */
    fun reset() {
        scripts.values.forEach { it.disposed = true }
        scripts.clear()
        timers.clear()
        openOverlays.clear()
        observedScreen = null
        dirtyRoots.clear()
        rateWindows.clear()
    }

    /** 组件树全部解析完之后调用：先给每个界面建好作用域，再依次执行脚本（脚本能查别的界面的组件） */
    fun load(sources: Map<String, List<ScriptSource>>) {
        if (sources.isEmpty()) return
        val loaded = ArrayList<Pair<ScreenScript, List<ScriptSource>>>()
        for ((screenId, list) in sources) {
            val entry = UiScreenStorage.get(screenId) ?: continue
            val script = runCatching { ScreenScript(screenId, entry.type, entry.rootWidget, ScriptEngine.newScope()) }
                .getOrElse {
                    Lantern.logger.error("[Lantern/Script] 脚本引擎初始化失败，界面脚本全部停用", it)
                    return
                }
            guarded(script, "初始化") { ScriptApi.install(script) }
            scripts[screenId] = script
            loaded.add(script to list)
        }
        for ((script, list) in loaded) {
            for (source in list) {
                if (script.disabled) break
                guarded(script, "加载 ${source.name}") { ScriptEngine.evaluate(script.scope, source.source, source.name) }
            }
            if (script.type == ScreenType.HUD) script.active = true
        }
        Lantern.logger.info("[Lantern/Script] 已加载 {} 个界面的脚本: {}", loaded.size, loaded.joinToString { it.first.screenId })
        // 当前已经停在某个原版界面上（比如在背包里重载）时，命中的 overlay 立即 open
        observedScreen = null
        syncScreen(Minecraft.getInstance().screen)
    }

    /** 每个客户端 tick：到期的定时器，打开中的界面的 tick 回调，原版界面关闭检测 */
    fun tick() {
        if (!selfCheckDone) {
            selfCheckDone = true
            ScriptSelfCheck.runIfRequested()
        }
        if (scripts.isEmpty()) return
        tickCount++
        syncScreen(Minecraft.getInstance().screen)

        if (timers.isNotEmpty()) {
            for (timer in timers.filter { it.dueTick <= tickCount }) {
                // 前面的回调可能已经清掉了它
                if (!timers.contains(timer)) continue
                if (timer.intervalTicks > 0) timer.dueTick = tickCount + timer.intervalTicks else timers.remove(timer)
                invoke(timer.script, timer.fn, timer.script.scope)
            }
        }
        for (script in scripts.values.toList()) {
            if (script.active) fire(script, "tick")
        }
    }

    /** GuiCanvas.added：只认当前这一代组件树（重新下发前打开的旧界面不触发新脚本） */
    fun onGuiOpened(screenId: String, root: IWidget) {
        val script = scripts[screenId]?.takeIf { it.root === root } ?: return
        open(script)
    }

    fun onGuiClosed(screenId: String, root: IWidget) {
        val script = scripts[screenId]?.takeIf { it.root === root } ?: return
        close(script)
    }

    /** gui 里按下一个键（没有输入框聚焦时）：交给 `ui.on('keydown')`，返回脚本是否 consume 了它 */
    fun onGuiKey(screenId: String, root: IWidget, keyCode: Int, modifiers: Int): Boolean =
        fireKey(screenId, root, "keydown", keyCode, modifiers)

    /** gui 里松开一个键（按下时交给了界面的键）：交给 `ui.on('keyup')` */
    fun onGuiKeyUp(screenId: String, root: IWidget, keyCode: Int, modifiers: Int) {
        fireKey(screenId, root, "keyup", keyCode, modifiers)
    }

    private fun fireKey(screenId: String, root: IWidget, name: String, keyCode: Int, modifiers: Int): Boolean {
        val script = scripts[screenId]?.takeIf { it.root === root && it.active } ?: return false
        if (script.handlers[name].isNullOrEmpty()) return false
        val event = KeyPressEvent(keyCode, modifiers)
        fire(script, name, KeyEventObject(event))
        return event.consumed
    }

    /**
     * 当前原版界面换了：离开的 overlay 触发 close，新命中的触发 open。
     * 渲染 overlay 前与每 tick 调用，同一个界面实例只处理一次。
     */
    fun syncScreen(screen: Screen?) {
        if (screen === observedScreen) return
        observedScreen = screen
        if (scripts.isEmpty()) return
        val matched = if (screen == null || screen is GuiCanvas) emptySet() else UiScreenStorage.overlayIdsFor(screen)
        for (id in openOverlays.filter { it !in matched }) {
            openOverlays.remove(id)
            scripts[id]?.let { close(it) }
        }
        for (id in matched) {
            if (!openOverlays.add(id)) continue
            scripts[id]?.let { open(it) }
        }
    }

    private fun open(script: ScreenScript) {
        if (script.active) return
        script.active = true
        fire(script, "open")
    }

    private fun close(script: ScreenScript) {
        if (!script.active) return
        script.active = false
        fire(script, "close")
    }

    /** packet 13 刷新了界面的变量 */
    fun onPlaceholders(screenId: String) {
        val script = scripts[screenId] ?: return
        fire(script, "placeholders")
    }

    /** packet 24：服务端推给脚本的消息，交给 `server.on(event, fn)` */
    fun onServerMessage(screenId: String, event: String, data: JsonElement?) {
        val script = scripts[screenId] ?: return
        val listeners = script.serverHandlers[event]?.toList() ?: return
        for (fn in listeners) {
            guarded(script, "server.on('$event')") {
                ScriptEngine.withContext(ScriptEngine.CALL_BUDGET_MS) { cx ->
                    val value = ScriptEngine.toJs(cx, script.scope, data)
                    fn.call(cx, ScriptableObject.getTopLevelScope(fn), script.scope, arrayOf(value))
                }
            }
        }
    }

    /** 按钮 `action` / 输入框 `on-change` 写 `script:<函数名>`：调用组件所在界面脚本里的同名函数，参数是该组件 */
    fun invokeAction(source: IWidget, function: String) {
        val screenId = UiScreenStorage.screenIdOf(source) ?: return
        val script = scripts[screenId] ?: run {
            Lantern.logger.warn("[Lantern/Script] 界面 '{}' 没有脚本，无法执行 script:{}", screenId, function)
            return
        }
        guarded(script, "script:$function") {
            ScriptEngine.withContext(ScriptEngine.CALL_BUDGET_MS) { cx ->
                val fn = ScriptableObject.getProperty(script.scope, function) as? Function
                    ?: throw org.mozilla.javascript.Context.reportRuntimeError("脚本里没有函数 '$function'")
                val handle = WidgetHandle.of(source)
                fn.call(cx, ScriptableObject.getTopLevelScope(fn), handle, arrayOf(handle))
            }
        }
    }

    // endregion

    // region 供 API 使用

    internal fun fire(script: ScreenScript, event: String, vararg args: Any?) {
        val listeners = script.handlers[event]?.toList() ?: return
        for (fn in listeners) invoke(script, fn, script.scope, *args)
    }

    internal fun invoke(script: ScreenScript, fn: Function, thisObj: Scriptable, vararg args: Any?): Any? =
        guarded(script, "回调") { ScriptEngine.call(fn, thisObj, arrayOf(*args)) }

    /** 组件事件：注册方的脚本已作废（界面重新下发前挂上的旧处理器）就不再调用 */
    internal fun invokeListener(listener: Listener, thisObj: Scriptable, vararg args: Any?) {
        if (listener.script.disposed) return
        invoke(listener.script, listener.fn, thisObj, *args)
    }

    internal fun addTimer(script: ScreenScript, fn: Function, delayMs: Double, repeat: Boolean): Int {
        if (timers.count { it.script === script } >= MAX_TIMERS_PER_SCREEN) {
            throw org.mozilla.javascript.Context.reportRuntimeError("定时器太多（每个界面最多 $MAX_TIMERS_PER_SCREEN 个）")
        }
        // 定时器按客户端 tick（50 毫秒）推进
        val ticks = if (delayMs.isNaN()) 1L else Math.ceil(delayMs / 50.0).toLong().coerceAtLeast(1L)
        val id = nextTimerId++
        timers.add(Timer(id, script, fn, if (repeat) ticks else 0L, tickCount + ticks))
        return id
    }

    internal fun clearTimer(script: ScreenScript, id: Int) {
        timers.removeAll { it.id == id && it.script === script }
    }

    /** 会发包的 API（`ui.command`、`server.send`、`ui.clickSlot`）的频率限制：每种每秒最多 [limit] 次 */
    internal fun checkRate(kind: String, limit: Int = RATE_LIMIT) {
        val now = System.currentTimeMillis()
        val window = rateWindows.getOrPut(kind) { longArrayOf(now, 0L) }
        if (now - window[0] > RATE_WINDOW_MS) {
            window[0] = now
            window[1] = 0L
        }
        if (++window[1] > limit) {
            throw org.mozilla.javascript.Context.reportRuntimeError("$kind 调用过于频繁（每秒最多 $limit 次）")
        }
    }

    /** 文字、样式、尺寸或子组件变了：本次脚本调用结束后统一重排一次 */
    internal fun markDirty(widget: IWidget) {
        dirtyRoots.add(LayoutOverrides.rootOf(widget))
        if (running.isEmpty()) flushLayout()
    }

    /** 脚本要读布局（宽高、位置、滚动范围）：所在的树有还没排的改动就先排，读到的是改完后的值（同浏览器）。 */
    internal fun flushIfDirty(widget: IWidget) {
        val root = LayoutOverrides.rootOf(widget)
        if (dirtyRoots.remove(root)) LayoutCache.relayout(root)
    }

    private fun flushLayout() {
        if (dirtyRoots.isEmpty()) return
        val roots = dirtyRoots.toList()
        dirtyRoots.clear()
        roots.forEach { LayoutCache.relayout(it) }
    }

    // endregion

    /**
     * 所有进入脚本的入口都经过这里：记录调用方、出错写日志并计数（同一界面错太多就停用它的脚本）、
     * 结束时统一重排。脚本错误不会抛到游戏里。
     */
    private inline fun <T> guarded(script: ScreenScript, what: String, block: () -> T): T? {
        if (script.disposed || script.disabled) return null
        running.add(script)
        try {
            return block()
        } catch (e: ScriptEngine.ScriptTimeout) {
            report(script, what, e)
        } catch (e: RhinoException) {
            report(script, what, e)
        } catch (e: RuntimeException) {
            report(script, what, e)
            Lantern.logger.debug("[Lantern/Script] host exception", e)
        } catch (e: LinkageError) {
            // Rhino 没能加载（缺模块、被别的模组替换了版本）：停用而不是让游戏崩掉
            report(script, what, e)
        } finally {
            running.removeAt(running.size - 1)
            if (running.isEmpty()) flushLayout()
        }
        return null
    }

    private fun report(script: ScreenScript, what: String, error: Throwable) {
        Lantern.logger.warn("[Lantern/Script] 界面 '{}' {}出错: {}", script.screenId, what, ScriptEngine.describe(error))
        if (++script.errors >= MAX_ERRORS_PER_SCREEN && !script.disabled) {
            script.disabled = true
            timers.removeAll { it.script === script }
            Lantern.logger.warn(
                "[Lantern/Script] 界面 '{}' 的脚本累计出错 {} 次，已停用（重新下发界面后恢复）",
                script.screenId, script.errors
            )
        }
    }
}

/** 一个界面的脚本状态 */
internal class ScreenScript(
    val screenId: String,
    val type: ScreenType,
    val root: IWidget,
    val scope: ScriptableObject
) {
    /** `ui.on`：open / close / tick / placeholders / keydown / keyup */
    val handlers = HashMap<String, MutableList<Function>>()

    /** `server.on` */
    val serverHandlers = HashMap<String, MutableList<Function>>()

    /** gui / overlay 打开中；hud 加载后一直为 true */
    var active = false
    var errors = 0
    var disabled = false
    var disposed = false

    /** `ui.create` 建出的组件数，防止脚本无限制地建组件 */
    var createdWidgets = 0
}
