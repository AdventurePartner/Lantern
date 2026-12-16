package org.lantern.uix.script

import com.google.gson.JsonObject
import org.lantern.internal.placeholder.PlaceholderStore
import org.lantern.internal.storage.UiScreenStorage
import org.lantern.internal.util.KeySpec
import org.lantern.uix.event.EventDispatcher
import org.lantern.uix.event.EventType
import org.lantern.uix.event.KeyPressEvent
import org.lantern.uix.event.MouseEvent
import org.lantern.uix.input.FocusManager
import org.lantern.uix.layout.LayoutCache
import org.lantern.uix.layout.LayoutOverrides
import org.lantern.uix.layout.Overflow
import org.lantern.uix.layout.Scrolling
import org.lantern.uix.layout.WidgetGeometry
import org.lantern.uix.style.StatefulStyle
import org.lantern.uix.style.StyleProperty
import org.lantern.uix.style.StyleRule
import org.lantern.uix.widget.BaseWidget
import org.lantern.uix.widget.ITextHolder
import org.lantern.uix.widget.IWidget
import org.lantern.uix.widget.button.ButtonWidgetImpl
import org.lantern.uix.widget.entity.DollEntities
import org.lantern.uix.widget.entity.DollRotation
import org.lantern.uix.widget.entity.DollTarget
import org.lantern.uix.widget.entity.EntityWidgetImpl
import org.lantern.uix.widget.image.ImageWidgetImpl
import org.lantern.uix.widget.input.InputWidgetImpl
import org.lantern.uix.widget.panel.PanelWidgetImpl
import org.lantern.uix.widget.tabs.TabHeaderWidgetImpl
import org.lantern.uix.widget.tabs.TabIndicatorWidgetImpl
import org.lantern.uix.widget.tabs.TabListWidgetImpl
import org.lantern.uix.widget.tabs.TabWidgetImpl
import org.lantern.uix.widget.tabs.TabsWidgetImpl
import org.mozilla.javascript.Context
import org.mozilla.javascript.Function
import org.mozilla.javascript.LambdaFunction
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject
import org.mozilla.javascript.SerializableCallable
import org.mozilla.javascript.Undefined

/**
 * 脚本里的组件（`ui.find` / `ui.create` 的返回值）。属性直接读写组件，方法在共享原型 [prototypeObject] 上。
 * 同一个组件始终对应同一个句柄（挂在 [BaseWidget.scriptHandle] 上），脚本可以用 === 比较，也可以在上面存自己的字段。
 */
internal class WidgetHandle private constructor(val widget: IWidget) : ScriptableObject() {

    private var styleHandle: StyleHandle? = null

    /** 事件名 → 处理器；某个事件第一次 on 时才往组件上挂桥接 */
    private val listeners = HashMap<String, MutableList<ScriptRuntime.Listener>>()

    override fun getClassName(): String = "Widget"

