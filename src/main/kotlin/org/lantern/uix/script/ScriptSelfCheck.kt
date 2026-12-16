package org.lantern.uix.script

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.lantern.Lantern
import org.lantern.internal.parser.UiParser
import org.lantern.uix.style.Display
import org.lantern.uix.style.StyleProperty
import org.lantern.uix.widget.tabs.TabWidgetImpl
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
        return results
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

    private const val SCREEN_ID = "lantern_selfcheck"
}
