package org.lantern.uix.script

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.lantern.Lantern
import org.lantern.internal.parser.UiParser
import org.lantern.internal.placeholder.PlaceholderStore
import org.lantern.uix.event.EventDispatcher
import org.lantern.uix.event.MouseEvent
import org.lantern.uix.input.FocusManager
import org.lantern.uix.interaction.Scrollbars
import org.lantern.uix.layout.LayoutCache
import org.lantern.uix.layout.WidgetGeometry
import org.lantern.uix.style.Display
import org.lantern.uix.style.StyleProperty
import org.lantern.uix.widget.IWidget
import org.lantern.uix.widget.entity.EntityWidgetImpl
import org.lantern.uix.widget.input.InputWidgetImpl
import org.lantern.uix.widget.panel.PanelWidgetImpl
import org.lantern.uix.widget.tabs.TabWidgetImpl
import org.lwjgl.glfw.GLFW
import org.mozilla.javascript.RhinoException
import org.mozilla.javascript.ScriptableObject

/**
 * 脚本引擎自检，JVM 参数 `-Dlantern.script.selfcheck=true` 时在第一个客户端 tick 跑一次：
 * 确认 Rhino 在当前加载器（Fabric / Forge / NeoForge 的模块层）里能加载，沙箱限制都生效。
 * 升级 Rhino、换加载器版本后在 dev 客户端里跑一遍，日志里逐项 PASS / FAIL。
 */
internal object ScriptSelfCheck {

    fun runIfRequested() {
        if (System.getProperty("lantern.script.selfcheck") != "true") return
        val results = runCatching { run() }.getOrElse {
            Lantern.logger.error("[Lantern/Script] 自检无法运行（Rhino 没能加载？）", it)
            return
        }
        val failed = results.count { !it.second }
        results.forEach { (name, ok) -> Lantern.logger.info("[Lantern/Script] selfcheck {} {}", if (ok) "PASS" else "FAIL", name) }
        Lantern.logger.info("[Lantern/Script] selfcheck done: {} passed, {} failed", results.size - failed, failed)
    }

    private fun run(): List<Pair<String, Boolean>> {
        val results = mutableListOf<Pair<String, Boolean>>()
        fun check(name: String, block: () -> Boolean) {
            results.add(name to runCatching(block).getOrElse {
                Lantern.logger.warn("[Lantern/Script] selfcheck {} threw {}", name, ScriptEngine.describe(it))
                false
            })
        }
        fun eval(source: String): Any? = ScriptEngine.evaluate(ScriptEngine.newScope(), source, "selfcheck")
        fun throwsRhino(source: String): Boolean = try {
            eval(source)
            false
        } catch (_: RhinoException) {
            true
        }

        check("es6 arrow / let / template") { eval("let a = [1, 2, 3].map(x => x * 2); `\${a.join(',')}`") == "2,4,6" }
        check("es2020 ?? and ?.") { eval("var o = {a: null}; (o.a?.b ?? 'ok')") == "ok" }
        check("regexp") { eval("/a(b+)/.exec('xabbb')[1]") == "bbb" }
        check("json round trip") { eval("JSON.stringify(JSON.parse('{\"k\":[1,true,\"s\"]}'))") == "{\"k\":[1,true,\"s\"]}" }
        check("no java / Packages") {
            eval("typeof java === 'undefined' && typeof Packages === 'undefined' && typeof JavaImporter === 'undefined'") == true
        }
        check("builtins sealed") { throwsRhino("Object.prototype.polluted = 1") }
        check("scopes isolated") {
            eval("var leaked = 1")
            eval("typeof leaked") == "undefined"
        }
        check("stack depth limited") { throwsRhino("function f() { return f() + 1 } f()") }
        check("infinite loop interrupted") {
            try {
                eval("while (true) {}")
                false
            } catch (_: ScriptEngine.ScriptTimeout) {
                true
            }
        }
        check("timeout not catchable") {
            try {
                eval("try { while (true) {} } catch (e) { 'caught' }")
                false
            } catch (_: ScriptEngine.ScriptTimeout) {
                true
            }
        }
        check("ui api end to end") { apiRoundTrip() }
        check("tabs end to end") { tabsRoundTrip() }
        check("events end to end") { eventsRoundTrip() }
        check("scroll end to end") { scrollRoundTrip() }
        check("entity end to end") { entityRoundTrip() }
        return results
    }