    override fun get(name: String, start: Scriptable): Any? = when (name) {
        "id" -> widget.id
        "type" -> widget.widgetType
        "screen" -> UiScreenStorage.screenIdOf(widget)
        "text" -> (widget as? ITextHolder)?.text ?: Undefined.instance
        "tooltip" -> widget.tooltip
        "texture" -> (widget as? ImageWidgetImpl)?.texture ?: Undefined.instance
        "value" -> (widget as? InputWidgetImpl)?.value ?: Undefined.instance
        "placeholder" -> (widget as? InputWidgetImpl)?.placeholder ?: Undefined.instance
        "action" -> when (widget) {
            is ButtonWidgetImpl -> widget.action
            is InputWidgetImpl -> widget.onChange
            else -> Undefined.instance
        }
        "focused" -> (widget as? InputWidgetImpl)?.focused ?: false
        "password" -> (widget as? InputWidgetImpl)?.password ?: Undefined.instance
        "key" -> (widget as? ButtonWidgetImpl)?.let { it.key?.text ?: "" } ?: Undefined.instance
        "hovered" -> widget.hovered
        "selected" -> when (widget) {
            is TabsWidgetImpl -> widget.selectedTab?.let { widget.keyOf(it) }
            is TabWidgetImpl -> widget.isSelected
            else -> Undefined.instance
        }
        "disabled" -> (widget as? TabWidgetImpl)?.disabled ?: Undefined.instance
        "header" -> (widget as? TabWidgetImpl)?.let { of(it.header) } ?: Undefined.instance
        "entity" -> (widget as? EntityWidgetImpl)?.source ?: Undefined.instance
        "rotate" -> (widget as? EntityWidgetImpl)?.rotate?.key ?: Undefined.instance
        "yaw" -> (widget as? EntityWidgetImpl)?.yaw?.toDouble() ?: Undefined.instance
        "pitch" -> (widget as? EntityWidgetImpl)?.pitch?.toDouble() ?: Undefined.instance
        "scale" -> (widget as? EntityWidgetImpl)?.scale?.toDouble() ?: Undefined.instance
        "present" -> (widget as? EntityWidgetImpl)?.let { DollEntities.resolve(it.target) != null } ?: Undefined.instance
        "visible" -> widget.style.getBoolean(StyleProperty.VISIBLE)
        "display" -> widget.style.getString(StyleProperty.DISPLAY)
        "width" -> layout { WidgetGeometry.box(widget).width }
        "height" -> layout { WidgetGeometry.box(widget).height }
        "rect" -> layout { rect() }
        "scrollTop" -> scrollable { if (Overflow.scrollsY(it)) Scrolling.targetY(it) else 0 }
        "scrollLeft" -> scrollable { if (Overflow.scrollsX(it)) Scrolling.targetX(it) else 0 }
        "scrollHeight" -> scrollable { LayoutCache.contentSize(it)?.height ?: WidgetGeometry.box(it).height }
        "scrollWidth" -> scrollable { LayoutCache.contentSize(it)?.width ?: WidgetGeometry.box(it).width }
        "clientHeight" -> scrollable { WidgetGeometry.box(it).height }
        "clientWidth" -> scrollable { WidgetGeometry.box(it).width }
        "style" -> style()
        "parent" -> (widget.parent as? IWidget)?.let { of(it) }
        "children" -> children()
        else -> super.get(name, start)
    }

    override fun has(name: String, start: Scriptable): Boolean = name in PROPERTIES || super.has(name, start)

    override fun put(name: String, start: Scriptable, value: Any?) {
        when (name) {
            "text" -> setText(value)
            "tooltip" -> {
                widget.tooltip = text(value)
                PlaceholderStore.release(widget)
            }
            "texture" -> (widget as? ImageWidgetImpl ?: unsupported(name)).texture = text(value)
            "value" -> (widget as? InputWidgetImpl ?: unsupported(name)).let {
                it.value = text(value).take(it.maxLength)
                it.cursorPos = it.cursorPos.coerceIn(0, it.value.length)
            }
            "placeholder" -> (widget as? InputWidgetImpl ?: unsupported(name)).placeholder = text(value)
            "password" -> (widget as? InputWidgetImpl ?: unsupported(name)).password = Context.toBoolean(value)
            "key" -> (widget as? ButtonWidgetImpl ?: unsupported(name)).key = keySpec(value)
            "action" -> when (widget) {
                is ButtonWidgetImpl -> widget.action = text(value)
                is InputWidgetImpl -> widget.onChange = text(value)
                else -> unsupported(name)
            }
            "selected" -> setSelected(value)
            "entity" -> {
                (widget as? EntityWidgetImpl ?: unsupported(name)).source = text(value).ifEmpty { DollTarget.SELF }
                // 脚本接管：变量刷新不再按模板覆盖它
                PlaceholderStore.release(widget)
            }
            "rotate" -> (widget as? EntityWidgetImpl ?: unsupported(name)).rotate = DollRotation.fromKey(text(value))
                ?: throw Context.reportRuntimeError("rotate 只能是 ${DollRotation.entries.joinToString(" / ") { it.key }}")
            "yaw" -> (widget as? EntityWidgetImpl ?: unsupported(name)).yaw = finite(name, value)
            "pitch" -> (widget as? EntityWidgetImpl ?: unsupported(name)).pitch = finite(name, value)
            "scale" -> (widget as? EntityWidgetImpl ?: unsupported(name)).scale = finite(name, value)
            "disabled" -> {
                (widget as? TabWidgetImpl ?: unsupported(name)).disabled = Context.toBoolean(value)
                ScriptRuntime.markDirty(widget)
            }
            "visible" -> style().set(StyleProperty.VISIBLE, Context.toBoolean(value))
            "display" -> style().set(StyleProperty.DISPLAY, if (isEmpty(value)) null else text(value))
            "width" -> setSize(width = if (isEmpty(value)) null else Context.toNumber(value).toInt(), keepHeight = true)
            "height" -> setSize(height = if (isEmpty(value)) null else Context.toNumber(value).toInt(), keepWidth = true)
            "scrollTop" -> setScroll(name) { panel -> Scrolling.scrollTo(panel, Scrolling.targetX(panel), Context.toNumber(value).toInt()) }
            "scrollLeft" -> setScroll(name) { panel -> Scrolling.scrollTo(panel, Context.toNumber(value).toInt(), Scrolling.targetY(panel)) }
            "style" -> if (value is Scriptable) style().assign(value)
            in PROPERTIES -> {} // 只读
            else -> super.put(name, start, value)
        }
    }

