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

    @Test
    fun `style-ref list and space forms are sent as one space-joined string`() = withGlobalStyles("button", "button-danger") {
        val warnings = mutableListOf<String>()

        val root = parseYaml(
            """
            id: refs
            screen-type: gui
            styles:
              local-box:
                width: 10
            root:
              type: panel
              style-ref: [button, local-box]
              children:
                - type: button
                  style-ref: "button   button-danger"
                - type: text
                  style-ref: [local-box]
            """.trimIndent(),
            warnings
        ).getAsJsonObject("root")

        assertEquals("button local-box", root.get("style-ref").asString)
        val children = root.getAsJsonArray("children")
        assertEquals("button button-danger", children[0].asJsonObject.get("style-ref").asString)
        assertEquals("local-box", children[1].asJsonObject.get("style-ref").asString)
        assertTrue(warnings.isEmpty())
    }

    @Test
    fun `style-ref names missing from both global and local styles are warned but still sent`() = withGlobalStyles("button") {
        val warnings = mutableListOf<String>()

        val root = parseYaml(
            """
            id: shop
            screen-type: gui
            styles:
              "two words":
                width: 10
            root:
              type: panel
              style-ref: missing
              children:
                - type: button
                  id: buy
                  style-ref: [button, nope]
            """.trimIndent(),
            warnings
        ).getAsJsonObject("root")

        assertEquals(3, warnings.size)
        assertTrue(warnings[0].contains("two words") && warnings[0].contains("含空白"))
        assertTrue(warnings[1].contains("panel 节点") && warnings[1].contains("'missing'"))
        assertTrue(warnings[2].contains("button 节点（id: buy）") && warnings[2].contains("'nope'"))
        assertEquals("missing", root.get("style-ref").asString)
        assertEquals("button nope", root.getAsJsonArray("children")[0].asJsonObject.get("style-ref").asString)
    }

    @Test
    fun `global styles merge across files in file name order`() {
        val dir = Files.createTempDirectory("lantern-styles").toFile()
        try {
            File(dir, "b.yml").writeText("button:\n  background: \"#222222\"\n  height: 22\n", Charsets.UTF_8)
            File(dir, "a.yml").writeText(
                "button:\n  background: \"#111111\"\n  color: \"#ffffff\"\ncard: oops\n\"bad name\":\n  width: 1\n",
                Charsets.UTF_8
            )
            File(dir, "notes.txt").writeText("button:\n  width: 99\n", Charsets.UTF_8)
            val warnings = mutableListOf<String>()

            val styles = UiConfigurations.loadStyles(dir) { warnings.add(it) }

            assertEquals(setOf("button"), styles.keySet())
            val button = styles.getAsJsonObject("button")
            assertEquals("#222222", button.get("background").asString)
            assertEquals("#ffffff", button.get("color").asString)
            assertEquals(22, button.get("height").asInt)
            assertNull(button.get("width"))
            assertEquals(3, warnings.size)
            assertTrue(warnings[0].contains("a.yml") && warnings[0].contains("'card'"))
            assertTrue(warnings[1].contains("a.yml") && warnings[1].contains("'bad name'"))
            assertTrue(warnings[2].contains("a.yml 和 b.yml"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `tabs keys and header nodes are sent on both parse paths`() {
        val warnings = mutableListOf<String>()

        val root = parseYaml(
            """
            id: menu
            screen-type: gui
            root:
              type: tabs
              id: main
              selected: shop
              children:
                - type: tab
                  id: bag
                  header:
                    - { type: image, texture: "lantern:textures/ui/bag.png" }
                    - { type: text, text: "背包" }
                  children:
                    - { type: text, text: "内容" }
                - type: tab
                  id: shop
                  title: [ "商", "店" ]
                  disabled: true
            """.trimIndent(),
            warnings
        ).getAsJsonObject("root")

        assertEquals("shop", root.get("selected").asString)
        val tabs = root.getAsJsonArray("children")
        val bag = tabs[0].asJsonObject
        assertEquals(listOf("image", "text"), bag.getAsJsonArray("header").map { it.asJsonObject.get("type").asString })
        assertEquals("背包", bag.getAsJsonArray("header")[1].asJsonObject.get("text").asString)
        assertEquals(1, bag.getAsJsonArray("children").size())
        val shop = tabs[1].asJsonObject
        assertEquals("商\n店", shop.get("title").asString)
        assertEquals(true, shop.get("disabled").asBoolean)
        assertTrue(warnings.isEmpty(), warnings.toString())

        // 根节点（section 写法）上的 tab 键，header 写成单个节点
        val sectionWarnings = mutableListOf<String>()
        val tab = parseYaml(
            """
            id: lone
            root:
              type: tab
              title: "孤立"
              disabled: true
              header:
                type: text
                text: "头"
            """.trimIndent(),
            sectionWarnings
        ).getAsJsonObject("root")
        assertEquals("孤立", tab.get("title").asString)
        assertEquals(true, tab.get("disabled").asBoolean)
        assertEquals("头", tab.getAsJsonArray("header")[0].asJsonObject.get("text").asString)
        assertEquals(1, sectionWarnings.size)
        assertTrue(sectionWarnings[0].contains("不在 tabs 里"))
    }

    @Test
    fun `style blocks stay nested on both parse paths and other objects are dropped`() {
        val warnings = mutableListOf<String>()

        val screen = parseYaml(
            """
            id: blocks
            screen-type: gui
            styles:
              tabs-primary:
                gap: 4
                list: { background: "#66000000", padding: 2 }
                header:
                  color: "#A0A0A0"
                  selected: { color: "#FFFFFF" }
            root:
              type: tabs
              style:
                indicator: { height: 2, anchor: bottom-left }
                bogus: { width: 1 }
              children:
                - type: tab
                  id: a
                  style:
                    padding: 4
                    header: { hover: { color: "#E0E0E0" } }
            """.trimIndent(),
            warnings
        )

        val primary = screen.getAsJsonObject("styles").getAsJsonObject("tabs-primary")
        assertEquals(4, primary.get("gap").asInt)
        assertEquals("#66000000", primary.getAsJsonObject("list").get("background").asString)
        assertEquals("#FFFFFF", primary.getAsJsonObject("header").getAsJsonObject("selected").get("color").asString)

        val root = screen.getAsJsonObject("root")
        assertEquals("bottom-left", root.getAsJsonObject("style").getAsJsonObject("indicator").get("anchor").asString)
        assertNull(root.getAsJsonObject("style").get("bogus"))
        val tabStyle = root.getAsJsonArray("children")[0].asJsonObject.getAsJsonObject("style")
        assertEquals(4, tabStyle.get("padding").asInt)
        assertEquals("#E0E0E0", tabStyle.getAsJsonObject("header").getAsJsonObject("hover").get("color").asString)

        assertEquals(1, warnings.size)
        assertTrue(warnings[0].contains("'bogus'") && warnings[0].contains("不是样式块"))
    }

    @Test
    fun `tabs structure mistakes are warned`() {
        val warnings = mutableListOf<String>()

        parseYaml(
            """
            id: broken
            screen-type: gui
            root:
              type: panel
              selected: a
              children:
                - type: tabs
                  id: menu
                  selected: missing
                  children:
                    - { type: tab, id: a, title: "A" }
                    - { type: tab, id: a, title: "A2" }
                    - { type: text, text: "x" }
                - type: tab
                  id: stray
                - type: text
                  title: "x"
            """.trimIndent(),
            warnings
        )

        assertEquals(6, warnings.size, warnings.toString())
        assertTrue(warnings[0].contains("panel 节点") && warnings[0].contains("selected"))
        assertTrue(warnings[1].contains("text 节点") && warnings[1].contains("title"))
        assertTrue(warnings.any { it.contains("tabs 节点（id: menu）") && it.contains("只能放 tab") })
        assertTrue(warnings.any { it.contains("多个 id 为 'a'") })
        assertTrue(warnings.any { it.contains("'missing'") && it.contains("对不上") })
        assertTrue(warnings.any { it.contains("tab 节点（id: stray）") && it.contains("不在 tabs 里") })
    }

    @Test
    fun `global style blocks merge key by key across files`() {
        val dir = Files.createTempDirectory("lantern-styles").toFile()
        try {
            File(dir, "a.yml").writeText(
                "tabs:\n  header:\n    color: \"#AAAAAA\"\n    padding-left: 8\n",
                Charsets.UTF_8
            )
            File(dir, "b.yml").writeText("tabs:\n  header:\n    color: \"#FFFFFF\"\n", Charsets.UTF_8)
            val warnings = mutableListOf<String>()

            val header = UiConfigurations.loadStyles(dir) { warnings.add(it) }
                .getAsJsonObject("tabs").getAsJsonObject("header")

            assertEquals("#FFFFFF", header.get("color").asString)
            assertEquals(8, header.get("padding-left").asInt)
            assertEquals(1, warnings.size)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `bundled scroll demo parses without warnings and keeps scroll styles`() = withScriptRoot {
        val resources = File("src/main/resources")
        val previous = UiConfigurations.globalStyles
        UiConfigurations.globalStyles = UiConfigurations.loadStyles(File(resources, "styles")) {}
        try {
            val warnings = mutableListOf<String>()
            val config = YamlConfiguration.loadConfiguration(File(resources, "screens/scroll_demo.yml.example"))
            val screen = UiConfigurations.parseScreen(config) { warnings.add(it) }

            assertEquals(emptyList<String>(), warnings)
            assertEquals(1, screen.getAsJsonArray("scripts").size())
            val card = screen.getAsJsonObject("root").getAsJsonArray("children")[0].asJsonObject
            val tags = card.getAsJsonArray("children")[1].asJsonObject.getAsJsonObject("style")
            assertEquals("auto", tags.get("overflow-x").asString)
            assertEquals("thin", tags.get("scrollbar-width").asString)
            val list = card.getAsJsonArray("children")[2].asJsonObject.getAsJsonObject("style")
            assertEquals("auto", list.get("overflow-y").asString)
            assertEquals(20, list.get("scroll-step").asInt)
            assertEquals("#A0FFFFFF #20FFFFFF", list.get("scrollbar-color").asString)
        } finally {
            UiConfigurations.globalStyles = previous
        }
    }

    @Test
    fun `entity keys are sent on both parse paths and warned elsewhere`() {
        val warnings = mutableListOf<String>()

        val root = parseYaml(
            """
            id: doll
            screen-type: gui
            root:
              type: entity
              entity: self
              rotate: drag
              yaw: -20
              pitch: 7.5
              scale: 1.2
              children:
                - type: entity
                  entity: "%target_uuid%"
                  rotate: fixed
                  yaw: 30
                - type: text
                  scale: 2
            """.trimIndent(),
            warnings
        ).getAsJsonObject("root")

        assertEquals("self", root.get("entity").asString)
        assertEquals("drag", root.get("rotate").asString)
        assertEquals(-20.0, root.get("yaw").asDouble)
        assertEquals(7.5, root.get("pitch").asDouble)
        assertEquals(1.2, root.get("scale").asDouble)
        val child = root.getAsJsonArray("children")[0].asJsonObject
        assertEquals("%target_uuid%", child.get("entity").asString)
        assertEquals("fixed", child.get("rotate").asString)
        assertEquals(30.0, child.get("yaw").asDouble)
        assertEquals(1, warnings.size)
        assertTrue(warnings[0].contains("text 节点") && warnings[0].contains("scale"))
    }

    @Test
    fun `entity sources rotations and numbers that cannot be recognized are warned`() {
        val warnings = mutableListOf<String>()

        val root = parseYaml(
            """
            id: doll
            screen-type: gui
            root:
              type: div
              children:
                - { type: entity, entity: target }
                - { type: entity, entity: Notch }
                - { type: entity, entity: 069a79f4-44e9-4726-a5be-fca90e38aaf5 }
                - { type: entity, entity: "not a name!", rotate: spin, yaw: left }
            """.trimIndent(),
            warnings
        ).getAsJsonObject("root")

        val bad = root.getAsJsonArray("children")[3].asJsonObject
        assertEquals("not a name!", bad.get("entity").asString)
        assertEquals("spin", bad.get("rotate").asString)
        assertEquals(null, bad.get("yaw"))
        assertEquals(3, warnings.size)
        assertTrue(warnings[0].contains("entity 'not a name!'"))
        assertTrue(warnings[1].contains("rotate 'spin'"))
        assertTrue(warnings[2].contains("yaw 'left'"))
    }

    @Test
    fun `bundled entity doll demo parses without warnings`() = withScriptRoot {
        val resources = File("src/main/resources")
        val previous = UiConfigurations.globalStyles
        UiConfigurations.globalStyles = UiConfigurations.loadStyles(File(resources, "styles")) {}
        try {
            val warnings = mutableListOf<String>()
            val config = YamlConfiguration.loadConfiguration(File(resources, "screens/entity_doll.yml.example"))
            val screen = UiConfigurations.parseScreen(config) { warnings.add(it) }

            assertEquals(emptyList<String>(), warnings)
            assertEquals(1, screen.getAsJsonArray("scripts").size())
            val columns = screen.getAsJsonObject("root").getAsJsonArray("children")[0].asJsonObject.getAsJsonArray("children")
            val self = columns[0].asJsonObject.getAsJsonArray("children")[1].asJsonObject
            assertEquals("entity", self.get("type").asString)
            assertEquals("drag", self.get("rotate").asString)
            val target = columns[1].asJsonObject.getAsJsonArray("children")[1].asJsonObject
            assertEquals("target", target.get("entity").asString)
            assertEquals(10.0, target.get("pitch").asDouble)
        } finally {
            UiConfigurations.globalStyles = previous
        }
    }

    private fun parseYaml(text: String, warnings: MutableList<String>): JsonObject {
        val config = YamlConfiguration.loadConfiguration(StringReader(text))
        return UiConfigurations.parseScreen(config) { warnings.add(it) }
    }

    private fun withGlobalStyles(vararg names: String, block: () -> Unit) {
        val previous = UiConfigurations.globalStyles
        UiConfigurations.globalStyles = JsonObject().also { styles -> names.forEach { styles.add(it, JsonObject()) } }
        try {
            block()
        } finally {
            UiConfigurations.globalStyles = previous
        }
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
