package org.lantern

import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import org.bukkit.configuration.ConfigurationSection
import org.bukkit.configuration.file.YamlConfiguration
import org.lantern.cache.BlockModelCache
import org.lantern.cache.CostumeCache
import org.lantern.cache.ItemIconCache
import org.lantern.cache.KeyCache
import org.lantern.cache.PlayerActionCache
import org.lantern.cache.WorldImageCache
import org.lantern.config.ChatStyleJson
import org.lantern.config.UiConfigurations
import org.lantern.util.TextUtil.colorify
import java.io.File
import java.io.StringReader
import java.math.BigInteger
import java.util.Locale
import kotlin.test.Test

/**
 * 给 pumpkin/ 下的 Rust 移植导出配置解析的对照样例：真实 YamlConfiguration（snakeyaml）加载出的类型树、
 * Bukkit 取值方法的结果、UiConfigurations / 各 cache 的输出，以及 Java 的 Double.toString 与 String.format。
 * 只在设置了 LANTERN_GOLDEN_OUT 时写文件。测试的工作目录是 bukkit/，所以要给绝对路径（仓库根目录下执行）：
 *
 *   LANTERN_GOLDEN_OUT="$PWD/pumpkin/lantern-config/tests/golden" ./gradlew :bukkit:test --tests '*GoldenConfigExport*' --rerun
 */
class GoldenConfigExport {

    private val resources = File("src/main/resources")

    @Test
    fun `export golden config fixtures for the Rust port`() {
        val out = System.getenv("LANTERN_GOLDEN_OUT")?.takeIf { it.isNotBlank() } ?: return
        val root = JsonObject()
        root.add("yaml", yamlSamples())
        root.add("getters", getterSamples())
        root.add("ui", uiSamples())
        root.add("caches", cacheSamples())
        root.add("chat", chatSamples())
        root.add("javaText", javaTextSamples())
        val dir = File(out).also { it.mkdirs() }
        File(dir, "config-samples.json").writeText(
            GsonBuilder().disableHtmlEscaping().serializeNulls().create().toJson(root),
            Charsets.UTF_8
        )
    }

    private val inlineYaml = listOf(
        "bools" to "a: yes\nb: No\nc: on\nd: OFF\ne: y\nf: n\ng: true\nh: TRUE\ni: tRue\n",
        "ints" to "i1: 12\ni2: 012\ni3: 0x1F\ni4: 0b101\ni5: 1_000\ni6: 1:30\ni7: -2147483649\n" +
            "i8: 9223372036854775808\ni9: +7\ni10: 08\ni11: 0\ni12: -0\ni13: 2147483647\ni14: 0o17\n",
        "floats" to "f1: 1.5\nf2: 1e5\nf3: 1.0e+5\nf4: .5\nf5: -.inf\nf6: .NaN\nf7: 1.\nf8: 1:30.5\n" +
            "f9: 6.8523015e+5\nf10: 1_000.5\nf11: 10000000.0\nf12: 0.0001\nf13: 1E3\nf14: -2.50\nf15: 3.0\n",
        "nulls and strings" to "n1: ~\nn2: null\nn3:\nn4: Null\ns1: 'yes'\ns2: \"12\"\ns3: !!str 12\n" +
            "s4: !!int '7'\ns5: plain text\ns6: \"esc\\tx\\u00e9\"\ns7: 'it''s'\n",
        "dotted keys" to "a.b: 1\na:\n  c: 2\nx:\n  y: 1\nx.z: 2\np:\n  q:\n    r: deep\n",
        "lists and maps" to "list:\n  - 1\n  - two\n  - {k: v, n: 1.5}\n  - [1, 2]\n  - null\n  - ~\n" +
            "map: {a: 1, 'b': x}\nempty: []\nemptymap: {}\nnested:\n  - a: 1\n    b:\n      c: 2\n",
        "anchors" to "base: &b\n  k1: 1\n  k2: 2\nderived:\n  <<: *b\n  k2: 20\n  k3: 30\nalias: *b\n" +
            "scalar: &s 5\nref: *s\n",
        "keys" to "1: int key\nyes: bool key\n1.5: double key\n~: null key\n'quoted.dot': q\n",
        "blocks" to "multi: |\n  line1\n  line2\nfolded: >\n  a\n  b\nstrip: |-\n  x\n  y\n",
        "top level list" to "- top\n- level\n",
        "empty" to "",
        "comment only" to "# nothing\n",
        "broken" to "bad: [unclosed\n",
        "unicode" to "名字: \"§c骷髅王\"\n文本: 中文\nemoji: \"😀\"\n"
    )