    override fun getIds(): Array<Any> {
        val own = mutableListOf<Any>("id", "type", "visible", "display")
        if (widget is ITextHolder) own.add("text")
        if (widget is InputWidgetImpl) own.add("value")
        if (widget is ImageWidgetImpl) own.add("texture")
        if (widget is TabsWidgetImpl) own.add("selected")
        if (widget is TabWidgetImpl) own.addAll(listOf("selected", "disabled"))
        if (widget is EntityWidgetImpl) own.addAll(listOf("entity", "rotate", "yaw", "pitch", "scale", "present"))
        if (widget is PanelWidgetImpl && Overflow.scrolls(widget)) own.addAll(listOf("scrollTop", "scrollLeft"))
        return (own + super.getIds()).toTypedArray()
    }

    // region 属性

    /** 读布局之前先把这次脚本里还没排的改动排掉 */
    private inline fun <T> layout(block: () -> T): T {
        ScriptRuntime.flushIfDirty(widget)
        return block()
    }

    /** 滚动相关的只读属性只有容器有 */
    private inline fun scrollable(block: (PanelWidgetImpl) -> Int): Any {
        val panel = widget as? PanelWidgetImpl ?: return Undefined.instance
        return layout { block(panel) }
    }

    /** 写滚动位置：立即跳到位（不触发 scroll 事件），按改完后的内容尺寸夹住，所以写个很大的数就是滚到底 */
    private inline fun setScroll(name: String, block: (PanelWidgetImpl) -> Unit) {
        val panel = widget as? PanelWidgetImpl ?: unsupported(name)
        layout { block(panel) }
    }

    /** 按钮快捷键：空值清除，写法同 keys.yml，认不出的键名报错 */
    private fun keySpec(value: Any?): KeySpec? {
        if (isEmpty(value)) return null
        val spec = KeySpec.parse(text(value))
        if (!spec.isValid) throw Context.reportRuntimeError("认不出的按键 '${text(value)}'（写法同 keys.yml，如 1、a、f5、enter、esc、ctrl+s）")
        return spec
    }

    private fun setText(value: Any?) {
        val holder = widget as? ITextHolder ?: unsupported("text")
        holder.text = text(value)
        // 脚本接管这段文字：变量刷新不再按模板覆盖它
        PlaceholderStore.release(widget)
        ScriptRuntime.markDirty(widget)
    }

    /** tabs 的 `selected`：按 tab 的 id（没写 id 的按序号）选中，不触发 change */
    private fun setSelected(value: Any?) {
        val tabs = widget as? TabsWidgetImpl ?: unsupported("selected")
        val key = text(value)
        val tab = tabs.find(key) ?: throw Context.reportRuntimeError("没有键为 '$key' 的 tab")
        tabs.select(tab, byUser = false)
        ScriptRuntime.markDirty(widget)
    }

    private fun setSize(width: Int? = null, height: Int? = null, keepWidth: Boolean = false, keepHeight: Boolean = false) {
        val w = if (keepWidth) LayoutOverrides.width(widget) else width
        val h = if (keepHeight) LayoutOverrides.height(widget) else height
        LayoutOverrides.put(widget, w, h)
        ScriptRuntime.markDirty(widget)
    }

