package org.lantern.animation

import com.google.gson.JsonObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import org.bukkit.Bukkit
import org.bukkit.entity.Entity
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Player
import org.bukkit.scheduler.BukkitTask
import org.lantern.LanternPlugin
import org.lantern.core.animgraph.def.ActionDef
import org.lantern.core.animgraph.def.Authority
import org.lantern.core.animgraph.def.EventDef
import org.lantern.core.animgraph.def.Range
import org.lantern.core.animgraph.def.StepDef
import org.lantern.core.animgraph.def.TimeSpec
import org.lantern.core.protocol.ActionFinishC2SPacket
import org.lantern.core.protocol.ActionRequestC2SPacket
import org.lantern.core.protocol.ActionStartC2SPacket
import org.lantern.input.InputLockManager
import org.lantern.network.NetworkHandler

/**
 * 动作权威：谁能发起、什么时候伤害、什么时候无敌，全在服务端这条时间线上决定。
 *
 * - predicted：发起者客户端先播（零延迟），上报起播；这里校验图、权威模式、冷却与附属事件，
 *   通过就起服务端时间线并转播给其他观察者，不通过就让发起者回滚
 * - confirmed：发起者只发请求，这里放行后对所有观察者（含发起者）播
 * - server：API、MythicMobs、命令、死亡拦截直接从这里发起
 *
 * 服务端没有剪辑资产：剪辑长度来自动作的 length、发起者起播时带的长度、或负责回报的客户端播完时报的长度，
 * 按 (动作, 段, 方向) 缓存。按百分比写的事件/窗口在长度未知前不会触发
 */
object ActionAuthority {

    class Run internal constructor(
        val entity: Entity,
        val instance: Long,
        val action: ActionDef?,
        /** 动作 id；临时动作为 `clip:剪辑名` */
        val actionId: String,
        val step: Int,
        val direction: String,
        val slot: String,
        val priority: Int,
        /** predicted / confirmed 的发起玩家；服务端发起为 null */
        val owner: UUID?,
        /** 负责回报播完的客户端 */
        val reporter: UUID?,
        var speed: Float,
        val loop: Boolean,
        var length: Float?
    ) {
        var elapsed = 0.0
            internal set
        var paused = false
            internal set
        internal var finished = false
        internal val stepDef: StepDef? = action?.steps?.getOrNull(step)
        internal val events: List<EventDef> = stepDef?.events?.filter { it.kind == EventDef.Kind.SERVER } ?: emptyList()
        internal val fired = BooleanArray(events.size)
        internal val locks: List<Pair<String, Range>> =
            stepDef?.windows?.locks?.flatMap { (k, ranges) -> ranges.map { k to it } } ?: emptyList()
        internal val locked = BooleanArray(locks.size)

        fun seconds(spec: TimeSpec): Double? =
            if (spec.unit == TimeSpec.Unit.PERCENT) length?.let { spec.value.toDouble() * it } else spec.value.toDouble()

        fun inside(range: Range): Boolean {
            val from = seconds(range.from) ?: return false
            val to = seconds(range.to) ?: return false
            return elapsed in from..to
        }
    }

    private val runs = ConcurrentHashMap<UUID, MutableList<Run>>()
    private val cooldowns = ConcurrentHashMap<UUID, ConcurrentHashMap<String, Long>>()
    private val lengths = ConcurrentHashMap<String, Float>()
    private val warned = ConcurrentHashMap.newKeySet<String>()
    private val seq = AtomicLong()
    private val dying = ConcurrentHashMap.newKeySet<UUID>()
    /** 正在执行服务端事件的实体（嵌套计数）：事件里放的技能、命令造成的伤害不是原版近战，压制要放行 */
    private val executing = ConcurrentHashMap<UUID, Int>()
    private var task: BukkitTask? = null

    /** 长度未知的一次性动作最多活这么久（防止回报丢失时条目永远挂着） */
    private const val UNKNOWN_LENGTH_LIMIT = 60.0
    private const val FALLBACK_KILL_TICKS = 300L

    /** 冷却容差：客户端与服务端时钟、网络抖动 */
    private const val COOLDOWN_TOLERANCE_MS = 120L

