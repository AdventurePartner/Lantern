package org.lantern.uix.script

import org.lwjgl.glfw.GLFW
import org.mozilla.javascript.LambdaFunction
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject
import org.mozilla.javascript.SerializableCallable
import org.mozilla.javascript.Undefined

/**
 * `ui.on('keydown', e => …)` 的事件对象：[key] 是与按钮 `key` / keys.yml 同一套写法的键名（认不出的键为空串），
 * `code` 是 GLFW 键码；`e.consume()` 后不再触发按钮快捷键，也不交给原版（例如 ESC 不关闭界面）。
 */
internal class KeyEventObject(private val key: String, private val code: Int, private val modifiers: Int) : ScriptableObject() {

    var consumed = false
        private set

    override fun getClassName(): String = "KeyEvent"

    override fun get(name: String, start: Scriptable): Any? = when (name) {
        "key" -> key
        "code" -> code
        "shift" -> modifiers and GLFW.GLFW_MOD_SHIFT != 0
        "ctrl" -> modifiers and GLFW.GLFW_MOD_CONTROL != 0
        "alt" -> modifiers and GLFW.GLFW_MOD_ALT != 0
        "consumed" -> consumed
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
                    (thisObj as? KeyEventObject)?.consumed = true
                    Undefined.instance
                })
            }
        }
    }
}