    private fun style(): StyleHandle = styleHandle ?: StyleHandle(widget).also {
        it.parentScope = ScriptEngine.shared
        it.prototype = StyleHandle.prototypeObject
        styleHandle = it
    }

    /** 组件在屏幕上的区域（GUI 坐标）：{x, y, width, height} */
    private fun rect(): Scriptable {
        val cx = Context.getCurrentContext()
        val box = WidgetGeometry.box(widget)
        val obj = cx.newObject(ScriptEngine.shared)
        obj.put("x", obj, WidgetGeometry.absoluteX(widget))
        obj.put("y", obj, WidgetGeometry.absoluteY(widget))
        obj.put("width", obj, box.width)
        obj.put("height", obj, box.height)
        return obj
    }

    private fun children(): Scriptable {
        val cx = Context.getCurrentContext()
        // tabs 只列出 tab，内部的标签栏不给脚本
        val widgets = if (widget is TabsWidgetImpl) widget.tabs else widget.getChildren().filterIsInstance<IWidget>()
        val list = widgets.map { of(it) }
        return cx.newArray(ScriptEngine.shared, list.toTypedArray<Any?>())
    }

    // endregion

    // region 事件

    private fun on(event: String, fn: Function, script: ScreenScript) {
        val key = event.lowercase()
        val list = listeners[key] ?: run {
            bridge(key)
            mutableListOf<ScriptRuntime.Listener>().also { listeners[key] = it }
        }
        list.add(ScriptRuntime.Listener(script, fn))
    }

    private fun off(event: String, fn: Function?) {
        val list = listeners[event.lowercase()] ?: return
        if (fn == null) list.clear() else list.removeAll { it.fn === fn }
    }

    /**
     * 组件的处理器列表只能加不能删，所以每种事件只挂一个桥，增删都在 [listeners] 里做。
     * 能挂哪些事件由组件自己声明（[IWidget.events]：基础事件 + 该控件的扩展事件）。
     */
    private fun bridge(event: String) {
        val type = widget.events.firstOrNull { it.name == event } ?: throw Context.reportRuntimeError(
            "${widget.widgetType} 组件没有 '$event' 事件，可用: ${widget.events.joinToString { it.name }}"
        )
        @Suppress("UNCHECKED_CAST")
        widget.on(type as EventType<Any>) { payload -> dispatch(event, payload) }
    }

    /** 载荷按类型交给脚本：鼠标、键盘事件包成事件对象（consume 写回载荷），无载荷不带参数，其余原样传 */
    private fun dispatch(event: String, payload: Any) {
        val list = listeners[event]?.toList() ?: return
        if (list.isEmpty()) return
        val args: Array<Any?> = when (payload) {
            is MouseEvent -> arrayOf(MouseEventObject(payload, this))
            is KeyPressEvent -> arrayOf(KeyEventObject(payload))
            is Unit -> emptyArray()
            else -> arrayOf(payload)
        }
        list.forEach { ScriptRuntime.invokeListener(it, this, *args) }
    }

    // endregion

    // region 组件树

    private fun find(id: String): WidgetHandle? = findWidget(widget, id)?.let { of(it) }

    private fun insert(child: WidgetHandle, index: Int?) {
        val panel = widget as? PanelWidgetImpl ?: throw Context.reportRuntimeError("只有 panel / div 能放子组件")
        val target = child.widget
        if (isInternal(target)) throw Context.reportRuntimeError("tabs 的内部组件不能移动")
        if (panel is TabListWidgetImpl) throw Context.reportRuntimeError("标签栏不能直接放组件，往 tabs 里放 tab")
        if (isWithin(panel, target)) throw Context.reportRuntimeError("不能把组件放进它自己或它的子组件里")
        if (panel is TabsWidgetImpl) {
            // index 按 tab 计（不算内部的标签栏），标签头随 tab 一起放进标签栏
            val tab = target as? TabWidgetImpl ?: throw Context.reportRuntimeError("tabs 里只能放 tab")
            panel.addTab(tab, index)
            ScriptRuntime.markDirty(panel)
            return
        }
        if (target is TabWidgetImpl) throw Context.reportRuntimeError("tab 只能放进 tabs")
        (target.parent as? PanelWidgetImpl)?.let { old ->
            old.children.remove(target)
            ScriptRuntime.markDirty(old)
        }
        target.parent = panel
        if (index == null || index !in 0..panel.children.size) panel.children.add(target) else panel.children.add(index, target)
        ScriptRuntime.markDirty(panel)
    }

