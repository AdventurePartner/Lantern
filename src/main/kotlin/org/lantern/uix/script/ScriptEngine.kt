package org.lantern.uix.script

import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonParser
import org.mozilla.javascript.Callable
import org.mozilla.javascript.ClassShutter
import org.mozilla.javascript.Context
import org.mozilla.javascript.ContextFactory
import org.mozilla.javascript.Function
import org.mozilla.javascript.NativeJSON
import org.mozilla.javascript.RegExpLoader
import org.mozilla.javascript.RhinoException
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject
import org.mozilla.javascript.Undefined
import java.util.ServiceLoader

/**
 * Rhino 沙箱。界面脚本是服务端下发、在玩家客户端上执行的代码，只能碰到 [ScriptApi] 给的东西：
 * - 解释模式：不生成字节码（避开各加载器的类加载限制），也是指令计数与栈深限制生效的前提；
 * - 标准库用 initSafeStandardObjects（没有 Packages / java / JavaImporter），ClassShutter 拒绝一切 Java 类。
 *   宿主 API 全是 ScriptableObject，不把 Kotlin 对象直接交给脚本，脚本也就没有反射入口；
 * - 标准库对象封存，一个界面的脚本改不了 Object.prototype 等内置对象去影响别的界面；
 * - 每次从游戏进入脚本（加载、回调、定时器）都有时间预算，超时抛 [ScriptTimeout]——它是 Error，JS 的 catch 接不住。
 *
 * 只在客户端主线程上使用。
 */
internal object ScriptEngine {

    /** 加载（执行脚本顶层代码）的预算：通常要建组件、挂事件，给宽一点 */
    const val LOAD_BUDGET_MS = 500L

    /** 事件回调、定时器、服务端消息的预算 */
    const val CALL_BUDGET_MS = 100L

    /** 每执行这么多条指令检查一次预算 */
    private const val OBSERVE_INTERVAL = 10_000
    private const val MAX_STACK_DEPTH = 256

    class ScriptTimeout(val budgetMs: Long) : Error("执行超过 $budgetMs 毫秒（可能是死循环），已打断")

    private class SandboxContext(factory: ContextFactory) : Context(factory) {
        /** 嵌套进入的层数：脚本里调宿主 API、宿主又回调脚本时共用最外层的预算 */
        var depth = 0
        var deadline = 0L
        var budgetMs = 0L
    }

    /**
     * Rhino 自己按线程上下文类加载器经 ServiceLoader 找正则实现，Forge 1.20.1 的游戏层加载器找不到
     * （正则字面量直接报「正则表达式不可用」）。改用 Rhino 自己的类加载器找一次，每个 Context 显式装上；
     * 实现类所在的包没有导出，只能经 ServiceLoader 拿
     */
    private val regExpLoader: RegExpLoader? by lazy {
        runCatching {
            ServiceLoader.load(RegExpLoader::class.java, RegExpLoader::class.java.classLoader).firstOrNull()
        }.getOrNull()
    }

    private val factory = object : ContextFactory() {
        override fun makeContext(): Context = SandboxContext(this).apply {
            // 栈深限制只在解释模式下可设，先切模式
            setInterpretedMode(true)
            languageVersion = Context.VERSION_ES6
            setClassShutter(ClassShutter { false })
            instructionObserverThreshold = OBSERVE_INTERVAL
            maximumInterpreterStackDepth = MAX_STACK_DEPTH
            regExpLoader?.let { org.mozilla.javascript.ScriptRuntime.setRegExpProxy(this, it.newProxy()) }
        }

        override fun hasFeature(cx: Context, featureIndex: Int): Boolean = when (featureIndex) {
            Context.FEATURE_ENHANCED_JAVA_ACCESS,
            Context.FEATURE_ENABLE_JAVA_MAP_ACCESS,
            Context.FEATURE_E4X -> false
            Context.FEATURE_LOCATION_INFORMATION_IN_ERROR -> true
            else -> super.hasFeature(cx, featureIndex)
        }

        override fun observeInstructionCount(cx: Context, instructionCount: Int) {
            val sandbox = cx as? SandboxContext ?: return
            if (System.nanoTime() - sandbox.deadline > 0) throw ScriptTimeout(sandbox.budgetMs)
        }
    }