    /**
     * 滚动容器：定高列里 flex-grow 的列表压到剩余高度；滚轮在子组件上冒泡到列表滚一格（scroll 事件）、
     * 滚到顶再往上不消费、处理器 consume 后不滚；脚本写 scrollTop 夹在范围里且不触发 scroll；
     * 滚动后点击命中滚上来的那一行；按在轨道空白处跳过去、拖滑块滚回来；scrollIntoView 就近对齐；
     * 处理器里加了组件后马上读写滚动范围拿到的是重排后的值
     */
    private fun scrollRoundTrip(): Boolean {
        val script = """
            var log = [];
            var list = ui.find('list');
            var blocking = false;
            list.on('scroll', () => log.push('scroll:' + list.scrollTop));
            list.on('click', (e) => log.push('click:' + e.target.id));
            list.on('wheel', (e) => { if (blocking) e.consume(); });
            ui.find('head').on('click', () => {
                list.append(ui.create({ type: 'button', id: 'r10', text: '10', style: { height: 20 } }));
                list.scrollTop = 99999;
                log.push('bottom:' + list.scrollTop + ',' + list.scrollHeight);
            });
            function measure() { return list.clientHeight + ',' + list.scrollHeight; }
            function block() { blocking = true; }
            function unblock() { blocking = false; }
            function top() { return '' + list.scrollTop; }
            function toBottom() { list.scrollTop = 99999; return '' + list.scrollTop; }
            function toTop() { list.scrollTop = 0; }
            function reveal(id) { ui.find(id).scrollIntoView(); return '' + list.scrollTop; }
            function result() { return log.join('|'); }
        """.trimIndent()
        val rows = (0 until 10).joinToString(",") { """{"type":"button","id":"r$it","text":"$it","style":{"height":20}}""" }
        val screen = JsonObject().apply {
            addProperty("id", SCREEN_ID)
            addProperty("screen-type", "hud")
            add("root", JsonParser.parseString(
                """{"type":"div","style":{"display":"flex","width":100,"height":100},"children":[
                    {"type":"div","id":"head","style":{"width":100,"height":20}},
                    {"type":"div","id":"list","style":{"display":"flex","flex-grow":1,"overflow-y":"auto","scroll-step":10},
                     "children":[$rows]}]}"""
            ))
            add("scripts", JsonArray().apply {
                add(JsonObject().apply {
                    addProperty("name", "selfcheck-scroll.js")
                    addProperty("source", script)
                })
            })
        }
        var root: IWidget? = null
        try {
            UiParser.parseScreens(JsonArray().apply { add(screen) }, null)
            val runtime = ScriptRuntime.script(SCREEN_ID) ?: return false
            root = runtime.root
            LayoutCache.getOrCompute(runtime.root, 320, 240)
            fun call(name: String, vararg args: Any): String = ScriptEngine.withContext(ScriptEngine.CALL_BUDGET_MS) { cx ->
                val fn = ScriptableObject.getProperty(runtime.scope, name) as org.mozilla.javascript.Function
                fn.call(cx, runtime.scope, runtime.scope, arrayOf(*args)).toString()
            }
            val list = WidgetHandle.findWidget(runtime.root, "list") as? PanelWidgetImpl ?: return false
            val row = WidgetHandle.findWidget(runtime.root, "r0") ?: return false
            val steps = mutableListOf<Any>()
            steps += call("measure")

            val wx = WidgetGeometry.absoluteX(row) + 1
            val wy = WidgetGeometry.absoluteY(row) + 1
            steps += EventDispatcher.wheel(runtime.root, wx, wy, 0.0, -1.0)
            steps += EventDispatcher.wheel(runtime.root, wx, wy, 0.0, 1.0)
            steps += EventDispatcher.wheel(runtime.root, wx, wy, 0.0, 1.0)
            call("block")
            steps += EventDispatcher.wheel(runtime.root, wx, wy, 0.0, -1.0)
            call("unblock")
            steps += call("top")
            steps += call("toBottom")

            // 滚到底后列表顶上是第 6 行
            val listX = WidgetGeometry.absoluteX(list)
            val listY = WidgetGeometry.absoluteY(list)
            EventDispatcher.pointerDown(runtime.root, listX + 1, listY + 1, 0)

            // 竖滚动条在列表内侧右边：按轨道最下面跳到底，再按住滑块往上拖一整段行程回到顶
            call("toTop")
            val box = WidgetGeometry.box(list)
            val barX = listX + box.width - 3
            val barLocalX = box.x + box.width - 3
            steps += EventDispatcher.pointerDown(runtime.root, barX, listY + box.height - 2, 0)
            EventDispatcher.cancelCapture()
            val grabY = box.height - 10
            val drag = Scrollbars.begin(list, box, barLocalX, box.y + grabY, barX, listY + grabY) ?: return false
            // 轨道 78、滑块 31，行程 47 对应 120
            Scrollbars.drag(drag, barX, listY + grabY - 47)
            Scrollbars.end(drag)

            steps += call("reveal", "r9")
            steps += call("reveal", "r2")

            val head = WidgetHandle.findWidget(runtime.root, "head") ?: return false
            EventDispatcher.pointerDown(runtime.root, WidgetGeometry.absoluteX(head) + 1, WidgetGeometry.absoluteY(head) + 1, 0)

            val actual = "${steps.joinToString("|")}|${call("result")}"
            val expected = "80,200|true|true|false|true|0|120|true|120|40|" +
                "scroll:10|scroll:0|click:r6|scroll:120|scroll:0|bottom:140,220"
            if (actual != expected) Lantern.logger.warn("[Lantern/Script] selfcheck scroll: expected {} got {}", expected, actual)
            return actual == expected
        } finally {
            root?.let { EventDispatcher.forget(it) }
            UiParser.resetAll()
        }
    }