    // endregion

    companion object {

        private val PROPERTIES = setOf(
            "id", "type", "screen", "text", "tooltip", "texture", "value", "placeholder", "action", "focused",
            "password", "key", "hovered", "visible", "display", "width", "height", "rect", "style", "parent", "children",
            "selected", "disabled", "header",
            "entity", "rotate", "yaw", "pitch", "scale", "present",
            "scrollTop", "scrollLeft", "scrollHeight", "scrollWidth", "clientHeight", "clientWidth"
        )

        fun of(widget: IWidget): WidgetHandle {
            val base = widget as? BaseWidget
            (base?.scriptHandle as? WidgetHandle)?.let { return it }
            val handle = WidgetHandle(widget)
            handle.parentScope = ScriptEngine.shared
            handle.prototype = prototypeObject
            base?.scriptHandle = handle
            return handle
        }

        /**
         * 把 [widget] 移出组件树：结束指向它的鼠标捕获、悬停与输入焦点，再从父容器摘下。
         * tab 连同标签栏里的标签头一起摘，删的是选中的就改选相邻的。
         */
        fun detach(widget: IWidget) {
            val parent = widget.parent as? PanelWidgetImpl ?: return
            EventDispatcher.forget(widget)
            FocusManager.focused?.let { if (isWithin(it, widget)) FocusManager.blur() }
            if (parent is TabsWidgetImpl && widget is TabWidgetImpl) {
                EventDispatcher.forget(widget.header)
                FocusManager.focused?.let { if (isWithin(it, widget.header)) FocusManager.blur() }
                parent.removeTab(widget)
            } else {
                parent.children.remove(widget)
                widget.parent = null
            }
            ScriptRuntime.markDirty(parent)
        }

        /** tabs 自己维护的组件（标签栏、指示器、标签头）：脚本不能删也不能挪 */
        private fun isInternal(widget: IWidget): Boolean =
            widget is TabListWidgetImpl || widget is TabIndicatorWidgetImpl || widget is TabHeaderWidgetImpl

        fun findWidget(widget: IWidget, id: String): IWidget? {
            if (widget.id == id) return widget
            for (child in widget.getChildren()) {
                if (child is IWidget) findWidget(child, id)?.let { return it }
            }
            return null
        }

        /** [widget] 是 [ancestor] 本身或在它的子树里 */
        fun isWithin(widget: IWidget, ancestor: IWidget): Boolean {
            var current: IWidget? = widget
            while (current != null) {
                if (current === ancestor) return true
                current = current.parent as? IWidget
            }
            return false
        }

        private fun isEmpty(value: Any?): Boolean =
            value == null || Undefined.isUndefined(value) || (value is CharSequence && value.isEmpty())

        private fun text(value: Any?): String = if (value == null || Undefined.isUndefined(value)) "" else Context.toString(value)

        private fun finite(property: String, value: Any?): Float {
            val number = Context.toNumber(value)
            if (!number.isFinite()) throw Context.reportRuntimeError("$property 必须是数字")
            return number.toFloat()
        }

        private fun unsupported(property: String): Nothing =
            throw Context.reportRuntimeError("这个组件没有 '$property' 属性")

        private fun self(thisObj: Scriptable?): WidgetHandle =
            thisObj as? WidgetHandle ?: throw Context.reportRuntimeError("只能在组件上调用")

        private fun handleArg(args: Array<Any?>, index: Int): WidgetHandle =
            args.getOrNull(index) as? WidgetHandle ?: throw Context.reportRuntimeError("参数 ${index + 1} 必须是组件")

        /** 所有组件句柄共用的方法 */
        val prototypeObject: ScriptableObject by lazy {
            ScriptEngine.withContext(ScriptEngine.LOAD_BUDGET_MS) { _ ->
                val proto = object : ScriptableObject() {
                    override fun getClassName(): String = "WidgetPrototype"
                }
                proto.parentScope = ScriptEngine.shared
                proto.prototype = ScriptableObject.getObjectPrototype(ScriptEngine.shared)
                fun method(name: String, arity: Int, body: (WidgetHandle, Array<Any?>) -> Any?) {
                    val fn = LambdaFunction(ScriptEngine.shared, name, arity, SerializableCallable { _, _, thisObj, args ->
                        body(self(thisObj), args)
                    })
                    proto.defineProperty(name, fn, ScriptableObject.DONTENUM or ScriptableObject.READONLY or ScriptableObject.PERMANENT)
                }
                method("on", 2) { self, args ->
                    val script = ScriptRuntime.current ?: throw Context.reportRuntimeError("只能在界面脚本里调用")
                    val fn = args.getOrNull(1) as? Function ?: throw Context.reportRuntimeError("on 的第二个参数必须是函数")
                    self.on(text(args.getOrNull(0)), fn, script)
                    self
                }
                method("off", 2) { self, args ->
                    self.off(text(args.getOrNull(0)), args.getOrNull(1) as? Function)
                    self
                }
                method("find", 1) { self, args -> self.find(text(args.getOrNull(0))) }
                method("append", 1) { self, args ->
                    self.insert(handleArg(args, 0), null)
                    args[0]
                }
                method("insert", 2) { self, args ->
                    self.insert(handleArg(args, 1), Context.toNumber(args.getOrNull(0)).toInt())
                    args[1]
                }
                method("remove", 0) { self, _ ->
                    if (isInternal(self.widget)) throw Context.reportRuntimeError("tabs 的内部组件不能删除")
                    detach(self.widget)
                    self
                }
                method("clear", 0) { self, _ ->
                    val children = when (val widget = self.widget) {
                        is TabsWidgetImpl -> widget.tabs
                        is TabListWidgetImpl -> throw Context.reportRuntimeError("tabs 的内部组件不能删除")
                        is PanelWidgetImpl -> widget.children.toList()
                        else -> emptyList()
                    }
                    children.forEach { detach(it) }
                    self
                }
                method("click", 0) { self, _ ->
                    self.widget.dispatchClick(MouseEvent(0, 0, target = self.widget))
                    Undefined.instance
                }
                method("focus", 0) { self, _ ->
                    (self.widget as? InputWidgetImpl)?.let { FocusManager.focus(it) }
                    Undefined.instance
                }
                method("blur", 0) { self, _ ->
                    if (FocusManager.focused === self.widget) FocusManager.blur()
                    Undefined.instance
                }
                method("scrollIntoView", 0) { self, _ ->
                    ScriptRuntime.flushIfDirty(self.widget)
                    Scrolling.scrollIntoView(self.widget)
                    Undefined.instance
                }
                proto.sealObject()
                proto
            }
        }
    }
}