    private fun bundledYaml(): List<String> = resources.walkTopDown()
        .filter { it.isFile && (it.name.endsWith(".yml") || it.name.endsWith(".yml.example")) && it.name != "plugin.yml" }
        .map { it.relativeTo(resources).invariantSeparatorsPath }
        .sorted()
        .toList()

    private fun load(text: String): YamlConfiguration? {
        val config = YamlConfiguration()
        return try {
            config.loadFromString(text)
            config
        } catch (e: Exception) {
            null
        }
    }

    private fun yamlSamples(): JsonArray {
        val array = JsonArray()
        inlineYaml.forEach { (name, text) ->
            array.add(JsonObject().also {
                it.addProperty("name", name)
                it.addProperty("text", text)
                it.add("tree", load(text)?.let(::section) ?: JsonPrimitive("error"))
            })
        }
        bundledYaml().forEach { path ->
            val text = File(resources, path).readText(Charsets.UTF_8)
            array.add(JsonObject().also {
                it.addProperty("name", path)
                it.addProperty("file", path)
                it.add("tree", load(text)?.let(::section) ?: JsonPrimitive("error"))
            })
        }
        return array
    }

    /** Bukkit 取值方法在各种原始值上的结果 */
    private fun getterSamples(): JsonArray {
        val array = JsonArray()
        val text = inlineYaml.filter { it.first in setOf("bools", "ints", "floats", "nulls and strings", "lists and maps") }
            .joinToString("") { it.second }
        val config = load(text) ?: return array
        val keys = config.getKeys(false).toList() + listOf("missing", "map.a", "list", "nested")
        keys.forEach { key ->
            array.add(JsonObject().also {
                it.addProperty("key", key)
                it.add("getString", config.getString(key)?.let(::JsonPrimitive) ?: JsonNull.INSTANCE)
                it.addProperty("getInt", config.getInt(key))
                it.addProperty("getIntDef", config.getInt(key, -7))
                it.addProperty("getLong", config.getLong(key).toString())
                it.addProperty("getDouble", java.lang.Long.toHexString(java.lang.Double.doubleToRawLongBits(config.getDouble(key))))
                it.addProperty("getBoolean", config.getBoolean(key))
                it.addProperty("getBooleanDef", config.getBoolean(key, true))
                it.addProperty("isInt", config.isInt(key))
                it.addProperty("contains", config.contains(key))
                it.add("getStringList", JsonArray().also { list -> config.getStringList(key).forEach(list::add) })
                it.addProperty("getMapListSize", config.getMapList(key).size)
            })
        }
        return array
    }

    private fun uiSamples(): JsonArray {
        val array = JsonArray()
        val previous = UiConfigurations.scriptRoot
        UiConfigurations.scriptRoot = File(resources, "scripts")
        try {
            bundledYaml().filter { it.startsWith("huds/") || it.startsWith("screens/") }.forEach { path ->
                val config = YamlConfiguration.loadConfiguration(File(resources, path))
                val warnings = JsonArray()
                val screen = UiConfigurations.parseScreen(config) { warnings.add(it) }
                array.add(JsonObject().also {
                    it.addProperty("file", path)
                    it.add("screen", typed(screen))
                    it.add("warnings", warnings)
                })
            }
        } finally {
            UiConfigurations.scriptRoot = previous
        }
        return array
    }

