package org.lantern.config

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import org.bukkit.configuration.file.YamlConfiguration
import org.lantern.LanternPlugin
import java.io.File
import org.lantern.placeholder.ScreenPlaceholderConfig

object UiConfigurations {

    private val screens = mutableListOf<JsonObject>()
    private val placeholderConfigs = mutableListOf<ScreenPlaceholderConfig>()

    fun getScreens(): List<JsonObject> = screens

    fun getPlaceholderConfigs(): List<ScreenPlaceholderConfig> = placeholderConfigs

    fun load() {
        screens.clear()
        placeholderConfigs.clear()
        // .example 示例只在首次创建目录时释放，加载器只读 .yml，不会生效
        loadDir(
            "huds",
            defaultResources = listOf(
                "huds/example.yml",
                "huds/hotbar.yml.example",
                "huds/vanilla_layout.yml.example",
                "huds/custom_status.yml.example",
                "huds/chat_panel.yml.example"
            )
        )
        loadDir("screens", defaultResources = listOf("screens/example.yml", "screens/flex_resize.yml.example"))
    }

    private fun loadDir(dirName: String, defaultResources: List<String>) {
        val dir = File(LanternPlugin.instance.dataFolder, dirName)
        if (!dir.exists()) {
            dir.mkdirs()
            defaultResources.forEach { runCatching { LanternPlugin.instance.saveResource(it, false) } }
        }
        dir.listFiles { f -> f.extension == "yml" }?.forEach { file ->
            runCatching {
                val config = YamlConfiguration.loadConfiguration(file)
                val screenJson = parseScreen(config)
                screens.add(screenJson)
                // Extract placeholder config if the screen declares any
                val screenId = config.getString("id") ?: return@runCatching
                val placeholders = config.getStringList("placeholders")
                if (placeholders.isNotEmpty()) {
                    val intervalMs = config.getLong("update-interval", 2000L)
                    val intervalTicks = (intervalMs / 50L).coerceAtLeast(1L)
                    placeholderConfigs.add(ScreenPlaceholderConfig(screenId, placeholders, intervalTicks))
                }
            }.onFailure {
                LanternPlugin.instance.logger.warning("Failed to load UI ${file.name}: ${it.message}")
            }
        }
    }

    internal fun parseScreen(config: org.bukkit.configuration.ConfigurationSection): JsonObject {
        val screen = JsonObject()
        screen.addProperty("id", config.getString("id") ?: "unknown")
        screen.addProperty("screen-type", config.getString("screen-type") ?: "hud")
        config.getString("match-title")?.let { screen.addProperty("match-title", it) }
        config.getString("match-screen")?.let { screen.addProperty("match-screen", it) }
        // z 轴深度：负值 = 背景层（物品之下），非负 = 顶层（默认 0）；数值越大渲染越靠前
        if (config.contains("index")) screen.addProperty("index", config.getInt("index"))
        if (config.getBoolean("cancel-vanilla-bg", false)) screen.addProperty("cancel-vanilla-bg", true)
        // HUD 顶层在聊天栏打开时照常显示并接收鼠标（默认任何界面打开时隐藏）
        if (config.getBoolean("show-in-chat", false)) screen.addProperty("show-in-chat", true)
        // 隐藏原版 HUD 元素（hotbar/health/...，all=全部）；接受列表或单个字符串
        val hideVanilla = config.getList("hide-vanilla")?.mapNotNull { v -> v?.toString() }
            ?: config.getString("hide-vanilla")?.let { listOf(it) }
        if (!hideVanilla.isNullOrEmpty()) {
            val array = JsonArray()
            hideVanilla.forEach { array.add(it) }
            screen.add("hide-vanilla", array)
        }

        // parse named styles
        val stylesObj = JsonObject()
        config.getConfigurationSection("styles")?.getKeys(false)?.forEach { name ->
            val ruleSection = config.getConfigurationSection("styles.$name") ?: return@forEach
            stylesObj.add(name, parseStyleSection(ruleSection))
        }
        screen.add("styles", stylesObj)

        // parse root component tree
        config.getConfigurationSection("root")?.let { screen.add("root", parseNode(it)) }
        return screen
    }

