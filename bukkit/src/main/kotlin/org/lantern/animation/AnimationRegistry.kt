package org.lantern.animation

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import java.io.File
import org.bukkit.ChatColor
import org.bukkit.configuration.ConfigurationSection
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.lantern.LanternPlugin
import org.lantern.config.Configurations
import org.lantern.core.animgraph.def.ActionDef
import org.lantern.core.animgraph.def.AnimBinding
import org.lantern.core.animgraph.def.AnimBundle
import org.lantern.core.animgraph.def.AnimBundler
import org.lantern.core.animgraph.def.AnimSource
import org.lantern.core.animgraph.def.DefIssue
import org.lantern.core.animgraph.def.DefIssues
import org.lantern.core.animgraph.def.GraphDef
import org.lantern.core.animgraph.def.YamlJson
import org.lantern.handler.CacheHandler
import org.lantern.handler.CostumeAssignmentHandler

/**
 * 动画定义注册表：内置定义 + plugins/Lantern/animation/ 下的全部 yml + 外观/模型的动画绑定，
 * 打包、展开 extends、整体校验后得到一份扁平定义，进服与 /lantern reload 时整份下发。
 *
 * 校验问题按 文件:行 打进控制台；有错的条目带默认值继续用，不让一处笔误拖垮整个动画系统
 */
object AnimationRegistry {

    const val DIRECTORY = "animation"

    @Volatile
    var bundle: AnimBundle = AnimBundler.build(emptyList(), emptyMap())
        private set

    /** 最近一次加载的问题，带文件与行号（/lantern anim validate 用） */
    @Volatile
    var report: List<String> = emptyList()
        private set

    private var lineTables: Map<String, YamlTree.Loaded> = emptyMap()

    /** 实体自定义名（去色）-> entityModels.yml 条目名 */
    @Volatile
    private var modelsByName: Map<String, String> = emptyMap()

    fun load(plugin: LanternPlugin) {
        val dir = File(plugin.dataFolder, DIRECTORY)
        if (!dir.exists()) {
            dir.mkdirs()
            runCatching { plugin.saveResource("$DIRECTORY/example.yml", false) }
        }
        val sources = ArrayList<AnimSource>()
        val tables = HashMap<String, YamlTree.Loaded>()
        val loadErrors = ArrayList<String>()

        val builtin = YamlTree.load(YamlJson.builtinSource(), BUILTIN)
        sources += AnimSource(BUILTIN, builtin.json)
        tables[BUILTIN] = builtin

        dir.walkTopDown()
            .filter { it.isFile && (it.extension == "yml" || it.extension == "yaml") }
            .sortedBy { it.path }
            .forEach { file ->
                val name = file.relativeTo(plugin.dataFolder).path.replace('\\', '/')
                try {
                    val loaded = YamlTree.load(file)
                    sources += AnimSource(name, loaded.json)
                    tables[name] = loaded
                } catch (e: YamlTree.YamlError) {
                    loadErrors += e.message ?: name
                }
            }

        val bindingIssues = DefIssues()
        val bindings = LinkedHashMap<String, AnimBinding>()
        CacheHandler.costumes.forEach { (id, costume) ->
            if (costume.legacyAnimations) {
                loadErrors += "costumes.yml 的 $id 还在用旧的 animations.states 写法，" +
                    "请改成 animation: {graph: lantern:humanoid, library: 动画库, clips: {idle: 剪辑名}}"
            }
            AnimBinding.parse(costume.animation, "costumes.$id.animation", bindingIssues)?.let { bindings["costume:$id"] = it }
        }
        val models = Configurations.models
        val byName = HashMap<String, String>()
        models.getKeys(false).forEach { key ->
            val section = models.getConfigurationSection(key) ?: return@forEach
            section.getString("name")?.let { n -> byName[ChatColor.stripColor(n.replace('&', '§')) ?: n] = key }
            if (section.contains("animations") || (section.isString("animation"))) {
                loadErrors += "entityModels.yml 的 $key 还在用旧的 animations / animation 写法，" +
                    "请改成 animation: {graph: lantern:humanoid, library: 动画库, clips: {idle: 剪辑名}}"
            }
            val binding = section.getConfigurationSection("animation") ?: return@forEach
            AnimBinding.parse(sectionToJson(binding), "entityModels.$key.animation", bindingIssues)?.let { bindings["model:$key"] = it }
        }

        val built = AnimBundler.build(sources, bindings)
        bundle = built
        lineTables = tables
        modelsByName = byName

        val lines = ArrayList<String>()
        lines += loadErrors.map { "错误 $it" }
        bindingIssues.list.forEach { lines += format(it, null) }
        built.issues.list.forEach { lines += format(it, built.fileOf(it)) }
        report = lines

        val log = plugin.logger
        lines.forEach { if (it.startsWith("错误")) log.severe("[动画] $it") else log.warning("[动画] $it") }
        log.info(
            "[动画] 已加载 ${built.defs.graphs.size} 张图、${built.defs.actions.size} 个动作、" +
                "${built.defs.rigs.size} 个骨架、${built.defs.params.size} 个服务端参数" +
                if (lines.isEmpty()) "" else "（${lines.count { it.startsWith("错误") }} 个错误，${lines.count { !it.startsWith("错误") }} 个警告）"
        )
    }