    fun start(plugin: LanternPlugin) {
        stop()
        task = Bukkit.getScheduler().runTaskTimer(plugin, Runnable { tick() }, 1L, 1L)
    }

    fun stop() {
        task?.cancel()
        task = null
    }

    /** /lantern reload：定义换了，进行中的时间线全部作废（客户端也会重建实例） */
    fun reset() {
        runs.clear()
        lengths.clear()
        warned.clear()
    }

    fun shutdown() {
        stop()
        runs.clear()
        cooldowns.clear()
        dying.clear()
    }

    fun forget(uuid: UUID) {
        runs.remove(uuid)
        cooldowns.remove(uuid)
    }

    /** 换了整替外观（换了图）：进行中的时间线作废，冷却保留（换外观不能刷冷却） */
    fun clearRuns(uuid: UUID) {
        runs.remove(uuid)
    }

    fun isDying(uuid: UUID): Boolean = uuid in dying

    fun runsOf(uuid: UUID): List<Run> = runs[uuid]?.toList() ?: emptyList()

    // ------------------------------------------------------------ 窗口

    /** 无敌窗口：闪避期间免伤 */
    fun isInvulnerable(uuid: UUID): Boolean = runs[uuid]?.any { run ->
        !run.paused && run.stepDef?.windows?.invulnerable?.any { run.inside(it) } == true
    } == true

    /** 此刻正在同步执行该实体动作上的服务端事件（mm-skill / command …） */
    fun isExecutingEvent(uuid: UUID): Boolean = (executing[uuid] ?: 0) > 0

    /** 原版攻击压制：整个动作（suppress-vanilla-attack）或 suppress-attack 窗口内 */
    fun isAttackSuppressed(uuid: UUID): Boolean = runs[uuid]?.any { run ->
        run.action?.suppressVanillaAttack == true ||
            run.stepDef?.windows?.suppressAttack?.any { run.inside(it) } == true
    } == true

    // ------------------------------------------------------------ 玩家发起

    fun onActionStart(player: Player, msg: ActionStartC2SPacket) {
        val reject = { reason: String ->
            NetworkHandler.sendActionControl(listOf(player), player.uniqueId, msg.instance, "cancel")
            debug("拒绝 ${player.name} 的 ${msg.action}#${msg.step}：$reason")
        }
        val action = AnimationRegistry.action(msg.action) ?: return reject("动作不存在")
        if (!AnimationRegistry.allows(player, action.id)) return reject("当前外观的图里没有这个动作")
        if (action.authority != Authority.PREDICTED) return reject("不是 predicted 动作")
        if (msg.step !in action.steps.indices) return reject("段号越界")
        if (player.uniqueId in dying || player.isDead) return reject("已死亡")
        if (msg.step == 0 && onCooldown(player.uniqueId, action)) return reject("冷却中")
        val event = LanternActionRequestEvent(player, action.id, msg.step, msg.direction, predicted = true)
        Bukkit.getPluginManager().callEvent(event)
        if (event.isCancelled) return reject("被附属取消")

        if (msg.length > 0f) lengths[lengthKey(action.id, msg.step, msg.direction)] = msg.length
        if (msg.step == 0) startCooldown(player.uniqueId, action)
        val run = register(
            player, msg.instance, action, action.id, msg.step, msg.direction, action.slot, action.priority,
            owner = player.uniqueId, reporter = player.uniqueId, speed = action.steps[msg.step].speed,
            loop = action.steps[msg.step].loop,
            length = action.length ?: lengths[lengthKey(action.id, msg.step, msg.direction)]
        )
        // 转播给其他观察者（发起者自己已经在播了）
        val packet = playPacket(player.uniqueId, action.id, msg.step, msg.direction, run.instance)
        NetworkHandler.nearbyViewers(player).forEach { viewer ->
            if (viewer.uniqueId != player.uniqueId) NetworkHandler.sendActionPlay(viewer, packet)
        }
        Bukkit.getPluginManager().callEvent(LanternActionStartEvent(player, action.id, msg.step, run.instance))
    }