    /**
     * 组件事件：没有的事件按控件类型报错（text 的报错只列基础事件）；从宿主侧真实分发——
     * 子组件上按两下冒泡到父组件（target / currentTarget、双击）、滚轮 consume、悬停 enter 与 move（相对坐标）、
     * 输入框 focus / keydown（consume 后不做默认处理）/ ESC 失焦
     */
    private fun eventsRoundTrip(): Boolean {
        val script = """
            var log = [];
            try { ui.find('t').on('input', () => {}); log.push('accepted'); }
            catch (e) { var m = String(e); log.push(m.indexOf('dblclick') >= 0 && m.indexOf('change') < 0 ? 'typed' : 'untyped'); }
            var p = ui.find('p');
            p.on('click', (e) => log.push('click:' + e.target.id + '/' + e.currentTarget.id));
            p.on('dblclick', (e) => log.push('dbl:' + e.target.id));
            p.on('wheel', (e) => { log.push('wheel:' + e.scrollY); e.consume(); });
            var t = ui.find('t');
            t.on('enter', (e) => log.push('enter:' + e.x + ',' + e.y));
            t.on('move', (e) => log.push('move:' + e.x + ',' + e.y));
            var i = ui.find('i');
            i.on('focus', () => log.push('focus'));
            i.on('blur', () => log.push('blur'));
            i.on('keydown', (e) => { log.push('key:' + e.key); if (e.key === 'up') e.consume(); });
            function result() { return log.join('|'); }
        """.trimIndent()
        val screen = JsonObject().apply {
            addProperty("id", SCREEN_ID)
            addProperty("screen-type", "hud")
            add("root", JsonParser.parseString(
                """{"type":"div","style":{"display":"flex"},"children":[
                    {"type":"panel","id":"p","style":{"width":80,"height":40},"children":[
                        {"type":"text","id":"t","text":"hi","style":{"x":10,"y":10}}]},
                    {"type":"input","id":"i","style":{"width":60,"height":20}}]}"""
            ))
            add("scripts", JsonArray().apply {
                add(JsonObject().apply {
                    addProperty("name", "selfcheck-events.js")
                    addProperty("source", script)
                })
            })
        }
        var root: IWidget? = null
        try {
            UiParser.parseScreens(JsonArray().apply { add(screen) }, null)
            val runtime = ScriptRuntime.script(SCREEN_ID) ?: return false
            root = runtime.root
            LayoutCache.getOrCompute(runtime.root, 320, 240)
            val text = WidgetHandle.findWidget(runtime.root, "t") ?: return false
            val input = WidgetHandle.findWidget(runtime.root, "i") as? InputWidgetImpl ?: return false
            val x = WidgetGeometry.absoluteX(text) + 1
            val y = WidgetGeometry.absoluteY(text) + 1
            EventDispatcher.pointerDown(runtime.root, x, y, 0)
            EventDispatcher.pointerDown(runtime.root, x, y, 0)
            val wheelConsumed = EventDispatcher.wheel(runtime.root, x, y, 0.0, 1.0)
            EventDispatcher.updateHover(runtime.root, x, y)
            EventDispatcher.updateHover(runtime.root, x + 1, y)
            FocusManager.focus(input)
            val upConsumed = FocusManager.handleKey(GLFW.GLFW_KEY_UP, 0)
            FocusManager.handleKey(GLFW.GLFW_KEY_ESCAPE, 0)
            val result = ScriptEngine.withContext(ScriptEngine.CALL_BUDGET_MS) { cx ->
                val fn = ScriptableObject.getProperty(runtime.scope, "result") as org.mozilla.javascript.Function
                fn.call(cx, runtime.scope, runtime.scope, emptyArray()).toString()
            }
            val actual = "$result|$wheelConsumed|$upConsumed|${FocusManager.focused == null}"
            val expected = "typed|click:t/p|click:t/p|dbl:t|wheel:1|enter:1,1|move:2,1|focus|key:up|key:esc|blur|true|true|true"
            if (actual != expected) Lantern.logger.warn("[Lantern/Script] selfcheck events: expected {} got {}", expected, actual)
            return actual == expected
        } finally {
            // 自检的组件不能留在悬停表、焦点与双击记录里
            root?.let { EventDispatcher.forget(it) }
            FocusManager.blur()
            UiParser.resetAll()
        }
    }

