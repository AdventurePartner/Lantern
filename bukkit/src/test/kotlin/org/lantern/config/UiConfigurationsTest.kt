package org.lantern.config

import com.google.gson.JsonObject
import org.bukkit.configuration.file.YamlConfiguration
import java.io.File
import java.io.StringReader
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * screens/huds yml 里 text / tooltip 的多行写法：列表与 `|` 块都要变成带 `\n` 的字符串下发，
 * 单行字符串原样保留。用真实 YamlConfiguration 加载，覆盖根节点（ConfigurationSection）
 * 与 children（原始 Map）两条解析路径。
 */
class UiConfigurationsTest {

    private val yaml = """
        id: multiline
        screen-type: gui
        root:
          type: text
          text:
            - "第一行"
            - "第二行"
          tooltip: "单行提示"
          children:
            - type: text
              text: |-
                块第一行
                块第二行
              tooltip:
                - "§e标题"
                - ""
                - "说明"
            - type: button
              text: "确认"
              tooltip: |-
                按下后
                关闭界面
    """.trimIndent()

    private fun parse(): JsonObject {
        val config = YamlConfiguration.loadConfiguration(StringReader(yaml))
        return UiConfigurations.parseScreen(config)
    }

    @Test
    fun `root section list text joins lines`() {
        val root = parse().getAsJsonObject("root")
        assertEquals("第一行\n第二行", root.get("text").asString)
        assertEquals("单行提示", root.get("tooltip").asString)
    }

    @Test
    fun `child block text and list tooltip become multi-line strings`() {
        val children = parse().getAsJsonObject("root").getAsJsonArray("children")
        val text = children[0].asJsonObject
        assertEquals("块第一行\n块第二行", text.get("text").asString)
        assertEquals("§e标题\n\n说明", text.get("tooltip").asString)

        val button = children[1].asJsonObject
        assertEquals("确认", button.get("text").asString)
        assertEquals("按下后\n关闭界面", button.get("tooltip").asString)
    }

    @Test
    fun `text value keeps scalars and joins lists`() {
        assertEquals(null, UiConfigurations.textValue(null))
        assertEquals("42", UiConfigurations.textValue(42))
        assertEquals("a\n\nc", UiConfigurations.textValue(listOf("a", null, "c")))
    }

    @Test
    fun `script list mixes files and inline code in order`() = withScriptRoot { root ->
        File(root, "lib").mkdirs()
        File(root, "lib/common.js").writeText("var shared = 1;", Charsets.UTF_8)
        File(root, "shop.js").writeText("ui.on('open', () => {});", Charsets.UTF_8)
        val warnings = mutableListOf<String>()

        val scripts = parseYaml(
            """
            id: shop
            screen-type: gui
            script:
              - lib/common.js
              - shop.js
              - |
                console.log('inline')
            root:
              type: panel
            """.trimIndent(),
            warnings
        ).getAsJsonArray("scripts")

        assertEquals(listOf("lib/common.js", "shop.js", "shop#inline3"), scripts.map { it.asJsonObject.get("name").asString })
        assertEquals("var shared = 1;", scripts[0].asJsonObject.get("source").asString)
        assertEquals("console.log('inline')\n", scripts[2].asJsonObject.get("source").asString)
        assertTrue(warnings.isEmpty())
    }

    @Test
    fun `single inline script is named after the screen`() = withScriptRoot {
        val scripts = parseYaml("id: hud\nscript: \"ui.on('tick', () => {})\"\nroot:\n  type: panel", mutableListOf())
            .getAsJsonArray("scripts")
        assertEquals("hud#inline", scripts[0].asJsonObject.get("name").asString)
    }

    @Test
    fun `script files outside the scripts directory are refused`() = withScriptRoot { root ->
        File(root.parentFile, "secret.js").writeText("x", Charsets.UTF_8)
        val warnings = mutableListOf<String>()

        val screen = parseYaml("id: bad\nscript:\n  - ../secret.js\n  - missing.js\nroot:\n  type: panel", warnings)

        assertNull(screen.get("scripts"))
        assertEquals(2, warnings.size)
        assertNull(UiConfigurations.resolveScriptFile(root, "/etc/passwd.js"))
        assertNull(UiConfigurations.resolveScriptFile(root, "C:/Windows/evil.js"))
    }