    private fun format(issue: DefIssue, file: String?): String {
        val table = file?.let { lineTables[it] }
        val line = table?.lineOf(issue.path)
        val where = when {
            file == null -> issue.path
            line != null -> "$file:$line（${issue.path}）"
            else -> "$file（${issue.path}）"
        }
        return "${if (issue.error) "错误" else "警告"} $where：${issue.message}"
    }

    // ------------------------------------------------------------ 查询

    /** 外观对应的图 id；外观没配动画为 null */
    fun graphOfCostume(id: String): String? = bundle.bindings["costume:$id"]

    /** entityModels.yml 条目对应的图 id */
    fun graphOfModel(key: String): String? = bundle.bindings["model:$key"]

    /** 实体当前用的图：玩家看整替外观，生物按自定义名匹配 entityModels.yml */
    fun graphOf(entity: Entity): GraphDef? {
        val id = graphIdOf(entity) ?: return null
        return bundle.defs.graphs[id]
    }

    fun graphIdOf(entity: Entity): String? {
        if (entity is Player) {
            val costume = CostumeAssignmentHandler.get(entity.uniqueId)?.get("full_body")
                ?: CacheHandler.defaultPlayerCostume
                ?: return null
            return graphOfCostume(costume)
        }
        val name = entity.customName ?: return null
        val stripped = ChatColor.stripColor(name) ?: name
        val key = modelsByName[stripped] ?: return null
        return graphOfModel(key)
    }

    fun action(id: String): ActionDef? = bundle.defs.actions[id]

    /** 实体的图允许它做这个动作 */
    fun allows(entity: Entity, actionId: String): Boolean = graphOf(entity)?.actions?.contains(actionId) == true

    // ------------------------------------------------------------ 工具

    /** Bukkit 配置段 -> json（外观/模型里的 animation 绑定段） */
    fun sectionToJson(section: ConfigurationSection): JsonObject {
        val obj = JsonObject()
        for (key in section.getKeys(false)) {
            obj.add(key, valueToJson(section.get(key)))
        }
        return obj
    }

    private fun valueToJson(value: Any?): JsonElement = when (value) {
        null -> JsonNull.INSTANCE
        is ConfigurationSection -> sectionToJson(value)
        is List<*> -> JsonArray().also { arr -> value.forEach { arr.add(valueToJson(it)) } }
        is Map<*, *> -> YamlJson.toJson(value)
        is Boolean -> JsonPrimitive(value)
        is Number -> JsonPrimitive(value)
        else -> JsonPrimitive(value.toString())
    }

    private const val BUILTIN = "<内置>"
}
