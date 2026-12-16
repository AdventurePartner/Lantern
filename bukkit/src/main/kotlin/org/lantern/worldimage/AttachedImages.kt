package org.lantern.worldimage

import com.google.gson.JsonObject
import me.clip.placeholderapi.PlaceholderAPI
import org.bukkit.Bukkit
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.entity.EntityDeathEvent
import org.bukkit.scheduler.BukkitTask
import org.lantern.LanternPlugin
import org.lantern.core.image.ImageVars
import org.lantern.handler.CacheHandler
import org.lantern.network.NetworkHandler
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * 挂在实体上的常驻世界图片（头顶称号、怪物血量文字）与实体变量的登记表（服务端权威侧）。
 *
 * 一只实体可以挂多个槽位（title、guild……），同一槽位重挂即替换。文字里的 `%键%` 取这只实体的
 * 变量表，变量单独走 opcode 31：只改变量不重发图片，称号自带的循环动画不会重播。
 *
 * 观察者：挂上时发给实体周围（animation-broadcast-radius）的玩家，之后每秒给新走进范围的补发。
 * 已同步的观察者走远了也不摘掉（只在退服时摘）——撤下与变量更新照样发给他，否则他手里那份
 * 旧称号会在实体回到视野时重新冒出来，而服务端以为他根本没有。
 *
 * 回收：非玩家实体死亡立即撤下；找不到实体、而它最后所在的区块连同实体都已加载的，连续三次
 * （约 3 秒）判定为没了——区块没加载不算，实体还会回来。玩家的挂载跨死亡、换世界、退服保留。
 * 表是纯内存的，重启后清空：长期称号由称号插件在玩家进服时挂上。
 *
 * 写操作都在主线程（[org.lantern.api.LanternWorldImages] 负责转线程）；容器是并发的，任意线程可读。
 */
object AttachedImages {

    private class Slot(val template: String, val json: JsonObject)

    private class Holder(val uuid: UUID, val isPlayer: Boolean) {
        val slots = ConcurrentHashMap<String, Slot>()
        val variables = ConcurrentHashMap<String, String>()
        /** 收到过这只实体全量同步（变量 + 全部槽位）的玩家 */
        val viewers: MutableSet<UUID> = ConcurrentHashMap.newKeySet()
        var worldId: UUID? = null
        var chunkX = 0
        var chunkZ = 0
        var misses = 0

        fun remember(entity: Entity) {
            val location = entity.location
            worldId = location.world?.uid
            chunkX = location.blockX shr 4
            chunkZ = location.blockZ shr 4
        }
    }

    /** 连续几次确认找不到才判定实体没了（同 BindRegistry：区块加载与实体加载有先后） */
    private const val MISSES_BEFORE_DROP = 3

    private val holders = ConcurrentHashMap<UUID, Holder>()
    private var task: BukkitTask? = null

    /**
     * 挂上（或替换）一个槽位。主线程调用。
     * @param overrides 实例级覆盖项（text、color、texture、scale、offset……），id/template/bind/age 由这里管
     * @return 失败原因，成功返回 null
     */
    fun attach(entity: Entity, slot: String, template: String, overrides: JsonObject?): String? {
        if (slot.isBlank()) return "槽位名不能为空"
        val templateJson = CacheHandler.worldImages.images[template]
            ?: return "worldImages.yml 里没有模板 '$template'"
        val holder = holderOf(entity)
        val json = AttachedImageJson.instance(entity.uniqueId, slot, template, overrides)
        holder.slots[slot] = Slot(template, json)

        val prefilled = prefillPlaceholders(entity, holder, AttachedImageJson.text(json, templateJson))
        val synced = onlineViewers(holder)
        if (prefilled.isNotEmpty()) NetworkHandler.sendWorldImageVariables(synced, holder.uuid, prefilled)
        WorldImageService.spawn(synced, listOf(json))
        syncNearby(entity, holder)
        return null
    }

    /** 撤下一个槽位。主线程调用 */
    fun detach(uuid: UUID, slot: String): Boolean {
        val holder = holders[uuid] ?: return false
        holder.slots.remove(slot) ?: return false
        val synced = onlineViewers(holder)
        WorldImageService.remove(synced, listOf(AttachedImageJson.id(uuid, slot)))
        if (holder.slots.isEmpty()) release(holder, synced)
        return true
    }