    private fun cacheSamples(): JsonObject {
        val result = JsonObject()
        fun file(path: String) = YamlConfiguration.loadConfiguration(File(resources, path))

        val costumes = JsonArray()
        file("costumes.yml").let { data ->
            data.getKeys(false).filter { it != "player-default" }.forEach { key ->
                val cache = CostumeCache(data.getConfigurationSection(key) ?: return@forEach)
                costumes.add(JsonObject().also {
                    it.addProperty("id", key)
                    it.addProperty("displayName", cache.displayName)
                    it.addProperty("animationFile", cache.animationFile)
                    it.add("upperBodyBones", JsonArray().also { a -> cache.upperBodyBones.forEach(a::add) })
                    it.add("states", JsonObject().also { s -> cache.animationStates.forEach { (k, v) -> s.add(k, typed(v)) } })
                    it.add("scale", typedNumber(cache.scale))
                    it.add("offsetY", typedNumber(cache.offsetY))
                    it.addProperty("slot", cache.slot)
                    it.addProperty("hostDriven", cache.hostDriven)
                    it.addProperty("boneSync", cache.boneSync)
                    it.addProperty("boneMappingHead", cache.boneMappingHead)
                })
            }
        }
        result.add("costumes", costumes)

        val actions = JsonArray()
        file("playerActions.yml").let { data ->
            data.getKeys(false).forEach { key ->
                val cache = PlayerActionCache(data.getConfigurationSection(key) ?: return@forEach)
                actions.add(JsonObject().also {
                    it.addProperty("id", key)
                    it.addProperty("valid", cache.valid)
                    it.addProperty("key", cache.key)
                    it.addProperty("file", cache.file)
                    it.addProperty("transition", cache.transition)
                    it.addProperty("exitTransition", cache.exitTransition)
                    it.add("speed", typedNumber(cache.speed))
                    it.addProperty("cooldown", cache.cooldown.toString())
                    it.addProperty("layer", cache.layer)
                    it.addProperty("suppressAttackMs", cache.suppressAttackMs.toString())
                    it.addProperty("invulnerableMs", cache.invulnerableMs.toString())
                    it.add("distance", typedNumber(cache.distance))
                    it.addProperty("trigger", cache.trigger)
                    it.addProperty("costume", cache.costume)
                    it.addProperty("serverChecked", cache.serverChecked)
                    it.add("directions", JsonObject().also { d -> cache.directions.forEach { (k, v) -> d.addProperty(k, v) } })
                    it.addProperty("steps", cache.steps.size)
                })
            }
        }
        result.add("playerActions", actions)

        val blocks = JsonArray()
        file("blockModels.yml").let { data ->
            data.getKeys(false).forEach { key ->
                val cache = BlockModelCache(data.getConfigurationSection(key) ?: return@forEach)
                blocks.add(JsonObject().also {
                    it.addProperty("id", key)
                    it.addProperty("customVariation", cache.customVariation)
                    it.addProperty("customModelData", cache.customModelData)
                    it.addProperty("geo", cache.geo)
                    it.add("scale", typedNumber(cache.scale))
                    it.add("hardness", typedNumber(cache.hardness))
                    it.addProperty("idleAnimation", cache.idleAnimation)
                    it.addProperty("preferredTool", cache.preferredTool)
                })
            }
        }
        result.add("blockModels", blocks)

        val icons = JsonArray()
        file("itemIcons.yml").let { data ->
            data.getKeys(false).forEach { key ->
                val cache = ItemIconCache(data.getConfigurationSection(key) ?: return@forEach)
                icons.add(JsonObject().also {
                    it.addProperty("data", key.toInt())
                    it.addProperty("identifier", cache.identifier)
                    it.addProperty("texture", cache.texture)
                    it.addProperty("type", cache.type)
                })
            }
        }
        result.add("itemIcons", icons)

        val keys = JsonArray()
        val keyYaml = load("O:\n  press: true\n  commands:\n    - \"console:say %player%\"\n    - 5\nshift+up:\n  press: false\n  in-gui: true\n")
        keyYaml?.getKeys(false)?.forEach { key ->
            val cache = KeyCache(keyYaml.getConfigurationSection(key) ?: return@forEach)
            keys.add(JsonObject().also {
                it.addProperty("key", key.lowercase())
                it.addProperty("press", cache.press)
                it.addProperty("inGui", cache.inGui)
                it.add("commands", JsonArray().also { a -> cache.commands.forEach(a::add) })
            })
        }
        result.add("keys", keys)

        val images = WorldImageCache(file("worldImages.yml"))
        result.add("worldImages", JsonObject().also {
            it.add("images", JsonObject().also { o -> images.images.forEach { (k, v) -> o.add(k, typed(v)) } })
            it.add("animations", typed(images.animations))
            it.addProperty("format", images.damage.format)
            it.addProperty("color", images.damage.color)
            it.add("minDamage", typedNumber(images.damage.minDamage))
            it.addProperty("mergeMs", images.damage.mergeMs.toString())
            it.add("radius", typedNumber(images.damage.radius))
            it.addProperty("animation", images.damage.animation)
        })
        return result
    }