    fun onActionRequest(player: Player, msg: ActionRequestC2SPacket) {
        val action = AnimationRegistry.action(msg.action) ?: return
        if (!AnimationRegistry.allows(player, action.id)) return
        if (action.authority != Authority.CONFIRMED) return
        if (player.uniqueId in dying || player.isDead) return
        if (onCooldown(player.uniqueId, action)) return
        val event = LanternActionRequestEvent(player, action.id, 0, msg.direction, predicted = false)
        Bukkit.getPluginManager().callEvent(event)
        if (event.isCancelled) return
        startCooldown(player.uniqueId, action)
        play(player, action.id, 0, msg.direction, owner = player.uniqueId)
    }

    fun onActionFinish(player: Player, msg: ActionFinishC2SPacket) {
        val uuid = runCatching { UUID.fromString(msg.uuid) }.getOrNull() ?: return
        val run = runs[uuid]?.firstOrNull { it.instance == msg.instance } ?: return
        // 只认负责回报的那个客户端：包里的实例号与 UUID 是客户端写的
        if (run.reporter != player.uniqueId) return
        if (msg.length > 0f) {
            run.length = msg.length
            run.action?.let { lengths[lengthKey(it.id, run.step, run.direction)] = msg.length }
        }
        finish(run)
    }

    private fun onCooldown(uuid: UUID, action: ActionDef): Boolean {
        if (action.cooldown <= 0f) return false
        val readyAt = cooldowns[uuid]?.get(action.id) ?: return false
        return System.currentTimeMillis() < readyAt - COOLDOWN_TOLERANCE_MS
    }

    private fun startCooldown(uuid: UUID, action: ActionDef) {
        if (action.cooldown <= 0f) return
        cooldowns.computeIfAbsent(uuid) { ConcurrentHashMap() }[action.id] =
            System.currentTimeMillis() + (action.cooldown * 1000f).toLong()
    }

    // ------------------------------------------------------------ 服务端发起

    /**
     * 让实体播一个动作（对所有观察者）。返回实例号；动作不存在、实体在濒死中返回 null。
     * 动作不必在实体的图里：服务端有权让任何实体播任何动作（剪辑找不到时客户端忽略）
     */
    @JvmOverloads
    fun play(
        entity: Entity,
        actionId: String,
        step: Int = 0,
        direction: String = "none",
        owner: UUID? = null
    ): Long? {
        val action = AnimationRegistry.action(actionId) ?: return null
        if (step !in action.steps.indices) return null
        if (entity.uniqueId in dying && action.onFinish != "kill") return null
        val instance = seq.incrementAndGet()
        val reporter = reporterOf(entity)
        val run = register(
            entity, instance, action, action.id, step, direction, action.slot, action.priority,
            owner = owner, reporter = reporter, speed = action.steps[step].speed, loop = action.steps[step].loop,
            length = action.length ?: lengths[lengthKey(action.id, step, direction)]
        )
        broadcastPlay(entity, playPacket(entity.uniqueId, action.id, step, direction, instance), reporter)
        Bukkit.getPluginManager().callEvent(LanternActionStartEvent(entity, action.id, step, run.instance))
        return instance
    }

    /**
     * 临时动作：直接播一段剪辑（lanternanim）。[library] 为空时用实体当前剪辑集的库；
     * [slot] 为空时用图里第一个动作槽
     */
    @JvmOverloads
    fun playClip(
        entity: Entity,
        clip: String,
        library: String? = null,
        slot: String? = null,
        priority: Int = 100,
        loop: Boolean = false,
        speed: Float = 1f,
        blendIn: Float = 0.25f,
        blendOut: Float = 0.25f
    ): Long? {
        if (entity.uniqueId in dying) return null
        val instance = seq.incrementAndGet()
        val reporter = reporterOf(entity)
        val resolvedSlot = slot ?: AnimationRegistry.graphOf(entity)?.slots?.keys?.firstOrNull() ?: "full"
        register(
            entity, instance, null, "clip:$clip", 0, "none", resolvedSlot, priority,
            owner = null, reporter = reporter, speed = speed, loop = loop, length = null
        )
        val packet = playPacket(entity.uniqueId, null, 0, "none", instance)
        packet.addProperty("clip", clip)
        library?.let { packet.addProperty("library", it) }
        packet.addProperty("slot", resolvedSlot)
        packet.addProperty("priority", priority)
        packet.addProperty("loop", loop)
        packet.addProperty("speed", speed)
        packet.addProperty("blend-in", blendIn)
        packet.addProperty("blend-out", blendOut)
        broadcastPlay(entity, packet, reporter)
        Bukkit.getPluginManager().callEvent(LanternActionStartEvent(entity, "clip:$clip", 0, instance))
        return instance
    }

