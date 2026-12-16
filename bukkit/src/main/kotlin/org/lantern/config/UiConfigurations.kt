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

    /** 界面脚本 `script: xxx.js` 读取的目录；[load] 时设为插件目录下的 scripts/，单元测试直接指定 */
    internal var scriptRoot: File? = null

    /** styles/ 目录里的全局命名样式，所有界面都能 style-ref；[load] 时读取，单元测试直接指定 */
    internal var globalStyles = JsonObject()

    fun getScreens(): List<JsonObject> = screens

    fun getGlobalStyles(): JsonObject = globalStyles

    fun getPlaceholderConfigs(): List<ScreenPlaceholderConfig> = placeholderConfigs

    /** 已加载的界面 id（客户端脚本消息只认这些界面） */
    fun hasScreen(id: String): Boolean = screens.any { it.get("id")?.asString == id }

    fun load() {
        screens.clear()
        placeholderConfigs.clear()
        scriptRoot = ensureDir("scripts", defaultResources = listOf("scripts/script_demo.js"))
        // 先于界面读取：解析界面时要检查 style-ref 引用的名字是否存在
        globalStyles = loadStyles(ensureDir("styles", defaultResources = listOf("styles/example.yml"))) {
            LanternPlugin.instance.logger.warning(it)
        }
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
        loadDir(
            "screens",
            defaultResources = listOf(
                "screens/example.yml",
                "screens/flex_resize.yml.example",
                "screens/script_demo.yml.example",
                "screens/tabs_demo.yml.example",
                "screens/scroll_demo.yml.example",
                "screens/entity_doll.yml.example"
            )
        )
    }

    private fun ensureDir(dirName: String, defaultResources: List<String>): File {
        val dir = File(LanternPlugin.instance.dataFolder, dirName)
        if (!dir.exists()) {
            dir.mkdirs()
            defaultResources.forEach { runCatching { LanternPlugin.instance.saveResource(it, false) } }
        }
        return dir
    }

    /**
     * 全局样式：styles/ 下每个 .yml 的顶层键是一个样式名，写法同界面里 `styles:` 的条目。
     * 文件按文件名顺序读，不同文件里的同名样式逐项合并（后读的覆盖同名设置）并提示
     */
    internal fun loadStyles(dir: File, warn: (String) -> Unit): JsonObject {
        val styles = JsonObject()
        val origins = mutableMapOf<String, String>()
        dir.listFiles { f -> f.extension == "yml" }?.sortedBy { it.name }?.forEach { file ->
            runCatching {
                val config = YamlConfiguration.loadConfiguration(file)
                config.getKeys(false).forEach style@{ name ->
                    val section = config.getConfigurationSection(name)
                    if (section == null) {
                        warn("${file.name}: 样式 '$name' 应该是一组样式设置，已跳过")
                        return@style
                    }
                    if (!isValidStyleName(name)) {
                        warn("${file.name}: 样式名 '$name' 含空白，style-ref 引用不到，已跳过")
                        return@style
                    }
                    val rule = parseStyleSection(section, "${file.name}: 样式 '$name'", warn)
                    val existing = styles.getAsJsonObject(name)
                    if (existing == null) {
                        styles.add(name, rule)
                    } else {
                        warn("样式 '$name' 在 ${origins[name]} 和 ${file.name} 里都有定义，按文件名顺序合并，${file.name} 覆盖同名设置")
                        mergeStyle(existing, rule)
                    }
                    origins[name] = file.name
                }
            }.onFailure {
                warn("Failed to load styles ${file.name}: ${it.message}")
            }
        }
        return styles
    }

    /** style-ref 按空白分隔多个名字，名字本身带空白就引用不到 */
    private fun isValidStyleName(name: String): Boolean = name.isNotEmpty() && name.none { it.isWhitespace() }

    /** 把 [rule] 逐项盖到 [target] 上，样式块（嵌套对象）再往下逐项合并 */
    private fun mergeStyle(target: JsonObject, rule: JsonObject) {
        rule.entrySet().forEach { (key, value) ->
            val existing = target.get(key)
            if (value.isJsonObject && existing != null && existing.isJsonObject) {
                mergeStyle(existing.asJsonObject, value.asJsonObject)
            } else {
                target.add(key, value)
            }
        }
    }

    private fun loadDir(dirName: String, defaultResources: List<String>) {
        val dir = ensureDir(dirName, defaultResources)
        dir.listFiles { f -> f.extension == "yml" }?.forEach { file ->
            runCatching {
                val config = YamlConfiguration.loadConfiguration(file)
                val screenJson = parseScreen(config) { LanternPlugin.instance.logger.warning("${file.name}: $it") }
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

    internal fun parseScreen(config: org.bukkit.configuration.ConfigurationSection, warn: (String) -> Unit = {}): JsonObject {
        val screen = JsonObject()
        val screenId = config.getString("id") ?: "unknown"
        screen.addProperty("id", screenId)
        screen.addProperty("screen-type", config.getString("screen-type") ?: "hud")
        config.getString("match-title")?.let { screen.addProperty("match-title", it) }
        config.getString("match-screen")?.let { screen.addProperty("match-screen", it) }
        // z 轴深度：负值 = 背景层（物品之下），非负 = 顶层（默认 0）；数值越大渲染越靠前
        if (config.contains("index")) screen.addProperty("index", config.getInt("index"))
        if (config.getBoolean("cancel-vanilla-bg", false)) screen.addProperty("cancel-vanilla-bg", true)
        // 不画原版容器的标签文字（界面标题、「物品栏」）；与 cancel-vanilla-bg 互相独立
        if (config.getBoolean("cancel-vanilla-labels", false)) screen.addProperty("cancel-vanilla-labels", true)
        // 容器 overlay 只显示 slot 节点声明过的原版槽位，其余（含玩家背包）全部隐藏
        if (config.getBoolean("hide-vanilla-slots", false)) screen.addProperty("hide-vanilla-slots", true)
        // HUD 顶层在聊天栏打开时照常显示并接收鼠标（默认任何界面打开时隐藏）
        if (config.getBoolean("show-in-chat", false)) screen.addProperty("show-in-chat", true)
        // gui 的背景遮罩（写法同 background，默认半透明黑）与 ESC 是否关闭
        config.getString("backdrop")?.let { screen.addProperty("backdrop", it) }
        if (!config.getBoolean("close-on-esc", true)) screen.addProperty("close-on-esc", false)
        // 隐藏原版 HUD 元素（hotbar/health/...，all=全部）；接受列表或单个字符串
        val hideVanilla = config.getList("hide-vanilla")?.mapNotNull { v -> v?.toString() }
            ?: config.getString("hide-vanilla")?.let { listOf(it) }
        if (!hideVanilla.isNullOrEmpty()) {
            val array = JsonArray()
            hideVanilla.forEach { array.add(it) }
            screen.add("hide-vanilla", array)
        }

        // 本界面的命名样式；与 styles/ 目录同名时客户端逐项叠在全局样式上
        val stylesObj = JsonObject()
        config.getConfigurationSection("styles")?.getKeys(false)?.forEach { name ->
            val ruleSection = config.getConfigurationSection("styles.$name") ?: return@forEach
            if (!isValidStyleName(name)) {
                warn("界面 '$screenId' 的样式名 '$name' 含空白，style-ref 引用不到，已跳过")
                return@forEach
            }
            stylesObj.add(name, parseStyleSection(ruleSection, "界面 '$screenId' 的样式 '$name'", warn))
        }
        screen.add("styles", stylesObj)
        val styleNames = globalStyles.keySet() + stylesObj.keySet()

        // parse root component tree
        config.getConfigurationSection("root")?.let { rootSection ->
            val root = parseNode(rootSection, screenId, styleNames, warn)
            checkTabs(root, null, screenId, warn)
            screen.add("root", root)
        }
        parseScripts(screenId, config.get("script"), warn)?.let { screen.add("scripts", it) }
        return screen
    }

    /**
     * 界面脚本 `script`：单个字符串或列表，客户端按顺序在同一个界面作用域里执行。
     * 不含换行、以 .js 结尾的值是 scripts/ 目录下的文件，其余按内联代码；
     * 下发 `[{name, source}]`，name 是客户端报错时显示的文件名。
     * packet 5 没有字段表，加这个键不改协议版本，旧客户端会忽略它。
     */
    private fun parseScripts(screenId: String, raw: Any?, warn: (String) -> Unit): JsonArray? {
        val entries = when (raw) {
            null -> return null
            is List<*> -> raw.mapNotNull { it?.toString() }
            else -> listOf(raw.toString())
        }
        val array = JsonArray()
        entries.forEachIndexed { index, entry ->
            val trimmed = entry.trim()
            if (trimmed.isEmpty()) return@forEachIndexed
            val name: String
            val source: String
            if (!trimmed.contains('\n') && trimmed.endsWith(".js", ignoreCase = true)) {
                val root = scriptRoot
                val file = root?.let { resolveScriptFile(it, trimmed) }
                if (file == null) {
                    warn("界面 '$screenId' 的脚本 '$trimmed' 不存在或不在 scripts/ 目录内，已跳过")
                    return@forEachIndexed
                }
                name = trimmed.replace('\\', '/')
                source = file.readText(Charsets.UTF_8)
            } else {
                name = if (entries.size > 1) "$screenId#inline${index + 1}" else "$screenId#inline"
                source = entry
            }
            array.add(JsonObject().also {
                it.addProperty("name", name)
                it.addProperty("source", source)
            })
        }
        return array.takeIf { it.size() > 0 }
    }

    /** 只认 [root] 内的相对路径：绝对路径、盘符和 `..` 一律拒绝，避免读到插件目录以外的文件 */
    internal fun resolveScriptFile(root: File, name: String): File? {
        val normalized = name.replace('\\', '/')
        if (normalized.startsWith("/") || normalized.contains(':') || normalized.split('/').any { it == ".." }) return null
        val base = root.canonicalFile
        val file = File(base, normalized).canonicalFile
        if (!file.path.startsWith(base.path + File.separator)) return null
        return file.takeIf { it.isFile }
    }

    private fun parseNode(
        section: org.bukkit.configuration.ConfigurationSection,
        screenId: String,
        styleNames: Set<String>,
        warn: (String) -> Unit
    ): JsonObject {
        val node = JsonObject()
        val type = section.getString("type") ?: "panel"
        node.addProperty("type", type)
        val label = nodeLabel(screenId, type, section.getString("id"))
        checkTypedKeys(label, type, section::contains, warn)

        section.getString("id")?.let { node.addProperty("id", it) }
        textValue(section.get("text"))?.let { node.addProperty("text", it) }
        section.getString("action")?.let { node.addProperty("action", it) }
        section.getString("texture")?.let { node.addProperty("texture", it) }
        styleRefValue(section.get("style-ref"), label, styleNames, warn)?.let { node.addProperty("style-ref", it) }
        section.getString("value")?.let { node.addProperty("value", it) }
        section.getString("placeholder")?.let { node.addProperty("placeholder", it) }
        section.getString("on-change")?.let { node.addProperty("on-change", it) }
        textValue(section.get("tooltip"))?.let { node.addProperty("tooltip", it) }
        section.getString("source")?.let { node.addProperty("source", it) }
        if (section.contains("max-length")) node.addProperty("max-length", section.getInt("max-length"))
        // input 显示成 *；button 的快捷键（写法同 keys.yml）
        if (section.contains("password")) node.addProperty("password", section.getBoolean("password"))
        section.getString("key")?.let { node.addProperty("key", it) }
        // 节点级 index：兄弟节点间排序，不改变所属渲染层
        if (section.contains("index")) node.addProperty("index", section.getInt("index"))
        // tabs 默认选中的 tab；tab 的标题、标签头节点与禁用
        section.getString("selected")?.let { node.addProperty("selected", it) }
        textValue(section.get("title"))?.let { node.addProperty("title", it) }
        if (section.contains("disabled")) node.addProperty("disabled", section.getBoolean("disabled"))
        headerNodes(section.get("header"), screenId, styleNames, warn)?.let { node.add("header", it) }
        // entity（纸娃娃）：画谁、朝向、缩放
        copyEntityKeys(node, label, section::get, warn)

        section.getConfigurationSection("style")?.let { node.add("style", parseStyleSection(it, "$label 的 style", warn)) }
        // icon-bar / progress-bar 的贴图表（empty/half/full、fill/background 等）
        section.getConfigurationSection("textures")?.let { textures ->
            node.add("textures", parseTexturesFromMap(textures.getValues(false)))
        }

        val childrenList = section.getList("children")
        if (!childrenList.isNullOrEmpty()) {
            val childrenArray = JsonArray()
            childrenList.filterIsInstance<Map<*, *>>().forEach { map ->
                childrenArray.add(parseNodeFromMap(map, screenId, styleNames, warn))
            }
            node.add("children", childrenArray)
        }
        return node
    }

    /** Parse a node directly from a raw YAML map (used for list-based children). */
    private fun parseNodeFromMap(map: Map<*, *>, screenId: String, styleNames: Set<String>, warn: (String) -> Unit): JsonObject {
        val node = JsonObject()
        val type = map["type"]?.toString() ?: "panel"
        node.addProperty("type", type)
        val label = nodeLabel(screenId, type, map["id"]?.toString())
        checkTypedKeys(label, type, { map.containsKey(it) }, warn)

        map["id"]?.toString()?.let { node.addProperty("id", it) }
        textValue(map["text"])?.let { node.addProperty("text", it) }
        map["action"]?.toString()?.let { node.addProperty("action", it) }
        map["texture"]?.toString()?.let { node.addProperty("texture", it) }
        styleRefValue(map["style-ref"], label, styleNames, warn)?.let { node.addProperty("style-ref", it) }
        map["value"]?.toString()?.let { node.addProperty("value", it) }
        map["placeholder"]?.toString()?.let { node.addProperty("placeholder", it) }
        map["on-change"]?.toString()?.let { node.addProperty("on-change", it) }
        textValue(map["tooltip"])?.let { node.addProperty("tooltip", it) }
        map["source"]?.toString()?.let { node.addProperty("source", it) }
        (map["max-length"] as? Int)?.let { node.addProperty("max-length", it) }
        (map["password"] as? Boolean)?.let { node.addProperty("password", it) }
        map["key"]?.toString()?.let { node.addProperty("key", it) }
        map["index"]?.toString()?.toIntOrNull()?.let { node.addProperty("index", it) }
        map["selected"]?.toString()?.let { node.addProperty("selected", it) }
        textValue(map["title"])?.let { node.addProperty("title", it) }
        (map["disabled"] as? Boolean)?.let { node.addProperty("disabled", it) }
        headerNodes(map["header"], screenId, styleNames, warn)?.let { node.add("header", it) }
        copyEntityKeys(node, label, { map[it] }, warn)

        @Suppress("UNCHECKED_CAST")
        (map["style"] as? Map<*, *>)?.let { node.add("style", parseStyleFromMap(it, "$label 的 style", warn)) }
        (map["textures"] as? Map<*, *>)?.let { node.add("textures", parseTexturesFromMap(it)) }

        @Suppress("UNCHECKED_CAST")
        (map["children"] as? List<*>)?.filterIsInstance<Map<*, *>>()?.takeIf { it.isNotEmpty() }?.let { children ->
            val childrenArray = JsonArray()
            children.forEach { childMap -> childrenArray.add(parseNodeFromMap(childMap, screenId, styleNames, warn)) }
            node.add("children", childrenArray)
        }

        return node
    }

    /**
     * 客户端只有 button 认 `action` / `key`、只有 input 认 `on-change` / `password`，
     * 写在别的节点上会被直接忽略，加载时提示
     */
    private fun checkTypedKeys(label: String, type: String, has: (String) -> Boolean, warn: (String) -> Unit) {
        if (has("action") && type != "button") {
            warn("$label 写了 action，只有 button 会执行；贴图按钮写成 type: button、text: \"\" 加 style.background: url(...)")
        }
        if (has("on-change") && type != "input") {
            warn("$label 写了 on-change，只有 input 会执行")
        }
        if (has("key") && type != "button") {
            warn("$label 写了 key，只有 button 认快捷键")
        }
        if (has("password") && type != "input") {
            warn("$label 写了 password，只有 input 会遮罩")
        }
        if (has("selected") && type != "tabs") {
            warn("$label 写了 selected，只有 tabs 认（默认选中的 tab id）")
        }
        listOf("title", "header", "disabled").filter { has(it) && type != "tab" }.forEach {
            warn("$label 写了 $it，只有 tab 认")
        }
        ENTITY_KEYS.filter { has(it) && type != "entity" }.forEach {
            warn("$label 写了 $it，只有 entity（纸娃娃）认")
        }
    }

    private val ENTITY_KEYS = listOf("entity", "rotate", "yaw", "pitch", "scale")
    private val ENTITY_ROTATIONS = setOf("mouse", "fixed", "drag")
    private val PLAYER_NAME = Regex("[A-Za-z0-9_]{1,16}")

    /**
     * 纸娃娃的键原样下发（两种写法共用，[get] 取原始值），认不出的取值告警：
     * `entity` 是 self / target / UUID / 玩家名 / 含 %变量%，`rotate` 是 mouse / fixed / drag，其余是数字
     */
    private fun copyEntityKeys(node: JsonObject, label: String, get: (String) -> Any?, warn: (String) -> Unit) {
        get("entity")?.toString()?.trim()?.let { entity ->
            if (!isEntitySource(entity)) {
                warn("$label 的 entity '$entity' 认不出：写 self、target、玩家 UUID、玩家名或 %变量%")
            }
            node.addProperty("entity", entity)
        }
        get("rotate")?.toString()?.trim()?.let { rotate ->
            if (rotate.lowercase() !in ENTITY_ROTATIONS) {
                warn("$label 的 rotate '$rotate' 无效，可用值: ${ENTITY_ROTATIONS.joinToString()}")
            }
            node.addProperty("rotate", rotate)
        }
        listOf("yaw", "pitch", "scale").forEach { key ->
            val raw = get(key) ?: return@forEach
            val number = (raw as? Number)?.toDouble() ?: raw.toString().trim().toDoubleOrNull()
            if (number == null || !number.isFinite()) {
                warn("$label 的 $key '$raw' 不是数字，已忽略")
            } else {
                node.addProperty(key, number)
            }
        }
    }

    private fun isEntitySource(value: String): Boolean = when {
        value.contains('%') -> true
        value.equals("self", ignoreCase = true) || value.equals("target", ignoreCase = true) -> true
        value.length == 36 && runCatching { java.util.UUID.fromString(value) }.isSuccess -> true
        else -> PLAYER_NAME.matches(value)
    }

    /**
     * tab 的 `header`：一个节点或节点列表（写法同 children），作为标签头。
     * section 写法下单个节点是 ConfigurationSection，列表与 children 一样是 Map。
     */
    private fun headerNodes(raw: Any?, screenId: String, styleNames: Set<String>, warn: (String) -> Unit): JsonArray? {
        val array = JsonArray()
        when (raw) {
            null -> return null
            is org.bukkit.configuration.ConfigurationSection -> array.add(parseNode(raw, screenId, styleNames, warn))
            is Map<*, *> -> array.add(parseNodeFromMap(raw, screenId, styleNames, warn))
            is List<*> -> raw.filterIsInstance<Map<*, *>>().forEach { array.add(parseNodeFromMap(it, screenId, styleNames, warn)) }
        }
        return array.takeIf { it.size() > 0 }
    }

    /**
     * tabs 的结构在整棵树解析完后检查（两种写法共用）：tabs 下只能放 tab、tab 只能放在 tabs 下、
     * 同一个 tabs 里 tab id 不重复、`selected` 对得上某个 tab（没写 id 的 tab 按序号 0 起）。
     */
    private fun checkTabs(node: JsonObject, parentType: String?, screenId: String, warn: (String) -> Unit) {
        val type = node.get("type")?.asString ?: "panel"
        val label = nodeLabel(screenId, type, node.get("id")?.asString)
        val children = node.getAsJsonArray("children")?.filterIsInstance<JsonObject>().orEmpty()
        if (type == "tab" && parentType != "tabs") {
            warn("$label 不在 tabs 里，不会显示")
        }
        if (type == "tab" && !node.has("header") && !node.has("title") && !node.has("id")) {
            warn("$label 没写 header / title / id，标签头是空的")
        }
        if (type == "tabs") {
            children.filter { (it.get("type")?.asString ?: "panel") != "tab" }.forEach {
                warn("$label 里只能放 tab，${it.get("type")?.asString ?: "panel"} 节点会被忽略")
            }
            val keys = children.filter { it.get("type")?.asString == "tab" }
                .mapIndexed { index, tab -> tab.get("id")?.asString ?: index.toString() }
            keys.groupBy { it }.filterValues { it.size > 1 }.keys.forEach {
                warn("$label 里有多个 id 为 '$it' 的 tab，只有第一个能被选中")
            }
            node.get("selected")?.asString?.let { selected ->
                if (selected !in keys) warn("$label 的 selected '$selected' 对不上任何 tab，改为选中第一个没禁用的")
            }
        }
        children.forEach { checkTabs(it, type, screenId, warn) }
        node.getAsJsonArray("header")?.filterIsInstance<JsonObject>()?.forEach { checkTabs(it, null, screenId, warn) }
    }

    /** 告警里指代节点：`界面 'x' 的 button 节点（id: ok）` */
    private fun nodeLabel(screenId: String, type: String, id: String?): String =
        if (id.isNullOrEmpty()) "界面 '$screenId' 的 $type 节点" else "界面 '$screenId' 的 $type 节点（id: $id）"

    /**
     * `style-ref`：一个名字，或列表 / 空格分隔的多个名字，客户端从左到右叠加。
     * 下发为空格连接的字符串，旧客户端只是认不出这个样式；本界面 styles 与 styles/ 目录里都没有的名字加载时提示
     */
    private fun styleRefValue(raw: Any?, label: String, styleNames: Set<String>, warn: (String) -> Unit): String? {
        val names = when (raw) {
            null -> return null
            is List<*> -> raw.mapNotNull { it?.toString() }
            else -> listOf(raw.toString())
        }.flatMap { it.trim().split(WHITESPACE) }.filter { it.isNotEmpty() }
        names.filter { it !in styleNames }.forEach {
            warn("$label 引用的样式 '$it' 不存在（本界面 styles 和 styles/ 目录里都没有）")
        }
        return names.takeIf { it.isNotEmpty() }?.joinToString(" ")
    }

    private val WHITESPACE = Regex("\\s+")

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

    /**
     * 样式块：tabs 的各部分（list / header / indicator / panel）与标签头的状态（hover / selected / disabled），
     * 值的写法同普通样式，原样下发成嵌套对象。客户端同名列表见 StyleRule.BLOCK_NAMES
     */
    private val STYLE_BLOCKS = setOf("list", "header", "indicator", "panel", "hover", "selected", "disabled")

    /** [where] 是告警里指代这份样式的说法 */
    private fun parseStyleSection(
        section: org.bukkit.configuration.ConfigurationSection,
        where: String,
        warn: (String) -> Unit
    ): JsonObject {
        val style = JsonObject()
        section.getKeys(false).forEach { key ->
            when (val v = section.get(key)) {
                is Int -> style.addProperty(key, v)
                is Double -> style.addProperty(key, v)
                is Float -> style.addProperty(key, v)
                is Boolean -> style.addProperty(key, v)
                is org.bukkit.configuration.ConfigurationSection ->
                    styleBlock(key, where, warn)?.let { style.add(key, parseStyleSection(v, "$where 的 $key 块", warn)) }
                else -> style.addProperty(key, v?.toString() ?: "")
            }
        }
        return style
    }

    private fun parseStyleFromMap(map: Map<*, *>, where: String, warn: (String) -> Unit): JsonObject {
        val style = JsonObject()
        map.forEach { (k, v) ->
            val key = k?.toString() ?: return@forEach
            when (v) {
                is Int -> style.addProperty(key, v)
                is Long -> style.addProperty(key, v)
                is Double -> style.addProperty(key, v)
                is Float -> style.addProperty(key, v)
                is Boolean -> style.addProperty(key, v)
                is Map<*, *> -> styleBlock(key, where, warn)?.let { style.add(key, parseStyleFromMap(v, "$where 的 $key 块", warn)) }
                else -> style.addProperty(key, v?.toString() ?: "")
            }
        }
        return style
    }

    /** 嵌套对象只认样式块名，其他的告警后丢掉（以前会被转成字符串，客户端同样认不出） */
    private fun styleBlock(key: String, where: String, warn: (String) -> Unit): String? {
        if (key in STYLE_BLOCKS) return key
        warn("$where 里的 '$key' 不是样式块（可用: ${STYLE_BLOCKS.joinToString()}），已忽略")
        return null
    }
}