    /**
     * tabs：默认选中跳过禁用的、脚本写 selected 不触发 change、点标签头触发、点禁用的无效、
     * 增删 tab（删掉选中的改选相邻的）、内部组件不能删；再从宿主侧确认面板隐藏与标签头的状态样式
     */
    private fun tabsRoundTrip(): Boolean {
        val script = """
            var log = [];
            var t = ui.find('tabs');
            log.push(t.selected);
            var changes = [];
            t.on('change', (k) => changes.push(k));
            t.selected = 'b'; log.push(t.selected); log.push(changes.length);
            ui.find('a').header.click(); log.push(t.selected); log.push(changes.join(','));
            ui.find('z').header.click(); log.push(t.selected);
            log.push(ui.find('b').selected);
            var c = ui.create({ type: 'tab', id: 'c', title: 'C' });
            t.append(c); log.push(t.children.length); log.push(c.header.children.length);
            t.selected = 'c'; c.remove(); log.push(t.selected);
            try { ui.find('b').header.remove(); log.push('removed'); } catch (e) { log.push('blocked'); }
            var result = log.join('|');
        """.trimIndent()
        val screen = JsonObject().apply {
            addProperty("id", SCREEN_ID)
            addProperty("screen-type", "hud")
            add("root", JsonParser.parseString(
                """{"type":"div","style":{"display":"flex"},"children":[
                    {"type":"tabs","id":"tabs","children":[
                        {"type":"tab","id":"z","title":"Z","disabled":true},
                        {"type":"tab","id":"a","title":"A","children":[{"type":"text","text":"a"}]},
                        {"type":"tab","id":"b","header":[{"type":"text","text":"B"}]}]}]}"""
            ))
            add("scripts", JsonArray().apply {
                add(JsonObject().apply {
                    addProperty("name", "selfcheck-tabs.js")
                    addProperty("source", script)
                })
            })
        }
        try {
            UiParser.parseScreens(JsonArray().apply { add(screen) }, null)
            val runtime = ScriptRuntime.script(SCREEN_ID) ?: return false
            val result = ScriptEngine.withContext(ScriptEngine.CALL_BUDGET_MS) { _ ->
                ScriptableObject.getProperty(runtime.scope, "result").toString()
            }
            val tabA = WidgetHandle.findWidget(runtime.root, "a") as? TabWidgetImpl ?: return false
            val tabB = WidgetHandle.findWidget(runtime.root, "b") as? TabWidgetImpl ?: return false
            val host = listOf(
                Display.isNone(tabA),
                Display.isNone(tabB),
                tabB.header.style.getString(StyleProperty.COLOR),
                tabA.header.style.getString(StyleProperty.COLOR)
            ).joinToString("|")
            val actual = "$result|$host"
            val expected = "a|b|0|a|a|a|false|4|1|b|blocked|true|false|#FFFFFF|#A0A0A0"
            if (actual != expected) Lantern.logger.warn("[Lantern/Script] selfcheck tabs: expected {} got {}", expected, actual)
            return actual == expected
        } finally {
            UiParser.resetAll()
        }
    }