    /** 停止实例；[instance] 为 null 时停止实体上全部动作 */
    fun stop(entity: Entity, instance: Long? = null) {
        val targets = runsOf(entity.uniqueId).filter { instance == null || it.instance == instance }
        val viewers = NetworkHandler.nearbyViewers(entity)
        for (run in targets) {
            NetworkHandler.sendActionControl(viewers, entity.uniqueId, run.instance, "stop")
            interrupt(run)
        }
    }

    /** 按动作 id 停（含 `clip:剪辑名`） */
    fun stopAction(entity: Entity, actionId: String) {
        val viewers = NetworkHandler.nearbyViewers(entity)
        NetworkHandler.sendActionControl(viewers, entity.uniqueId, 0L, "stop-action", action = actionId)
        runsOf(entity.uniqueId).filter { it.actionId == actionId }.forEach { interrupt(it) }
    }

    fun pause(entity: Entity, instance: Long? = null) = control(entity, instance, "pause") { it.paused = true }

    fun resume(entity: Entity, instance: Long? = null) = control(entity, instance, "resume") { it.paused = false }

    fun seek(entity: Entity, instance: Long?, seconds: Float) = control(entity, instance, "seek", seconds) { run ->
        run.elapsed = seconds.toDouble()
        // 跳回去的事件重新可触发，跳过去的视为已经发生
        for (i in run.events.indices) {
            val at = run.seconds(run.events[i].at)
            run.fired[i] = at != null && at <= run.elapsed
        }
    }

    fun setSpeed(entity: Entity, instance: Long?, speed: Float) = control(entity, instance, "speed", speed) { it.speed = speed }

    private fun control(entity: Entity, instance: Long?, op: String, value: Float? = null, apply: (Run) -> Unit) {
        val viewers = NetworkHandler.nearbyViewers(entity)
        for (run in runsOf(entity.uniqueId)) {
            if (instance != null && run.instance != instance) continue
            NetworkHandler.sendActionControl(viewers, entity.uniqueId, run.instance, op, value)
            apply(run)
        }
    }

    /** 给实体发触发器：图里 `trigger:` 写的转移、`trigger:` 写的动作都会响应 */
    fun trigger(entity: Entity, name: String) {
        NetworkHandler.sendAnimTrigger(NetworkHandler.nearbyViewers(entity), entity.uniqueId, name)
    }

    // ------------------------------------------------------------ 死亡拦截

    /**
     * 致命伤害时调用：实体的图里有 `trigger: death`、`authority: server`、`on-finish: kill` 的动作，
     * 就先演完死亡动作再真正死亡（原版尸体 20 刻就消失，长死亡动画播不完）。返回 true = 已接管，伤害应取消
     */
    fun interceptDeath(entity: LivingEntity): Boolean {
        if (entity.uniqueId in dying) return true
        val graph = AnimationRegistry.graphOf(entity) ?: return false
        val defs = AnimationRegistry.bundle.defs
        val action = graph.actions.mapNotNull { defs.actions[it] }.firstOrNull {
            it.trigger.event == "death" && it.authority == Authority.SERVER && it.onFinish == "kill"
        } ?: return false
        dying += entity.uniqueId
        (entity as? org.bukkit.entity.Mob)?.setAI(false)
        entity.isInvulnerable = true
        // 正在进行的其它动作让位
        runsOf(entity.uniqueId).forEach { interrupt(it) }
        play(entity, action.id)
        Bukkit.getScheduler().runTaskLater(LanternPlugin.instance, Runnable { kill(entity) }, FALLBACK_KILL_TICKS)
        return true
    }

    private fun kill(entity: Entity) {
        if (!dying.remove(entity.uniqueId)) return
        val living = entity as? LivingEntity ?: return
        if (living.isValid) {
            living.isInvulnerable = false
            // 不恢复 AI：死亡动画末帧期间 AI 开着会让尸体走两步
            living.health = 0.0
        }
    }

    // ------------------------------------------------------------ 时间线