    /** 封存的标准库（Object、Array、JSON、Math…），每个界面的作用域都以它为原型 */
    val shared: ScriptableObject by lazy {
        withContext(LOAD_BUDGET_MS) { cx -> cx.initSafeStandardObjects(null, true) }
    }

    /**
     * 进入脚本上下文执行 [block]。最外层进入时开始计时，[budgetMs] 是这一整次（含嵌套回调）的预算。
     */
    fun <T> withContext(budgetMs: Long, block: (Context) -> T): T {
        val cx = factory.enterContext() as SandboxContext
        try {
            if (cx.depth++ == 0) {
                cx.budgetMs = budgetMs
                cx.deadline = System.nanoTime() + budgetMs * 1_000_000L
            }
            return block(cx)
        } finally {
            cx.depth--
            Context.exit()
        }
    }

    /** 一个界面的全局作用域：自己的变量互不干扰，内置对象从封存的 [shared] 继承 */
    fun newScope(): ScriptableObject = withContext(LOAD_BUDGET_MS) { cx ->
        (cx.newObject(shared) as ScriptableObject).also {
            it.prototype = shared
            it.parentScope = null
        }
    }

    fun evaluate(scope: Scriptable, source: String, name: String): Any? =
        withContext(LOAD_BUDGET_MS) { cx -> cx.evaluateString(scope, source, name, 1, null) }

    fun call(fn: Function, thisObj: Scriptable, args: Array<Any?>): Any? =
        withContext(CALL_BUDGET_MS) { cx ->
            fn.call(cx, ScriptableObject.getTopLevelScope(fn), thisObj, args)
        }

    /**
     * Gson 数据转成脚本里的值（对象、数组、字符串、数字、布尔），null / 缺失为 null。
     * Rhino 只公开了带 reviver 的 parse，它会无条件调用 reviver（传 null 必然 NPE），所以给一个原样返回的；
     * 不带 reviver 的重载是 private，`org.mozilla.javascript.json` 包也没有导出（Forge / NeoForge 按命名模块加载）
     */
    fun toJs(cx: Context, scope: Scriptable, json: JsonElement?): Any? {
        if (json == null || json.isJsonNull) return null
        return NativeJSON.parse(cx, scope, json.toString(), KEEP_VALUE)
    }

    /** JSON.parse 的 reviver，参数是 (key, value)：原样返回 value */
    private val KEEP_VALUE = Callable { _, _, _, args -> args[1] }

    /** 脚本里的值转成 Gson 数据（按 JSON.stringify 的规则，函数与 undefined 为 null） */
    fun toJson(cx: Context, scope: Scriptable, value: Any?): JsonElement {
        if (value == null || Undefined.isUndefined(value)) return JsonNull.INSTANCE
        val text = NativeJSON.stringify(cx, scope, value, null, null)
        if (text == null || Undefined.isUndefined(text)) return JsonNull.INSTANCE
        return JsonParser.parseString(text.toString())
    }

    /** 报错时给配置作者看的位置与原因 */
    fun describe(error: Throwable): String = when (error) {
        is ScriptTimeout -> error.message ?: "timeout"
        is RhinoException -> buildString {
            append(error.sourceName() ?: "?").append(':').append(error.lineNumber())
            append(' ').append(error.details())
            error.scriptStackTrace?.lineSequence()?.map { it.trim() }?.filter { it.isNotEmpty() }?.take(4)
                ?.joinToString(" <- ")?.takeIf { it.isNotEmpty() }?.let { append(" [").append(it).append(']') }
        }
        else -> error.toString()
    }
}
