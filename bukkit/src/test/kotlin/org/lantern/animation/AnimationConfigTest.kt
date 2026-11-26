package org.lantern.animation

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.bukkit.configuration.file.YamlConfiguration
import org.lantern.cache.CostumeCache
import org.lantern.core.animgraph.def.AnimBinding
import org.lantern.core.animgraph.def.AnimBundler
import org.lantern.core.animgraph.def.AnimSource
import org.lantern.core.animgraph.def.DefIssues
import org.lantern.core.animgraph.def.YamlJson

class AnimationConfigTest {

    private val resources = File("src/main/resources")

    @Test
    fun `yaml tree keeps line numbers and on keys`() {
        val loaded = YamlTree.load(
            """
            graphs:
              g:
                layers:
                  - name: base
                    node: "@idle"
                  - name: upper
                    slot: upper
                nodes:
                  m:
                    transitions:
                      - {from: a, to: b, on: x}
            """.trimIndent()
        )
        assertEquals(4, loaded.lineOf("graphs.g.layers.base"))
        assertEquals(7, loaded.lineOf("graphs.g.layers.upper.slot"))
        // 更深的路径找不到就退到最近的已知前缀
        assertEquals(5, loaded.lineOf("graphs.g.layers.base.node.clip"))
        assertEquals(11, loaded.lineOf("graphs.g.nodes.m.transitions[0].on"))
        // 键名 on 保持原样，不会被读成 true
        val transition = loaded.json.getAsJsonObject("graphs").getAsJsonObject("g").getAsJsonObject("nodes")
            .getAsJsonObject("m").getAsJsonArray("transitions")[0].asJsonObject
        assertTrue(transition.has("on"))
    }

    @Test
    fun `bundled defaults build without issues`() {
        val sources = ArrayList<AnimSource>()
        sources += AnimSource("<内置>", YamlTree.load(YamlJson.builtinSource()).json)
        sources += AnimSource("animation/example.yml", YamlTree.load(File(resources, "animation/example.yml")).json)
        val issues = DefIssues()
        val bindings = LinkedHashMap<String, AnimBinding>()
        val costumes = YamlConfiguration.loadConfiguration(File(resources, "costumes.yml"))
        costumes.getKeys(false).filter { it != "player-default" }.forEach { key ->
            val cache = CostumeCache(costumes.getConfigurationSection(key)!!)
            assertFalse(cache.legacyAnimations)
            AnimBinding.parse(cache.animation, "costumes.$key.animation", issues)?.let { bindings["costume:$key"] = it }
        }
        val models = YamlConfiguration.loadConfiguration(File(resources, "entityModels.yml"))
        models.getKeys(false).forEach { key ->
            val section = models.getConfigurationSection("$key.animation") ?: return@forEach
            AnimBinding.parse(AnimationRegistry.sectionToJson(section), "entityModels.$key.animation", issues)
                ?.let { bindings["model:$key"] = it }
        }
        val bundle = AnimBundler.build(sources, bindings)
        val all = issues.list + bundle.issues.list
        assertTrue(all.isEmpty(), all.joinToString("\n"))
        assertEquals("binding:costume:player_default", bundle.bindings["costume:player_default"])
        assertEquals("binding:model:example", bundle.bindings["model:example"])
        val graph = bundle.defs.graphs.getValue("binding:costume:player_default")
        assertEquals("待机", graph.clipsets.getValue("default").clips["idle"])
        assertEquals(listOf("base", "full", "posture", "upper", "look", "death"), graph.layers.map { it.name })
    }

    @Test
    fun `author mistakes point at file and line`() {
        val text = """
            graphs:
              knight:
                extends: lantern:humanoid
                clipset:
                  - {when: "q.item_lore_hass('重型')", use: heavy}
            actions:
              roll:
                key: left_alt
                slot: fulll
                clip: 前翻滚
        """.trimIndent()
        val loaded = YamlTree.load(text, "graphs/knight.yml")
        val bundle = AnimBundler.build(
            listOf(
                AnimSource("<内置>", YamlTree.load(YamlJson.builtinSource()).json),
                AnimSource("graphs/knight.yml", loaded.json)
            ),
            emptyMap()
        )
        val errors = bundle.issues.list.filter { it.error }
        val lore = errors.first { it.message.contains("item_lore_hass") }
        assertEquals("graphs/knight.yml", bundle.fileOf(lore))
        assertEquals(5, loaded.lineOf(lore.path))
        assertTrue(errors.any { it.message.contains("剪辑集 'heavy' 不存在") })
    }
}
