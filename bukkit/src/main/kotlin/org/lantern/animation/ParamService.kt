package org.lantern.animation

import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import org.bukkit.Bukkit
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.bukkit.scheduler.BukkitTask
import org.lantern.LanternPlugin
import org.lantern.core.animgraph.def.ParamDef
import org.lantern.core.animgraph.def.ParamType
import org.lantern.network.NetworkHandler

/**
 * 服务端动画参数（客户端读作 `v.名字`）。只放客户端自己算不出来的东西：职业、buff、技能状态……
 *
 * 值有两个来源，显式设置优先：
 * - 显式：API / MythicMobs（lanternparam）/ 命令
 * - 规则：params.yml 里参数的 rules（目前按权限判定，只对玩家生效），每秒重算一次
 *
 * 下发的是实体全部服务端参数的快照（packet 26）：值变了推给范围内的观察者，
 * 新进入范围的观察者在下一轮补发（与载体绑定同一套补发方式）
 */
object ParamService {

    private class Entry {
        val explicit = ConcurrentHashMap<String, JsonPrimitive>()
        val ruled = ConcurrentHashMap<String, JsonPrimitive>()
        @Volatile var version = 0
    }

    private val entries = ConcurrentHashMap<UUID, Entry>()
    /** 实体 -> (观察者 -> 已同步的版本) */
    private val synced = ConcurrentHashMap<UUID, ConcurrentHashMap<UUID, Int>>()
    private var task: BukkitTask? = null
    private var ticks = 0

    fun start(plugin: LanternPlugin) {
        stop()
        task = Bukkit.getScheduler().runTaskTimer(plugin, Runnable { tick() }, 10L, 10L)
    }

    fun stop() {
        task?.cancel()
        task = null
    }

    fun reset() {
        entries.clear()
        synced.clear()
    }

    /** 参数声明：params.yml 的全局参数，其次任何一张图里声明的服务端参数 */
    fun declaration(name: String): ParamDef? {
        val defs = AnimationRegistry.bundle.defs
        defs.params[name]?.let { return it }
        for (graph in defs.graphs.values) {
            graph.params[name]?.takeIf { !it.derived }?.let { return it }
        }
        return null
    }

    /**
     * 设置参数，返回错误说明（null = 成功）。[value] 为 null 等于清除。
     * 数字参数接受数字或数字文本；布尔参数接受 true/false/1/0；枚举参数必须是声明过的取值
     */
    fun set(entity: Entity, name: String, value: Any?): String? {
        if (value == null) {
            clear(entity, name)
            return null
        }
        val def = declaration(name) ?: return "参数 '$name' 没有声明（写在 animation/ 的 params 段或图的 params 里）"
        val primitive = coerce(def, value) ?: return when (def.type) {
            ParamType.ENUM -> "参数 '$name' 只能取 ${def.values.joinToString()}"
            ParamType.BOOL -> "参数 '$name' 是布尔值，写 true 或 false"
            ParamType.NUMBER -> "参数 '$name' 是数字"
        }
        val entry = entries.computeIfAbsent(entity.uniqueId) { Entry() }
        if (entry.explicit.put(name, primitive) != primitive) changed(entity, entry)
        return null
    }

    fun clear(entity: Entity, name: String) {
        val entry = entries[entity.uniqueId] ?: return
        if (entry.explicit.remove(name) != null) changed(entity, entry)
    }

    fun get(entity: Entity, name: String): JsonPrimitive? {
        val entry = entries[entity.uniqueId] ?: return null
        return entry.explicit[name] ?: entry.ruled[name]
    }

    private fun coerce(def: ParamDef, value: Any): JsonPrimitive? = when (def.type) {
        ParamType.NUMBER -> when (value) {
            is Number -> JsonPrimitive(value.toDouble())
            else -> value.toString().toDoubleOrNull()?.let { JsonPrimitive(it) }
        }
        ParamType.BOOL -> when (value.toString().lowercase()) {
            "true", "1", "yes" -> JsonPrimitive(1.0)
            "false", "0", "no" -> JsonPrimitive(0.0)
            else -> null
        }
        ParamType.ENUM -> value.toString().takeIf { it in def.values }?.let { JsonPrimitive(it) }
    }