    /**
     * 走一遍真实的下发与宿主 API：解析一个带脚本的临时 HUD，脚本改文字与样式、增删组件、点按钮
     * （处理器先于 `script:` action），再推一条带数据的服务端消息，最后比对脚本记下的结果。
     * 只在标题画面的自检里跑，结束后清空界面状态
     */
    private fun apiRoundTrip(): Boolean {
        val script = """
            var received = null;
            server.on('selfcheck', (d) => { received = JSON.stringify(d); });
            var log = [];
            var t = ui.find('t');
            t.text = 'hello'; log.push(t.text);
            t.style.color = '#ff0000'; log.push(t.style.color);
            t.display = 'none'; log.push(t.display);
            var row = ui.create({ type: 'div', id: 'row', children: [{ type: 'text', text: 'c' }] });
            ui.root.append(row); log.push(ui.root.children.length);
            row.remove(); log.push(ui.root.children.length);
            var clicked = 0;
            ui.find('b').on('click', (e) => { clicked++; });
            function onB(button) { log.push('action:' + button.id); }
            ui.find('b').click(); log.push(clicked);
            clearTimeout(setTimeout(() => {}, 100));
            log.push(JSON.stringify(ui.placeholder('%x%')));
            log.push(typeof server.send('selfcheck', { a: 1 }));
            var result = log.join('|');
        """.trimIndent()
        val screen = JsonObject().apply {
            addProperty("id", SCREEN_ID)
            addProperty("screen-type", "hud")
            add("root", JsonParser.parseString(
                """{"type":"div","style":{"display":"flex"},"children":[
                    {"type":"text","id":"t","text":"a"},
                    {"type":"button","id":"b","text":"x","action":"script:onB"}]}"""
            ))
            add("scripts", JsonArray().apply {
                add(JsonObject().apply {
                    addProperty("name", "selfcheck.js")
                    addProperty("source", script)
                })
            })
        }
        try {
            UiParser.parseScreens(JsonArray().apply { add(screen) }, null)
            val scope = ScriptRuntime.script(SCREEN_ID)?.scope ?: return false
            // packet 24 的数据经 ScriptEngine.toJs 交给 server.on
            ScriptRuntime.onServerMessage(SCREEN_ID, "selfcheck", JsonParser.parseString("""{"a":[1,"s"]}"""))
            val result = ScriptEngine.withContext(ScriptEngine.CALL_BUDGET_MS) { _ ->
                "${ScriptableObject.getProperty(scope, "result")}|${ScriptableObject.getProperty(scope, "received")}"
            }
            val expected = "hello|#ff0000|none|3|2|action:b|1|null|boolean|{\"a\":[1,\"s\"]}"
            if (result != expected) Lantern.logger.warn("[Lantern/Script] selfcheck api: expected {} got {}", expected, result)
            return result == expected
        } finally {
            UiParser.resetAll()
        }
    }

