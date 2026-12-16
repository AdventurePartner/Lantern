package org.lantern.uix.script

import org.lantern.internal.util.KeySpec
import org.lantern.uix.event.KeyPressEvent
import org.lwjgl.glfw.GLFW
import org.mozilla.javascript.LambdaFunction
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject
import org.mozilla.javascript.SerializableCallable
import org.mozilla.javascript.Undefined

/**
 * 键盘事件对象（`ui.on('keydown' / 'keyup')`、输入框的 `keydown`）：`key` 是与按钮 `key` / keys.yml 同一套写法的键名
 * （认不出的键为空串），`code` 是 GLFW 键码。`e.consume()` 写回 [event]：界面的 keydown 不再触发按钮快捷键、
 * 也不交给原版（例如 ESC 不关闭界面）；输入框的 keydown 不再做默认编辑。
 */
internal class KeyEventObject(private val event: KeyPressEvent) : ScriptableObject() {

    override fun getClassName(): String = "KeyEvent"

    override fun get(name: String, start: Scriptable): Any? = when (name) {
        "key" -> KeySpec.nameOf(event.keyCode) ?: ""
        "code" -> event.keyCode
        "shift" -> event.modifiers and GLFW.GLFW_MOD_SHIFT != 0
        "ctrl" -> event.modifiers and GLFW.GLFW_MOD_CONTROL != 0
        "alt" -> event.modifiers and GLFW.GLFW_MOD_ALT != 0
        "consumed" -> event.consumed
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
                    (thisObj as? KeyEventObject)?.event?.consume()
                    Undefined.instance
                })
            }
        }
    }
}