    private fun snapshot(entry: Entry): JsonObject {
        val obj = JsonObject()
        entry.ruled.forEach { (k, v) -> obj.add(k, v) }
        entry.explicit.forEach { (k, v) -> obj.add(k, v) }
        return obj
    }

    private fun changed(entity: Entity, entry: Entry) {
        entry.version++
        val values = snapshot(entry)
        val seen = synced.computeIfAbsent(entity.uniqueId) { ConcurrentHashMap() }
        NetworkHandler.nearbyViewers(entity).forEach { viewer ->
            NetworkHandler.sendAnimParams(viewer, entity.uniqueId, values)
            seen[viewer.uniqueId] = entry.version
        }
    }

    /** 进服补发视野内实体的参数 */
    fun syncTo(player: Player) {
        for ((uuid, entry) in entries) {
            val entity = Bukkit.getEntity(uuid) ?: continue
            if (!NetworkHandler.isNearby(entity, player)) continue
            NetworkHandler.sendAnimParams(player, uuid, snapshot(entry))
            synced.computeIfAbsent(uuid) { ConcurrentHashMap() }[player.uniqueId] = entry.version
        }
    }

    fun forget(uuid: UUID) {
        entries.remove(uuid)
        synced.remove(uuid)
    }

    fun forgetViewer(uuid: UUID) {
        synced.values.forEach { it.remove(uuid) }
    }

    private fun tick() {
        ticks++
        // 规则每秒重算一次（权限变更没有事件可听）
        if (ticks % 2 == 0) applyRules()
        for ((uuid, entry) in entries) {
            val entity = Bukkit.getEntity(uuid)
            if (entity == null || !entity.isValid) {
                if (entity == null && Bukkit.getPlayer(uuid) == null) forget(uuid)
                continue
            }
            val seen = synced.computeIfAbsent(uuid) { ConcurrentHashMap() }
            val inRange = HashSet<UUID>()
            var values: JsonObject? = null
            for (viewer in NetworkHandler.nearbyViewers(entity)) {
                inRange += viewer.uniqueId
                if (seen[viewer.uniqueId] == entry.version) continue
                val snapshot = values ?: snapshot(entry).also { values = it }
                NetworkHandler.sendAnimParams(viewer, uuid, snapshot)
                seen[viewer.uniqueId] = entry.version
            }
            seen.keys.retainAll(inRange)
        }
    }

    private fun applyRules() {
        val params = AnimationRegistry.bundle.json.getAsJsonObject("params") ?: return
        val ruled = params.entrySet().filter { (_, def) -> def.isJsonObject && def.asJsonObject.has("rules") }
        if (ruled.isEmpty()) return
        for (player in Bukkit.getOnlinePlayers()) {
            val updates = HashMap<String, JsonPrimitive?>()
            for ((name, def) in ruled) {
                val declaration = AnimationRegistry.bundle.defs.params[name] ?: continue
                val rules = def.asJsonObject.get("rules")?.takeIf { it.isJsonArray }?.asJsonArray ?: continue
                var value: JsonPrimitive? = null
                for (rule in rules) {
                    if (!rule.isJsonObject) continue
                    val r = rule.asJsonObject
                    if (!matches(player, r)) continue
                    value = r.get("value")?.takeIf { it.isJsonPrimitive }?.let { coerce(declaration, it.asString) }
                    break
                }
                updates[name] = value
            }
            val entry = entries.computeIfAbsent(player.uniqueId) { Entry() }
            var dirty = false
            for ((name, value) in updates) {
                val previous = if (value == null) entry.ruled.remove(name) else entry.ruled.put(name, value)
                if (previous != value) dirty = true
            }
            if (dirty) changed(player, entry)
        }
    }

    /** 规则条件：permission（有该权限）、world（在该世界）、gamemode；同一条规则内全部满足 */
    private fun matches(player: Player, rule: JsonObject): Boolean {
        rule.get("permission")?.asString?.let { if (!player.hasPermission(it)) return false }
        rule.get("world")?.asString?.let { if (!player.world.name.equals(it, ignoreCase = true)) return false }
        rule.get("gamemode")?.asString?.let { if (!player.gameMode.name.equals(it, ignoreCase = true)) return false }
        return true
    }
}