/** `widget.style`：按样式名读写（`font-size` 或 `fontSize` 都行），也可以 `style.set(名, 值)` */
internal class StyleHandle(private val widget: IWidget) : ScriptableObject() {

    override fun getClassName(): String = "Style"

    /** 配置那一层的样式：标签头这类按状态叠样式的组件，叠出来的结果不能写回去，否则状态样式会被固化 */
    private var base: StyleRule
        get() = (widget as? StatefulStyle)?.baseStyle ?: widget.style
        set(value) {
            if (widget is StatefulStyle) widget.baseStyle = value else widget.style = value
        }

    override fun get(name: String, start: Scriptable): Any? {
        val property = resolve(name) ?: return super.get(name, start)
        return base.get(property) ?: Undefined.instance
    }

    override fun has(name: String, start: Scriptable): Boolean = resolve(name) != null || super.has(name, start)

    override fun put(name: String, start: Scriptable, value: Any?) {
        set(resolve(name) ?: throw unknown(name), value)
    }

    override fun getIds(): Array<Any> = base.properties.keys.map { it.key as Any }.toTypedArray()

    /** 写一个样式；null / undefined 删掉它（回到默认） */
    fun set(property: StyleProperty, value: Any?) {
        val current = base
        base = if (value == null || Undefined.isUndefined(value)) {
            current.copy(properties = current.properties - property)
        } else {
            val json = JsonObject()
            when (value) {
                is Boolean -> json.addProperty(property.key, value)
                is Number -> json.addProperty(property.key, value.toDouble())
                else -> json.addProperty(property.key, Context.toString(value))
            }
            current.merge(StyleRule.fromJson(json))
        }
        ScriptRuntime.markDirty(widget)
    }