    @Test
    fun `action outside button and on-change outside input are warned but still sent`() {
        val warnings = mutableListOf<String>()

        val root = parseYaml(
            """
            id: zcd_skin
            screen-type: overlay
            root:
              type: panel
              action: "close"
              children:
                - type: image
                  id: btn1
                  texture: "lantern:textures/ui/gui/chuansong.png"
                  action: "script:btn1"
                - type: button
                  id: ok
                  action: "close"
                - type: input
                  on-change: "command:say hi"
                - type: text
                  on-change: "command:say hi"
            """.trimIndent(),
            warnings
        ).getAsJsonObject("root")

        assertEquals(3, warnings.size)
        assertTrue(warnings[0].contains("panel 节点") && warnings[0].contains("action"))
        assertTrue(warnings[1].contains("image 节点（id: btn1）") && warnings[1].contains("type: button"))
        assertTrue(warnings[2].contains("text 节点") && warnings[2].contains("on-change"))
        // 下发内容不变
        assertEquals("script:btn1", root.getAsJsonArray("children")[0].asJsonObject.get("action").asString)
    }

    @Test
    fun `gui backdrop and close-on-esc are sent only when set`() {
        val screen = parseYaml("id: register\nscreen-type: gui\nbackdrop: none\nclose-on-esc: false\nroot:\n  type: panel", mutableListOf())
        assertEquals("none", screen.get("backdrop").asString)
        assertEquals(false, screen.get("close-on-esc").asBoolean)

        val plain = parseYaml("id: plain\nscreen-type: gui\nroot:\n  type: panel", mutableListOf())
        assertNull(plain.get("backdrop"))
        assertNull(plain.get("close-on-esc"))
    }

    @Test
    fun `button key is sent on both parse paths and warned elsewhere`() {
        val warnings = mutableListOf<String>()

        val root = parseYaml(
            """
            id: keys
            screen-type: gui
            root:
              type: button
              key: 1
              children:
                - type: button
                  key: "ctrl+s"
                - type: text
                  key: "2"
            """.trimIndent(),
            warnings
        ).getAsJsonObject("root")

        assertEquals("1", root.get("key").asString)
        assertEquals("ctrl+s", root.getAsJsonArray("children")[0].asJsonObject.get("key").asString)
        assertEquals(1, warnings.size)
        assertTrue(warnings[0].contains("text 节点") && warnings[0].contains("key"))
    }

    @Test
    fun `input password is sent on both parse paths and warned elsewhere`() {
        val warnings = mutableListOf<String>()

        val root = parseYaml(
            """
            id: login
            screen-type: gui
            root:
              type: input
              password: true
              children:
                - type: input
                  password: true
                - type: text
                  password: true
            """.trimIndent(),
            warnings
        ).getAsJsonObject("root")

        assertEquals(true, root.get("password").asBoolean)
        assertEquals(true, root.getAsJsonArray("children")[0].asJsonObject.get("password").asBoolean)
        assertEquals(1, warnings.size)
        assertTrue(warnings[0].contains("text 节点") && warnings[0].contains("password"))
    }

    private fun parseYaml(text: String, warnings: MutableList<String>): JsonObject {
        val config = YamlConfiguration.loadConfiguration(StringReader(text))
        return UiConfigurations.parseScreen(config) { warnings.add(it) }
    }

    private fun withScriptRoot(block: (File) -> Unit) {
        val base = Files.createTempDirectory("lantern-scripts").toFile()
        val root = File(base, "scripts").also { it.mkdirs() }
        val previous = UiConfigurations.scriptRoot
        UiConfigurations.scriptRoot = root
        try {
            block(root)
        } finally {
            UiConfigurations.scriptRoot = previous
            base.deleteRecursively()
        }
    }
}