    private fun chatSamples(): JsonArray {
        val array = JsonArray()
        listOf(
            "chat-style:\n  window:\n    width: 320\n    scale: 1.0\n    background: \"#202040\"\n    big: 9999999999\n" +
                "  tabs:\n    height: 12\n  notification:\n    text: \"&e收到新消息 #FFAA00x\"\n    list: [1, 2]\n",
            "chat-style:\n  notification:\n    text: 15\n",
            "other: 1\n"
        ).forEach { text ->
            val config = load(text) ?: return@forEach
            array.add(JsonObject().also {
                it.addProperty("text", text)
                it.add("style", ChatStyleJson.read(config)?.let(::typed) ?: JsonNull.INSTANCE)
            })
        }
        listOf("&a全服", "#ff00AA红色&l粗", "&&b", "&x&1&2", "#12345", "#1234567", "&z").forEach { input ->
            array.add(JsonObject().also {
                it.addProperty("colorify", input)
                it.addProperty("result", input.colorify())
                it.addProperty("stripped", org.bukkit.ChatColor.stripColor(input.colorify()))
            })
        }
        return array
    }

    private fun javaTextSamples(): JsonObject {
        val result = JsonObject()
        val doubles = listOf(
            0.0, -0.0, 1.0, 1.5, 0.1, 0.001, 0.0001, 1234567.0, 9999999.0, 1.0E7, 12345678.9, 1.0E-5,
            100.0, 1.0E21, 123.456, 2.5, -3.75, 1.0E300, Double.NaN, Double.POSITIVE_INFINITY,
            Double.NEGATIVE_INFINITY, 0.3, 2.0 / 3.0, 1.0E-3, 9.999999E-4, 6.02214076E23, 96.0
        )
        result.add("doubles", JsonArray().also { array ->
            doubles.forEach { value ->
                array.add(JsonObject().also {
                    it.addProperty("bits", java.lang.Long.toHexString(java.lang.Double.doubleToRawLongBits(value)))
                    it.addProperty("text", value.toString())
                })
            }
        })
        val floats = listOf(1.0f, 0.1f, 1.5f, 3.4028235E38f, 1.0E-10f, 90.0f, -10.5f, 0.3f, 1.0E7f, 16.0f)
        result.add("floats", JsonArray().also { array ->
            floats.forEach { value ->
                array.add(JsonObject().also {
                    it.addProperty("bits", Integer.toHexString(java.lang.Float.floatToRawIntBits(value)))
                    it.addProperty("text", value.toString())
                })
            }
        })
        val formats = listOf(
            "%.0f", "%.1f", "%.2f", "%f", "%d", "%s", "%5.1f", "%-6.1f|", "%06.2f", "%+.1f", "% .1f", "%,.2f",
            "%.3e", "%e", "%g", "%.3g", "%10.4g", "%(.1f", "%%", "伤害 %.1f 点", "%.1f %.1f", "%1\$.1f %1\$.2f",
            "%x", "%b", "%h", "%S", "%.2s", "%#.0f", "%-5s|", "%5s|", "%q", "%", "%.f", "%-f", "%0f", "%.0e", "%E"
        )
        val values = listOf(12.25, 0.15, 1.005, 2.5, 0.5, 1234567.891, -3.14159, 0.0, 1.0E-5, 99.95, 1.0E10, 1.0, 0.05)
        result.add("formats", JsonArray().also { array ->
            formats.forEach { format ->
                values.forEach { value ->
                    array.add(JsonObject().also {
                        it.addProperty("format", format)
                        it.addProperty("bits", java.lang.Long.toHexString(java.lang.Double.doubleToRawLongBits(value)))
                        val output = runCatching { String.format(Locale.ROOT, format, value) }
                        if (output.isSuccess) it.addProperty("output", output.getOrThrow()) else it.addProperty("error", true)
                    })
                }
            }
        })
        return result
    }

