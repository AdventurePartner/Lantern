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
        root.add("animation", animationSamples())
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

    /**
     * 动画定义打包：内置定义 + 默认 animation/example.yml + 默认外观与模型的绑定，
     * 展开 extends 后的扁平定义与校验问题。Rust 移植的打包器要逐字节对上
     */
    private fun animationSamples(): JsonObject {
        val result = JsonObject()
        val sources = ArrayList<org.lantern.core.animgraph.def.AnimSource>()
        val builtin = org.lantern.animation.YamlTree.load(org.lantern.core.animgraph.def.YamlJson.builtinSource(), "<内置>")
        sources += org.lantern.core.animgraph.def.AnimSource("<内置>", builtin.json)
        File(resources, "animation").walkTopDown().filter { it.isFile && it.extension == "yml" }.sortedBy { it.path }.forEach { f ->
            val name = "animation/" + f.relativeTo(File(resources, "animation")).invariantSeparatorsPath
            sources += org.lantern.core.animgraph.def.AnimSource(name, org.lantern.animation.YamlTree.load(f).json)
        }
        val issues = org.lantern.core.animgraph.def.DefIssues()
        val bindings = LinkedHashMap<String, org.lantern.core.animgraph.def.AnimBinding>()
        val costumes = YamlConfiguration.loadConfiguration(File(resources, "costumes.yml"))
        costumes.getKeys(false).filter { it != "player-default" }.forEach { key ->
            val cache = CostumeCache(costumes.getConfigurationSection(key) ?: return@forEach)
            org.lantern.core.animgraph.def.AnimBinding.parse(cache.animation, "costumes.$key.animation", issues)
                ?.let { bindings["costume:$key"] = it }
        }
        val models = YamlConfiguration.loadConfiguration(File(resources, "entityModels.yml"))
        models.getKeys(false).forEach { key ->
            val section = models.getConfigurationSection("$key.animation") ?: return@forEach
            org.lantern.core.animgraph.def.AnimBinding.parse(
                org.lantern.animation.AnimationRegistry.sectionToJson(section), "entityModels.$key.animation", issues
            )?.let { bindings["model:$key"] = it }
        }
        val bundle = org.lantern.core.animgraph.def.AnimBundler.build(sources, bindings)
        result.add("defs", typed(bundle.json))
        result.add("bindings", JsonObject().also { o -> bundle.bindings.forEach { (k, v) -> o.addProperty(k, v) } })
        result.add("issues", JsonArray().also { arr ->
            (issues.list + bundle.issues.list).forEach { issue ->
                arr.add(JsonObject().also {
                    it.addProperty("path", issue.path)
                    it.addProperty("error", issue.error)
                    it.addProperty("message", issue.message)
                })
            }
        })
        result.add("broken", brokenAnimationSample(sources))
        result.add("yamlTree", yamlTreeSamples())
        return result
    }

    /**
     * 故意写错的定义：未知字段与拼写提示、严格模式下的 molang 错误、写错的时间、不存在的剪辑集/图/遮罩/节点/动作、
     * 继承成环、YAML 的 on: 键、跨文件重复定义、绑定到不存在的图……接在默认来源后面一起打包。
     * 问题带上所在文件与行号（AnimationRegistry.format 用的那两样）
     */
    private fun brokenAnimationSample(defaults: List<org.lantern.core.animgraph.def.AnimSource>): JsonObject {
        val result = JsonObject()
        val sources = ArrayList(defaults)
        val tables = HashMap<String, org.lantern.animation.YamlTree.Loaded>()
        tables["<内置>"] = org.lantern.animation.YamlTree.load(org.lantern.core.animgraph.def.YamlJson.builtinSource(), "<内置>")
        val sourceArray = JsonArray()
        brokenAnimationFiles.forEach { (file, text) ->
            val loaded = org.lantern.animation.YamlTree.load(text, file)
            sources += org.lantern.core.animgraph.def.AnimSource(file, loaded.json)
            tables[file] = loaded
            sourceArray.add(JsonObject().also {
                it.addProperty("file", file)
                it.addProperty("text", text)
            })
        }
        result.add("sources", sourceArray)
        result.addProperty("costumes", brokenCostumes)
        result.addProperty("models", brokenModels)

        val issues = org.lantern.core.animgraph.def.DefIssues()
        val bindings = LinkedHashMap<String, org.lantern.core.animgraph.def.AnimBinding>()
        val costumes = load(brokenCostumes) ?: error("broken costumes")
        val legacy = JsonObject()
        costumes.getKeys(false).forEach { key ->
            val cache = CostumeCache(costumes.getConfigurationSection(key) ?: return@forEach)
            legacy.addProperty(key, cache.legacyAnimations)
            org.lantern.core.animgraph.def.AnimBinding.parse(cache.animation, "costumes.$key.animation", issues)
                ?.let { bindings["costume:$key"] = it }
        }
        result.add("legacy", legacy)
        val models = load(brokenModels) ?: error("broken models")
        models.getKeys(false).forEach { key ->
            val section = models.getConfigurationSection("$key.animation") ?: return@forEach
            org.lantern.core.animgraph.def.AnimBinding.parse(
                org.lantern.animation.AnimationRegistry.sectionToJson(section), "entityModels.$key.animation", issues
            )?.let { bindings["model:$key"] = it }
        }
        val bundle = org.lantern.core.animgraph.def.AnimBundler.build(sources, bindings)
        result.add("defs", typed(bundle.json))
        result.add("bindings", JsonObject().also { o -> bundle.bindings.forEach { (k, v) -> o.addProperty(k, v) } })
        result.add("issues", JsonArray().also { arr ->
            issues.list.forEach { issue -> arr.add(issueJson(issue, null, null)) }
            bundle.issues.list.forEach { issue ->
                val file = bundle.fileOf(issue)
                arr.add(issueJson(issue, file, tables[file]?.lineOf(issue.path)))
            }
        })
        val defs = bundle.defs
        result.add("counts", JsonObject().also {
            it.addProperty("rigs", defs.rigs.size)
            it.addProperty("graphs", defs.graphs.size)
            it.addProperty("actions", defs.actions.size)
            it.addProperty("params", defs.params.size)
        })
        result.add("slots", JsonObject().also { o ->
            defs.graphs.forEach { (id, graph) ->
                o.add(id, JsonObject().also { s -> graph.slots.forEach { (k, v) -> s.addProperty(k, v) } })
            }
        })
        result.add("graphActions", JsonObject().also { o ->
            defs.graphs.forEach { (id, graph) -> o.add(id, JsonArray().also { a -> graph.actions.forEach(a::add) }) }
        })
        return result
    }

    private fun issueJson(issue: org.lantern.core.animgraph.def.DefIssue, file: String?, line: Int?): JsonObject =
        JsonObject().also {
            it.addProperty("path", issue.path)
            it.addProperty("error", issue.error)
            it.addProperty("message", issue.message)
            it.add("file", file?.let(::JsonPrimitive) ?: JsonNull.INSTANCE)
            it.add("line", line?.let(::JsonPrimitive) ?: JsonNull.INSTANCE)
        }

    /** YamlTree 的标量类型、合并键、具名列表项路径与行号；加载失败的只比较是否失败 */
    private fun yamlTreeSamples(): JsonArray {
        val array = JsonArray()
        yamlTreeTexts.forEach { (text, paths) ->
            array.add(JsonObject().also { sample ->
                sample.addProperty("text", text)
                try {
                    val loaded = org.lantern.animation.YamlTree.load(text, "t.yml")
                    sample.add("tree", typed(loaded.json))
                    sample.add("lines", JsonObject().also { o ->
                        paths.forEach { p -> o.add(p, loaded.lineOf(p)?.let(::JsonPrimitive) ?: JsonNull.INSTANCE) }
                    })
                } catch (e: org.lantern.animation.YamlTree.YamlError) {
                    sample.addProperty("error", e.message)
                }
            })
        }
        return array
    }

    private val yamlTreeTexts = listOf(
        "i: 12\no: 012\nh: 0x1F\nu: 1_000\nbig: 9223372036854775808\nneg: -7\nplus: +7\nf: 1.5\nf2: 1_000.5\n" +
            "f3: 1e5\nf4: .5\ninf: -.inf\nnan: .NaN\nsx: 1:30\nb1: yes\nb2: !!bool y\nb3: !!bool nope\nn: ~\ne:\n" +
            "s: !!str 12\ni2: !!int '7'\nq: 'on'\non: off\ntrue: 1\n'<<': 2\nt: 2001-12-14\nlist: [1, a, ~, {k: v}]\n"
            to listOf("i", "on", "true", "list", "list[2]", "list[3].k", "missing", "list[9]"),
        "base: &b {k1: 1, k2: 2}\nd:\n  k2: 20\n  <<: *b\n  k3: 30\nm2:\n  <<: [*b, {k4: 4}]\nlist: [*b, {name: x}]\n"
            to listOf("d.k1", "d.k2", "d.k3", "m2.k4", "list[0]", "list.x", "list.x.name", "base.k1"),
        "layers:\n  - name: base\n    node: x\n  - {name: 3, v: 1}\n  - plain\n  -\n    name: late\n" +
            "  - [nested, list]\n  - name:\n    v: 2\n"
            to listOf(
                "layers.base", "layers.base.node", "layers[0]", "layers.3.v", "layers[2]", "layers.late",
                "layers[3]", "layers[4][1]", "layers.base.node.deep[3].x", "layers"
            ),
        "# only comments\n" to emptyList(),
        "- top\n- level\n" to emptyList(),
        "a: [1\n" to emptyList(),
        "a: 1\n---\nb: 2\n" to emptyList(),
        "k: *missing\n" to emptyList()
    )

    private val brokenAnimationFiles = listOf(
        "animation/broken/a.yml" to """
            |rigs:
            |  knight_rig:
            |    alias:
            |      hand: rightitem
            |    masks:
            |      arms: [RightArm, leftarm]
            |      legs: {rest-of: torso}
            |      weights: {head: 0.5, body: abc, tail: 2}
            |      bad: 5
            |
            |graphs:
            |  knight:
            |    extends: lantern:humanoid
            |    rigg: x
            |    params:
            |      stamina: {type: number, default: 5, damp: 0.2, delay: 0.1, expr: "q.health * 2"}
            |      mood: {type: enum, values: [calm, angry], default: happy}
            |      Bad Name: 1
            |      broken_expr: "q.no_such_query + 1"
            |      enum_expr: {type: enum, values: [a], expr: "1"}
            |      flag: {type: bool, default: yes}
            |      weird: {type: text}
            |      lonely: {damp: {rise: 20, fall: x}}
            |      flist: {type: [enum], values: x}
            |    clipsets:
            |      default:
            |        library: animations/knight.json
            |        clips: {idle: 待机, walk: [a, b]}
            |      heavy: {extends: missing_set, clips: {idle: 重}}
            |      loop_a: {extends: loop_b}
            |      loop_b: {extends: loop_a}
            |      notmap: 3
            |    clipset:
            |      - {when: "q.is_sneaking", use: heavy}
            |      - {when: "q.bogus", use: defualt}
            |      - {use: ""}
            |      - 7
            |    nodes:
            |      cyc_a: cyc_b
            |      cyc_b: {ref: cyc_a}
            |      blend:
            |        blend1d:
            |          by: "q.ground_speed"
            |          points: {0: "@idle", fast: "@run", 4.3: {clip: "@walk", speed: "v.unknown_var"}}
            |      blend_b:
            |        blend1d:
            |          points:
            |            - {at: 1, node: "@walk"}
            |            - {at: x, clip: "@run"}
            |            - {at: 0, clip: "@idle", loop: forever}
            |            - {at: 0.5, node: ~}
            |            - 5
            |      plane:
            |        blend2d:
            |          x: "q.yaw"
            |          points:
            |            - {at: [0, 0], node: "@idle"}
            |            - {at: [1], node: "@walk"}
            |            - {at: [2, 2], clip: "@run", extra: 1}
            |      two: {clip: "@a", ref: b}
            |      none_kind: {speed: 1}
            |      sel:
            |        select:
            |          - {clip: "@idle"}
            |          - {when: "q.is_moving", clip: "@walk", transition: fast}
            |          - {when: "v.mood == 'calm'", ref: blend, exit: 0.1}
            |        transition: 9
            |      machine:
            |        states:
            |          idle: {clip: "@idle", enter: "v.stamina = 1", tags: [rest]}
            |          run: {clip: "@run", exit: "v.mood = 'calm'", min-time: -1}
            |          slotted: {slot: special, idle: "@idle"}
            |        entry: walk
            |        transitions:
            |          - {from: idle, to: run, on: jump}
            |          - {from: [idle, nowhere], to: runn, trigger: "Bad Trigger", after: "abc%", duration: 0.2}
            |          - {to: idle, true: land, priority: 2, allow-self: maybe}
            |          - {from: any, to: idle, when: "q.is_on_ground &&", after: 12t}
            |          - {from: "*", to: run, after: "-1"}
            |          - {from: run, to: idle, when: "v.stamina = 2", priority: 5, force: yes}
            |          - nope
            |    layers:
            |      - {name: base, node: missing_node}
            |      - {name: base, slot: upper}
            |      - {node: cyc_a, blend: multiply, mask: {upper_body: 0.5, wings: {rot: 1, pos: "q.bad"}, legs: [1]}}
            |      - {name: hello}
            |      - 42
            |      - {name: rest, node: {states: {}}}
            |      - {name: machine, node: machine, weight: "v.flag"}
            |      - {name: sel, node: sel, blend: ADD, mask: lower_body}
            |    actions: [-lantern:attack, +knight_combo, roll, ghost_action, local_with_windows]
            |    override:
            |      ground.select.12: {clip: "@idle_tired"}
            |      locomotion.states.nothing.clip: "@x"
            |      layers.full.weight: "0.5"
            |      layers.nobody: {}
            |      "...": 1
            |      layers.base.name.x: 1
            |      layers.2.mask: {upper_body: 1}
            |  loop_x:
            |    extends: loop_y
            |    layers: [{name: a, node: "@a"}]
            |  loop_y:
            |    extends: loop_x
            |  orphan:
            |    extends: nowhere
            |    rig: knight_rig_missing
            |    clipsets: {main: {clips: {a: b}}}
            |    layers: [{name: only, node: "@only", mask: lower_body}, {name: only, node: missing_node}]
            |    actions: roll
            |  self_ref:
            |    extends: self_ref
            |    rig: knight_rig
            |    layers: [{name: l, slot: s, mask: {arms: 1, legs: 1, armz: 1}}]
            |  child_first:
            |    extends: parent_later
            |    actions: [+roll, -lantern:hurt]
            |  parent_later:
            |    extends: lantern:humanoid
            |    clipset: default
            |    layers: [{name: extra, node: {slot: extra_slot}}]
            |  str_graph: hello
            |
            |actions:
            |  knight_combo:
            |    trigger: attack
            |    slot: upper
            |    window: 0.7
            |    suppress-vanilla-attack: true
            |    length: 0.75
            |    clip: ignored
            |    steps:
            |      - clip: 左砍
            |        cancel: 70%
            |        events:
            |          - {at: 0.35, server: {mm-skill: SwordDamage}}
            |          - {at: 0.3, camera: {action: shake, amplitude: 0.2}}
            |          - {at: 10t, sound: lantern:hit, volume: 2}
            |          - {at: abc, script: "v.combo = v.combo + 1"}
            |          - {particle: flame}
            |          - {at: 0.1, sound: x, command: say hi}
            |          - {at: 0.2}
            |          - {at: 0.4, camera: 5}
            |          - {at: 50%, script: "v.stamina = v.stamina - 1"}
            |          - oops
            |      - clip:
            |          by-direction: {forward: 前, upward: 上, left: [x]}
            |        branch: {use: heavy_finisher, attack: knight_combo, jump: [1]}
            |        windows:
            |          invulnerable: [0, 0.5]
            |          suppress-attack: [[0, 0.1], [0.2, abc%]]
            |          lock: {attack: [0, 0.6], fly: [0, 1], move: [1, 2, 3], Jump: [5t, 1s]}
            |        motion: {distance: 100, curve: bouncy}
            |      - 3
            |      - {clip: x, blend-in: 1, blend: {in: 0.2}, speed: -2, loop: on, cancel: 0.4s}
            |    on-finish: missing_follow_up
            |  roll:
            |    key: left_alt
            |    trigger: Jump!
            |    authority: maybe
            |    cooldown: -1
            |    when: "q.is_on_ground ="
            |    slot: nowhere
            |    priority: high
            |    blend: {in: 9, ot: 1}
            |    speed: 20
            |    loop: perhaps
            |    clip:
            |      by-direction: {}
            |  ghost_confirmed:
            |    authority: confirmed
            |    clip: "@x"
            |  local_with_windows:
            |    trigger: spawn
            |    clip: "@spawn"
            |    windows: {invulnerable: [0, 1]}
            |    events: [{at: 0, server: {command: say hi}}]
            |  no_clip:
            |    slot: full
            |    on-finish: kill
            |  steps_empty:
            |    steps: []
            |  notmap_action: 5
            |  lantern:hurt:
            |    clip: dup
            |  dir_combo:
            |    key: ctrl+q
            |    authority: Server
            |    length: soon
            |    interruptible: no
            |    exclusive: true
            |    on-finish: dir_combo
            |    clip: {by-direction: {forward_left: a, none: b}}
            |
            |params:
            |  class:
            |    type: enum
            |    values: [none, warrior]
            |    default: mage
            |    expr: "1"
            |    rules: [{value: warrior, permission: x}]
            |  level: {type: number, default: abc, damp: 0.1, colour: red}
            |  "Bad": 1
            |  plain: 5
            |
            |extra_section:
            |  a: 1
            |""".trimMargin(),
        "animation/broken/b.yml" to """
            |rigs:
            |  knight_rig: {}
            |graphs:
            |  knight:
            |    layers: []
            |actions: [not, a, map]
            |params:
            |""".trimMargin()
    )

    private val brokenCostumes = """
        |good:
        |  animation: {graph: knight}
        |lost:
        |  animation:
        |    graph: no_such_graph
        |    library: x.json
        |    clips: {idle: a, walk: [1, 2], n: 3}
        |    extra: 1
        |old:
        |  animations:
        |    states: {idle: a}
        |plain:
        |  display-name: x
        |rigged:
        |  animation: {rig: lantern:humanoid}
        |""".trimMargin()

    private val brokenModels = """
        |m1:
        |  name: "&cBoss"
        |  animation:
        |    graph: lantern:humanoid
        |    rig: knight_rig
        |    clips: {idle: 待机}
        |m2:
        |  name: x
        |  animation: old
        |m3:
        |  animation:
        |    graph: ghost
        |    graph2: 1
        |""".trimMargin()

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
                    it.add("animation", cache.animation?.let { a -> typed(a) } ?: JsonNull.INSTANCE)
                    it.addProperty("legacyAnimations", cache.legacyAnimations)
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
            it.addProperty("format", images.damage.normal.format)
            it.addProperty("color", images.damage.normal.color)
            it.add("minDamage", typedNumber(images.damage.normal.minDamage))
            it.addProperty("mergeMs", images.damage.normal.mergeMs.toString())
            it.add("radius", typedNumber(images.damage.normal.radius))
            it.addProperty("animation", images.damage.normal.animation)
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