    private fun register(
        entity: Entity,
        instance: Long,
        action: ActionDef?,
        actionId: String,
        step: Int,
        direction: String,
        slot: String,
        priority: Int,
        owner: UUID?,
        reporter: UUID?,
        speed: Float,
        loop: Boolean,
        length: Float?
    ): Run {
        val list = runs.computeIfAbsent(entity.uniqueId) { java.util.Collections.synchronizedList(ArrayList()) }
        // 同槽顶替；独占动作把其它槽里优先级更低的也停掉（与客户端调度一致）
        val replaced = list.filter { it.slot == slot || (action?.exclusive == true && it.priority < priority) }
        replaced.forEach { interrupt(it) }
        val run = Run(entity, instance, action, actionId, step, direction, slot, priority, owner, reporter, speed, loop, length)
        list += run
        return run
    }

    private fun interrupt(run: Run) {
        if (run.finished) return
        run.finished = true
        runs[run.entity.uniqueId]?.remove(run)
        Bukkit.getPluginManager().callEvent(LanternActionInterruptEvent(run.entity, run.actionId, run.step, run.instance))
    }

    private fun finish(run: Run) {
        if (run.finished) return
        // 收尾：卡在最后一刻的事件补放
        run.length?.let { len ->
            run.elapsed = maxOf(run.elapsed, len.toDouble())
            fireDue(run)
        }
        run.finished = true
        runs[run.entity.uniqueId]?.remove(run)
        Bukkit.getPluginManager().callEvent(LanternActionFinishEvent(run.entity, run.actionId, run.step, run.instance))
        val action = run.action ?: return
        when (val next = action.onFinish) {
            null -> {}
            "kill" -> kill(run.entity)
            // 接续由发起方负责：predicted 动作的发起者客户端自己接并上报，服务端只接自己发起的
            else -> if (action.authority != Authority.PREDICTED && run.entity.isValid) play(run.entity, next, 0, run.direction, run.owner)
        }
    }

    private fun tick() {
        for ((uuid, list) in runs) {
            val snapshot = synchronized(list) { list.toList() }
            for (run in snapshot) {
                if (!run.entity.isValid) {
                    if (run.entity !is Player || !run.entity.isOnline) runs.remove(uuid)
                    continue
                }
                if (run.paused || run.finished) continue
                run.elapsed += 0.05 * run.speed
                fireDue(run)
                applyLocks(run)
                if (!run.loop) {
                    val len = run.length
                    if ((len != null && run.elapsed >= len) || (len == null && run.elapsed > UNKNOWN_LENGTH_LIMIT)) {
                        // 有回报者的等回报（拿到真实长度），没回报者或已超过长度太多的服务端自己收
                        if (run.reporter == null || len == null || run.elapsed >= len + 1.0) finish(run)
                    }
                }
            }
        }
    }

    private fun fireDue(run: Run) {
        for (i in run.events.indices) {
            if (run.fired[i]) continue
            val event = run.events[i]
            val at = run.seconds(event.at)
            if (at == null) {
                if (warned.add("${run.actionId}#${run.step}")) {
                    LanternPlugin.instance.logger.warning(
                        "[动画] 动作 ${run.actionId} 的服务端事件按百分比计时，但还不知道剪辑长度：给动作写上 length，" +
                            "或等客户端第一次播完回报长度"
                    )
                }
                continue
            }
            if (at > run.elapsed) continue
            run.fired[i] = true
            val uuid = run.entity.uniqueId
            executing.merge(uuid, 1, Int::plus)
            try {
                runCatching { execute(run, event) }.onFailure {
                    LanternPlugin.instance.logger.warning("[动画] 动作 ${run.actionId} 的服务端事件执行失败：${it.message}")
                }
            } finally {
                executing.computeIfPresent(uuid) { _, n -> if (n <= 1) null else n - 1 }
            }
        }
    }

    private fun applyLocks(run: Run) {
        val player = run.entity as? Player ?: return
        for (i in run.locks.indices) {
            if (run.locked[i]) continue
            val (kind, range) = run.locks[i]
            val from = run.seconds(range.from) ?: continue
            if (run.elapsed < from) continue
            run.locked[i] = true
            val to = run.seconds(range.to) ?: continue
            val ms = ((to - from) / maxOf(run.speed, 0.01f) * 1000).toLong()
            if (ms > 0) InputLockManager.lock(player, "action:${run.instance}:$kind", listOf(kind), ms)
        }
    }