    private fun parseNode(section: org.bukkit.configuration.ConfigurationSection): JsonObject {
        val node = JsonObject()
        node.addProperty("type", section.getString("type") ?: "panel")

        section.getString("id")?.let { node.addProperty("id", it) }
        textValue(section.get("text"))?.let { node.addProperty("text", it) }
        section.getString("action")?.let { node.addProperty("action", it) }
        section.getString("texture")?.let { node.addProperty("texture", it) }
        section.getString("style-ref")?.let { node.addProperty("style-ref", it) }
        section.getString("value")?.let { node.addProperty("value", it) }
        section.getString("placeholder")?.let { node.addProperty("placeholder", it) }
        section.getString("on-change")?.let { node.addProperty("on-change", it) }
        textValue(section.get("tooltip"))?.let { node.addProperty("tooltip", it) }
        section.getString("source")?.let { node.addProperty("source", it) }
        if (section.contains("max-length")) node.addProperty("max-length", section.getInt("max-length"))
        // 节点级 index：兄弟节点间排序，不改变所属渲染层
        if (section.contains("index")) node.addProperty("index", section.getInt("index"))

        section.getConfigurationSection("style")?.let { node.add("style", parseStyleSection(it)) }
        // icon-bar / progress-bar 的贴图表（empty/half/full、fill/background 等）
        section.getConfigurationSection("textures")?.let { textures ->
            node.add("textures", parseTexturesFromMap(textures.getValues(false)))
        }

        val childrenList = section.getList("children")
        if (!childrenList.isNullOrEmpty()) {
            val childrenArray = JsonArray()
            childrenList.filterIsInstance<Map<*, *>>().forEach { map ->
                childrenArray.add(parseNodeFromMap(map))
            }
            node.add("children", childrenArray)
        }
        return node
    }

    /** Parse a node directly from a raw YAML map (used for list-based children). */
    private fun parseNodeFromMap(map: Map<*, *>): JsonObject {
        val node = JsonObject()
        node.addProperty("type", map["type"]?.toString() ?: "panel")

        map["id"]?.toString()?.let { node.addProperty("id", it) }
        textValue(map["text"])?.let { node.addProperty("text", it) }
        map["action"]?.toString()?.let { node.addProperty("action", it) }
        map["texture"]?.toString()?.let { node.addProperty("texture", it) }
        map["style-ref"]?.toString()?.let { node.addProperty("style-ref", it) }
        map["value"]?.toString()?.let { node.addProperty("value", it) }
        map["placeholder"]?.toString()?.let { node.addProperty("placeholder", it) }
        map["on-change"]?.toString()?.let { node.addProperty("on-change", it) }
        textValue(map["tooltip"])?.let { node.addProperty("tooltip", it) }
        map["source"]?.toString()?.let { node.addProperty("source", it) }
        (map["max-length"] as? Int)?.let { node.addProperty("max-length", it) }
        map["index"]?.toString()?.toIntOrNull()?.let { node.addProperty("index", it) }

        @Suppress("UNCHECKED_CAST")
        (map["style"] as? Map<*, *>)?.let { node.add("style", parseStyleFromMap(it)) }
        (map["textures"] as? Map<*, *>)?.let { node.add("textures", parseTexturesFromMap(it)) }

        @Suppress("UNCHECKED_CAST")
        (map["children"] as? List<*>)?.filterIsInstance<Map<*, *>>()?.takeIf { it.isNotEmpty() }?.let { children ->
            val childrenArray = JsonArray()
            children.forEach { childMap -> childrenArray.add(parseNodeFromMap(childMap)) }
            node.add("children", childrenArray)
        }

        return node
    }

    /**
     * text / tooltip 的多行写法：YAML 列表按行拼成带 `\n` 的字符串，`|` 块本身就带 `\n`。
     * 下发的仍是字符串（packet 5 无字段表），旧客户端最多显示成一行。
     */
    internal fun textValue(raw: Any?): String? = when (raw) {
        null -> null
        is List<*> -> raw.joinToString("\n") { it?.toString() ?: "" }
        else -> raw.toString()
    }

    private fun parseTexturesFromMap(map: Map<*, *>): JsonObject {
        val textures = JsonObject()
        map.forEach { (key, value) ->
            if (key != null && value != null) textures.addProperty(key.toString(), value.toString())
        }
        return textures
    }

    private fun parseStyleSection(section: org.bukkit.configuration.ConfigurationSection): JsonObject {
        val style = JsonObject()
        section.getKeys(false).forEach { key ->
            when (val v = section.get(key)) {
                is Int -> style.addProperty(key, v)
                is Double -> style.addProperty(key, v)
                is Float -> style.addProperty(key, v)
                is Boolean -> style.addProperty(key, v)
                else -> style.addProperty(key, v?.toString() ?: "")
            }
        }
        return style
    }

    private fun parseStyleFromMap(map: Map<*, *>): JsonObject {
        val style = JsonObject()
        map.forEach { (k, v) ->
            val key = k?.toString() ?: return@forEach
            when (v) {
                is Int -> style.addProperty(key, v)
                is Long -> style.addProperty(key, v)
                is Double -> style.addProperty(key, v)
                is Float -> style.addProperty(key, v)
                is Boolean -> style.addProperty(key, v)
                else -> style.addProperty(key, v?.toString() ?: "")
            }
        }
        return style
    }
}