    private fun section(section: ConfigurationSection): JsonObject = JsonObject().also { out ->
        val members = JsonArray()
        section.getValues(false).forEach { (key, value) ->
            members.add(JsonArray().also {
                it.add(key)
                it.add(rawValue(value))
            })
        }
        out.add("\$s", members)
    }

    private fun rawValue(value: Any?): JsonElement = when (value) {
        null -> JsonNull.INSTANCE
        is ConfigurationSection -> section(value)
        is Boolean -> JsonPrimitive(value)
        is Int -> tag("\$int", value.toString())
        is Long -> tag("\$long", value.toString())
        is BigInteger -> tag("\$big", value.toString())
        is Double -> JsonObject().also {
            it.addProperty("\$double", java.lang.Long.toHexString(java.lang.Double.doubleToRawLongBits(value)))
            it.addProperty("s", value.toString())
        }
        is String -> JsonPrimitive(value)
        is List<*> -> JsonArray().also { array -> value.forEach { array.add(rawValue(it)) } }
        is Map<*, *> -> JsonObject().also { out ->
            val members = JsonArray()
            value.forEach { (k, v) ->
                members.add(JsonArray().also {
                    it.add(k.toString())
                    it.add(rawValue(v))
                })
            }
            out.add("\$m", members)
        }
        else -> JsonObject().also {
            it.addProperty("\$other", value.javaClass.name)
            it.addProperty("s", value.toString())
        }
    }

    private fun typedNumber(number: Number): JsonElement = when (number) {
        is Int, is Long, is Short, is Byte -> tag("\$i", number.toLong().toString())
        is Float -> tag("\$f", Integer.toHexString(java.lang.Float.floatToRawIntBits(number)))
        is Double -> tag("\$d", java.lang.Long.toHexString(java.lang.Double.doubleToRawLongBits(number)))
        else -> tag("\$n", number.toString())
    }

    /** 与 common-core GoldenFixtureExport 相同的 Gson 树标注 */
    private fun typed(element: JsonElement): JsonElement = when {
        element.isJsonNull -> JsonNull.INSTANCE
        element.isJsonObject -> JsonObject().also { out ->
            val members = JsonArray()
            element.asJsonObject.entrySet().forEach { (key, value) ->
                members.add(JsonArray().also { pair ->
                    pair.add(key)
                    pair.add(typed(value))
                })
            }
            out.add("\$o", members)
        }
        element.isJsonArray -> JsonArray().also { out -> element.asJsonArray.forEach { out.add(typed(it)) } }
        else -> {
            val primitive = element.asJsonPrimitive
            if (primitive.isNumber) typedNumber(primitive.asNumber) else primitive
        }
    }

    private fun tag(name: String, value: String): JsonObject = JsonObject().also { it.addProperty(name, value) }
}