    /** 服务端事件：mm-skill / command / sound / camera；`server:` 段里写，或 mm-skill / command 直接写在事件上 */
    private fun execute(run: Run, event: EventDef) {
        val entity = run.entity
        val data: JsonObject = event.data.get("server")?.takeIf { it.isJsonObject }?.asJsonObject ?: event.data
        val skill = data.get("mm-skill")?.asString
        if (skill != null) {
            if (Bukkit.getPluginManager().getPlugin("MythicMobs") == null) {
                if (warned.add("mm")) LanternPlugin.instance.logger.warning("[动画] 动作事件要放 MythicMobs 技能 '$skill'，但服务端没装 MythicMobs")
            } else {
                io.lumine.mythic.bukkit.MythicBukkit.inst().apiHelper.castSkill(entity, skill)
            }
        }
        data.get("command")?.asString?.let { cmd ->
            val loc = entity.location
            val filled = cmd
                .replace("%entity%", entity.uniqueId.toString())
                .replace("%player%", (entity as? Player)?.name ?: entity.uniqueId.toString())
                .replace("%x%", loc.x.toString()).replace("%y%", loc.y.toString()).replace("%z%", loc.z.toString())
                .replace("%world%", loc.world?.name ?: "")
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), filled)
        }
        data.get("sound")?.asString?.let { sound ->
            val volume = data.get("volume")?.asFloat ?: 1f
            val pitch = data.get("pitch")?.asFloat ?: 1f
            entity.world.playSound(entity.location, sound, volume, pitch)
        }
        data.get("camera")?.takeIf { it.isJsonObject }?.asJsonObject?.let { cam ->
            val radius = data.get("radius")?.asDouble ?: cam.get("radius")?.asDouble ?: 16.0
            val params = LinkedHashMap<String, Any?>()
            for ((k, v) in cam.entrySet()) {
                if (k == "radius" || !v.isJsonPrimitive) continue
                val p = v.asJsonPrimitive
                params[k] = when {
                    p.isBoolean -> p.asBoolean
                    p.isNumber -> p.asNumber
                    else -> p.asString
                }
            }
            if (params["action"] == "path") {
                val id = params["id"]?.toString() ?: return@let
                val loaded = org.lantern.camera.CameraPathService.framesOf(id) ?: return@let
                val speed = (params["speed"] as? Number)?.toDouble() ?: 1.0
                NetworkHandler.cameraPathBroadcast(entity.location, radius, loaded.frames, speed, loaded.loop)
            } else {
                NetworkHandler.cameraBroadcast(entity.location, radius, params)
            }
        }
    }

    // ------------------------------------------------------------ 工具

    private fun lengthKey(action: String, step: Int, direction: String) = "$action#$step#$direction"

    /** 回报者：玩家就是本人，生物选最近的观察者 */
    private fun reporterOf(entity: Entity): UUID? {
        if (entity is Player) return entity.uniqueId
        val origin = entity.location
        return NetworkHandler.nearbyViewers(entity)
            .minByOrNull { it.location.distanceSquared(origin) }
            ?.uniqueId
    }

    private fun playPacket(entity: UUID, action: String?, step: Int, direction: String, instance: Long): JsonObject {
        val packet = JsonObject()
        packet.addProperty("uuid", entity.toString())
        action?.let { packet.addProperty("action", it) }
        packet.addProperty("step", step)
        packet.addProperty("direction", direction)
        packet.addProperty("instance", instance)
        packet.addProperty("offset", 0f)
        packet.addProperty("report", false)
        return packet
    }

    private fun broadcastPlay(entity: Entity, packet: JsonObject, reporter: UUID?) {
        NetworkHandler.nearbyViewers(entity).forEach { viewer ->
            val copy = packet.deepCopy()
            copy.addProperty("report", viewer.uniqueId == reporter)
            NetworkHandler.sendActionPlay(viewer, copy)
        }
    }

    private fun debug(message: String) {
        if (LanternPlugin.instance.config.getBoolean("animation-debug", false)) {
            LanternPlugin.instance.logger.info("[动画] $message")
        }
    }
}