    /** 撤下全部槽位（变量留在服务端，再挂上时照样生效）。主线程调用 */
    fun detachAll(uuid: UUID): Boolean {
        val holder = holders[uuid] ?: return false
        if (holder.slots.isEmpty()) return false
        val ids = holder.slots.keys.map { AttachedImageJson.id(uuid, it) }
        holder.slots.clear()
        val synced = onlineViewers(holder)
        WorldImageService.remove(synced, ids)
        release(holder, synced)
        return true
    }

    /**
     * 写变量：值为 null 删除该键。只把真变了的键发给已同步的观察者；实体还没挂图片时只记在服务端，
     * 挂上时随全量同步下发。主线程调用
     */
    fun setVariables(entity: Entity, values: Map<String, String?>) {
        val holder = holderOf(entity)
        val changed = LinkedHashMap<String, String>()
        val cleared = ArrayList<String>()
        values.forEach { (key, value) ->
            if (!validKey(key)) {
                LanternPlugin.instance.logger.warning("世界图片变量名 '$key' 不能为空、不能含空白或 %，已忽略")
                return@forEach
            }
            if (value == null) {
                if (holder.variables.remove(key) != null) cleared.add(key)
            } else if (holder.variables.put(key, value) != value) {
                changed[key] = value
            }
        }
        if (changed.isNotEmpty() || cleared.isNotEmpty()) {
            NetworkHandler.sendWorldImageVariables(onlineViewers(holder), holder.uuid, changed, cleared)
        }
        if (holder.slots.isEmpty() && holder.variables.isEmpty()) holders.remove(holder.uuid)
    }

    fun getVariable(uuid: UUID, key: String): String? = holders[uuid]?.variables?.get(key)

    fun getVariables(uuid: UUID): Map<String, String> = holders[uuid]?.variables?.let { HashMap(it) } ?: emptyMap()

    fun slots(uuid: UUID): Set<String> = holders[uuid]?.slots?.keys?.toSet() ?: emptySet()

    fun templateOf(uuid: UUID, slot: String): String? = holders[uuid]?.slots?.get(slot)?.template

    fun viewerCount(uuid: UUID): Int = holders[uuid]?.viewers?.size ?: 0

    /** 玩家目标且装了 PlaceholderAPI 时按 PAPI 解析，否则原样返回（命令与 MM 机制写变量用） */
    fun withPlaceholders(entity: Entity, text: String): String =
        if (entity is Player && papiAvailable()) PlaceholderAPI.setPlaceholders(entity, text) else text

    /** 登录补发：视野内还没收到过的实体做一次全量同步 */
    fun syncTo(player: Player) {
        holders.values.forEach { holder ->
            if (holder.slots.isEmpty() || player.uniqueId in holder.viewers) return@forEach
            val entity = Bukkit.getEntity(holder.uuid) ?: return@forEach
            if (!NetworkHandler.isNearby(entity, player)) return@forEach
            sendFull(player, holder)
        }
    }

    /** 玩家退服：从各实体的已同步集合里摘掉，重新进服会重新收到 */
    fun forgetViewer(viewer: UUID) {
        holders.values.forEach { it.viewers.remove(viewer) }
    }

    /** 实体确定没了（死亡）：撤下全部挂载并清掉客户端的变量表 */
    fun onEntityGone(uuid: UUID) {
        holders[uuid]?.let(::drop)
    }

    /** /lantern reload 之后：模板被删掉的挂载撤下（客户端解析不了，留着服务端会以为还挂着） */
    fun onTemplatesReloaded() {
        val templates = CacheHandler.worldImages.images
        holders.values.toList().forEach { holder ->
            holder.slots.entries.filter { it.value.template !in templates }.forEach { (slot, attached) ->
                LanternPlugin.instance.logger.warning(
                    "世界图片模板 '${attached.template}' 已不存在，撤下实体 ${holder.uuid} 的槽位 '$slot'"
                )
                detach(holder.uuid, slot)
            }
        }
    }

    /** 每秒一轮：新走进范围的观察者补发、确认消失的实体回收 */
    fun start(plugin: LanternPlugin) {
        stop()
        task = Bukkit.getScheduler().runTaskTimer(plugin, Runnable { tick() }, 20L, 20L)
    }

    fun stop() {
        task?.cancel()
        task = null
    }

    fun reset() {
        stop()
        holders.clear()
    }