    /** `widget.style = {...}`：逐个写入 */
    fun assign(values: Scriptable) {
        for (id in values.ids) {
            val key = id.toString()
            set(resolve(key) ?: throw unknown(key), ScriptableObject.getProperty(values, key))
        }
    }

    companion object {

        fun resolve(name: String): StyleProperty? =
            StyleProperty.fromKey(name) ?: StyleProperty.fromKey(name.replace(CAMEL) { "-" + it.value.lowercase() })

        private val CAMEL = Regex("[A-Z]")

        private fun unknown(name: String) = Context.reportRuntimeError("未知的样式 '$name'")

        val prototypeObject: ScriptableObject by lazy {
            ScriptEngine.withContext(ScriptEngine.LOAD_BUDGET_MS) { _ ->
                val proto = object : ScriptableObject() {
                    override fun getClassName(): String = "StylePrototype"
                }
                proto.parentScope = ScriptEngine.shared
                proto.prototype = ScriptableObject.getObjectPrototype(ScriptEngine.shared)
                fun method(name: String, arity: Int, body: (StyleHandle, Array<Any?>) -> Any?) {
                    val fn = LambdaFunction(ScriptEngine.shared, name, arity, SerializableCallable { _, _, thisObj, args ->
                        body(thisObj as? StyleHandle ?: throw Context.reportRuntimeError("只能在 style 上调用"), args)
                    })
                    proto.defineProperty(name, fn, ScriptableObject.DONTENUM or ScriptableObject.READONLY or ScriptableObject.PERMANENT)
                }
                method("get", 1) { self, args ->
                    val key = Context.toString(args.getOrNull(0))
                    self.base.get(resolve(key) ?: throw unknown(key)) ?: Undefined.instance
                }
                method("set", 2) { self, args ->
                    val key = Context.toString(args.getOrNull(0))
                    self.set(resolve(key) ?: throw unknown(key), args.getOrNull(1))
                    self
                }
                method("remove", 1) { self, args ->
                    val key = Context.toString(args.getOrNull(0))
                    self.set(resolve(key) ?: throw unknown(key), null)
                    self
                }
                proto.sealObject()
                proto
            }
        }
    }
}

/**
 * 鼠标事件：坐标相对 [currentTarget]（挂着处理器的组件）的区域，拖动带 dx / dy，滚轮带 scrollX / scrollY（向上为正）；
 * `target` 是最初命中的组件（冒泡到父组件时与 currentTarget 不同）。`consume()` 拦下后续处理（冒泡、按钮的 action、原版的处理）
 */
internal class MouseEventObject(private val event: MouseEvent, private val currentTarget: WidgetHandle) : ScriptableObject() {

    override fun getClassName(): String = "MouseEvent"

    override fun get(name: String, start: Scriptable): Any? = when (name) {
        "x" -> event.x
        "y" -> event.y
        "button" -> event.button
        "dx" -> event.deltaX
        "dy" -> event.deltaY
        "scrollX" -> event.scrollX
        "scrollY" -> event.scrollY
        "consumed" -> event.consumed
        "target" -> (event.target as? IWidget)?.let { WidgetHandle.of(it) } ?: currentTarget
        "currentTarget" -> currentTarget
        "consume" -> CONSUME
        else -> super.get(name, start)
    }

    init {
        parentScope = ScriptEngine.shared
    }

    companion object {
        private val CONSUME: LambdaFunction by lazy {
            ScriptEngine.withContext(ScriptEngine.LOAD_BUDGET_MS) { _ ->
                LambdaFunction(ScriptEngine.shared, "consume", 0, SerializableCallable { _, _, thisObj, _ ->
                    (thisObj as? MouseEventObject)?.event?.consume()
                    Undefined.instance
                })
            }
        }
    }
}