    /**
     * 纸娃娃：没写宽高时默认 50×70；脚本读写 entity / rotate / yaw / pitch / scale，认不出的 rotate 与非数字报错；
     * entity 里的变量随界面变量刷新、脚本写过之后不再被覆盖；drag 模式按下就捕获鼠标，拖动改 yaw / pitch（俯仰有上限）。
     * 标题画面没有世界，present 恒为 false，实体本身画不画不在这里验
     */
    private fun entityRoundTrip(): Boolean {
        val script = """
            var log = [];
            var d = ui.find('d');
            log.push([d.entity, d.rotate, d.yaw, d.scale, d.width + 'x' + d.height].join(','));
            var c = ui.create({ type: 'entity' });
            ui.root.append(c);
            log.push([c.entity, c.rotate, c.width + 'x' + c.height, c.present].join(','));
            c.entity = '069a79f4-44e9-4726-a5be-fca90e38aaf5'; c.rotate = 'drag'; c.yaw = -45; c.pitch = 10; c.scale = 2;
            log.push([c.entity, c.rotate, c.yaw, c.pitch, c.scale].join(','));
            try { c.rotate = 'spin'; log.push('rotate accepted'); } catch (e) { log.push('rotate rejected'); }
            try { c.yaw = 'abc'; log.push('yaw accepted'); } catch (e) { log.push('yaw rejected'); }
            function placeholder() { return ui.find('p').entity; }
            function takeOver() { ui.find('p').entity = 'self'; }
            function angles() { return d.yaw + ',' + d.pitch; }
            var result = log.join('|');
        """.trimIndent()
        val screen = JsonObject().apply {
            addProperty("id", SCREEN_ID)
            addProperty("screen-type", "hud")
            add("root", JsonParser.parseString(
                """{"type":"div","style":{"display":"flex"},"children":[
                    {"type":"entity","id":"d","entity":"target","rotate":"drag","yaw":30,"scale":1.5},
                    {"type":"entity","id":"p","entity":"%t%"}]}"""
            ))
            add("scripts", JsonArray().apply {
                add(JsonObject().apply {
                    addProperty("name", "selfcheck-entity.js")
                    addProperty("source", script)
                })
            })
        }
        var root: IWidget? = null
        try {
            UiParser.parseScreens(JsonArray().apply { add(screen) }, null)
            val runtime = ScriptRuntime.script(SCREEN_ID) ?: return false
            root = runtime.root
            LayoutCache.getOrCompute(runtime.root, 320, 240)
            fun call(name: String): String = ScriptEngine.withContext(ScriptEngine.CALL_BUDGET_MS) { cx ->
                val fn = ScriptableObject.getProperty(runtime.scope, name) as org.mozilla.javascript.Function
                fn.call(cx, runtime.scope, runtime.scope, emptyArray()).toString()
            }
            val steps = mutableListOf<Any>()
            steps += ScriptEngine.withContext(ScriptEngine.CALL_BUDGET_MS) { _ ->
                ScriptableObject.getProperty(runtime.scope, "result").toString()
            }

            PlaceholderStore.update(SCREEN_ID, runtime.root, mapOf("%t%" to "Notch"))
            steps += call("placeholder")
            call("takeOver")
            PlaceholderStore.update(SCREEN_ID, runtime.root, mapOf("%t%" to "Jeb"))
            steps += call("placeholder")

            // 拖动：+20 / +40 像素按 1.5°/像素换算，俯仰夹在 45°
            val doll = WidgetHandle.findWidget(runtime.root, "d") as? EntityWidgetImpl ?: return false
            steps += EventDispatcher.pointerDown(
                runtime.root, WidgetGeometry.absoluteX(doll) + 5, WidgetGeometry.absoluteY(doll) + 5, 0
            )
            doll.dispatchPointerDrag(MouseEvent(5, 5, deltaX = 20, deltaY = 40))
            EventDispatcher.cancelCapture()
            steps += call("angles")

            val actual = steps.joinToString("|")
            val expected = "target,drag,30,1.5,50x70|self,mouse,50x70,false|" +
                "069a79f4-44e9-4726-a5be-fca90e38aaf5,drag,-45,10,2|rotate rejected|yaw rejected|" +
                "Notch|self|true|60,45"
            if (actual != expected) Lantern.logger.warn("[Lantern/Script] selfcheck entity: expected {} got {}", expected, actual)
            return actual == expected
        } finally {
            root?.let { EventDispatcher.forget(it) }
            UiParser.resetAll()
        }
    }

    private const val SCREEN_ID = "lantern_selfcheck"
}