    private fun tick() {
        for (holder in holders.values.toList()) {
            val entity = Bukkit.getEntity(holder.uuid)
            if (entity == null || !entity.isValid) {
                // 玩家跨死亡、退服保留；其余实体只在确认没了时回收
                if (!holder.isPlayer && isGone(holder)) drop(holder)
                continue
            }
            holder.misses = 0
            holder.remember(entity)
            if (holder.slots.isNotEmpty()) syncNearby(entity, holder)
        }
    }

    /**
     * Bukkit.getEntity 对「区块没加载」和「实体没了」都返回 null。最后所在的区块连同实体都已加载
     * 却还找不到，才算一次未命中；区块没加载时清零，等它回来
     */
    private fun isGone(holder: Holder): Boolean {
        val world = holder.worldId?.let { Bukkit.getWorld(it) }
        if (world == null || !world.isChunkLoaded(holder.chunkX, holder.chunkZ) ||
            !world.getChunkAt(holder.chunkX, holder.chunkZ).isEntitiesLoaded
        ) {
            holder.misses = 0
            return false
        }
        holder.misses++
        return holder.misses >= MISSES_BEFORE_DROP
    }

    private fun drop(holder: Holder) {
        holders.remove(holder.uuid)
        val synced = onlineViewers(holder)
        if (holder.slots.isNotEmpty()) {
            WorldImageService.remove(synced, holder.slots.keys.map { AttachedImageJson.id(holder.uuid, it) })
        }
        NetworkHandler.sendWorldImageVariables(synced, holder.uuid, emptyMap(), reset = true)
    }

    /** 最后一个槽位撤下：客户端的变量表一并清掉，同步记录作废（再挂上时重新全量同步）；变量留在服务端 */
    private fun release(holder: Holder, synced: List<Player>) {
        NetworkHandler.sendWorldImageVariables(synced, holder.uuid, emptyMap(), reset = true)
        holder.viewers.clear()
        if (holder.variables.isEmpty()) holders.remove(holder.uuid)
    }

    /** 范围内还没同步过的玩家做全量同步 */
    private fun syncNearby(entity: Entity, holder: Holder) {
        NetworkHandler.nearbyViewers(entity).forEach { viewer ->
            if (viewer.uniqueId !in holder.viewers) sendFull(viewer, holder)
        }
    }

    /** 全量：先整表重置变量，再发全部槽位（两条各自到达也没关系，客户端每帧现替换文字） */
    private fun sendFull(viewer: Player, holder: Holder) {
        holder.viewers.add(viewer.uniqueId)
        val single = listOf(viewer)
        NetworkHandler.sendWorldImageVariables(single, holder.uuid, HashMap(holder.variables), reset = true)
        WorldImageService.spawn(single, holder.slots.values.map { it.json })
    }

    /**
     * 玩家目标 + 装了 PAPI：文字里还没有值的 `%键%` 按 PAPI 解析一次存成变量（静态）。
     * 解析结果与原文相同说明不是 PAPI 变量，不存——留给调用方 setVariable
     */
    private fun prefillPlaceholders(entity: Entity, holder: Holder, text: String?): Map<String, String> {
        if (text == null || entity !is Player || !papiAvailable()) return emptyMap()
        val filled = LinkedHashMap<String, String>()
        ImageVars.tokens(text).forEach { key ->
            if (holder.variables.containsKey(key)) return@forEach
            val raw = "%$key%"
            val value = PlaceholderAPI.setPlaceholders(entity, raw)
            if (value != raw) {
                holder.variables[key] = value
                filled[key] = value
            }
        }
        return filled
    }

    private fun holderOf(entity: Entity): Holder =
        holders.computeIfAbsent(entity.uniqueId) { Holder(it, entity is Player) }.also { it.remember(entity) }

    private fun onlineViewers(holder: Holder): List<Player> = holder.viewers.mapNotNull { Bukkit.getPlayer(it) }

    private fun papiAvailable(): Boolean = Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")

    private fun validKey(key: String): Boolean = key.isNotEmpty() && key.none { it == '%' || it.isWhitespace() }
}

/** 非玩家实体死亡时撤下它身上的挂载（玩家的称号跨死亡保留） */
class AttachedImageListener : Listener {

    @EventHandler(priority = EventPriority.MONITOR)
    fun onDeath(event: EntityDeathEvent) {
        if (event.entity !is Player) AttachedImages.onEntityGone(event.entity.uniqueId)
    }
}
