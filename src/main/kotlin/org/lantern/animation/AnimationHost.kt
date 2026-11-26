package org.lantern.animation

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import net.minecraft.client.Minecraft
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.player.Player
import org.lantern.Lantern
import org.lantern.anim.AnimClient
import org.lantern.core.animgraph.clip.Clip
import org.lantern.core.animgraph.clip.ClipEvent
import org.lantern.core.animgraph.def.ActionDef
import org.lantern.core.animgraph.def.EventDef
import org.lantern.core.animgraph.def.MotionDef
import org.lantern.core.animgraph.runtime.Actor
import org.lantern.core.animgraph.runtime.AnimHost
import org.lantern.core.animgraph.runtime.GraphInstance
import org.lantern.core.input.InputLockStore
import org.lantern.costume.wrapper.CostumeModelWrapper
import org.lantern.model.wrapper.CustomModelWrapper
import org.lantern.platform.TimeBridge

/**
 * 动画图宿主（五端共用）。
 *
 * 每个实体一个 [GraphInstance]：渲染时采集实体状态、推进一帧、交出骨骼姿势；
 * 服务端消息（播放、控制、触发器、参数）从 [AnimClient] 的收件箱取。
 * GeckoLib 只负责资产与绘制，动画决策、时间轴、混合全部在 common-core 的动画图里。
 * 姿势写进骨骼的方式随 GeckoLib 版本不同，在各端的 PoseToBones 里
 */
object AnimationHost : AnimHost {

    private class Slot(val instance: GraphInstance, val actor: Actor) {
        var paramsSeq = -1
    }

    private val slots = ConcurrentHashMap<UUID, Slot>()

    /**
     * 每个实体上一次被驱动的帧标识。同一玩家可能同时佩戴多个外观槽，一帧内被驱动多次——
     * 边沿（起跳/落地/挥击）会被重复消费，dt 也被瓜分。按帧判重：本帧首次才真正推进
     */
    private val lastDrivenFrame = ConcurrentHashMap<UUID, Long>()
    private val missingLogged = ConcurrentHashMap.newKeySet<String>()

    @JvmStatic
    fun drivePose(entity: Entity, wrapper: CustomModelWrapper): Map<String, FloatArray>? = drive(entity, wrapper.graph)

    @JvmStatic
    fun drivePose(entity: Entity, wrapper: CostumeModelWrapper): Map<String, FloatArray>? = drive(entity, wrapper.graph)

    private fun drive(entity: Entity, graphId: String?): Map<String, FloatArray> {
        val graph = AnimClient.graph(graphId) ?: return emptyMap()
        val uuid = entity.uuid
        var slot = slots[uuid]
        if (slot == null || slot.instance.graphDef !== graph || slot.instance.defs !== AnimClient.defs) {
            slot = Slot(
                GraphInstance(uuid, graph, AnimClient.defs, AnimClient.rigOf(graph), this, roleOf(entity)),
                Actor()
            )
            slots[uuid] = slot
        }
        // 帧标识 = 游戏刻 × 1000 + 帧内插值的千分位，同一渲染帧内恒定
        val frameId = entity.level().gameTime * 1000L + (TimeBridge.partialTick() * 1000f).toLong()
        if (lastDrivenFrame.put(uuid, frameId) != frameId) {
            applyInbox(uuid, slot)
            ActorSnapshots.capture(entity, slot.actor)
            slot.instance.update(slot.actor, System.nanoTime() / 1_000_000L)
        }
        return slot.instance.pose
    }

    private fun roleOf(entity: Entity): GraphInstance.Role = when {
        entity === Minecraft.getInstance().player -> GraphInstance.Role.OWNER
        entity is Player -> GraphInstance.Role.REMOTE_PLAYER
        else -> GraphInstance.Role.ENTITY
    }

    private fun applyInbox(uuid: UUID, slot: Slot) {
        val instance = slot.instance
        AnimClient.paramsOf(uuid)?.let { (seq, values) ->
            if (seq != slot.paramsSeq) {
                slot.paramsSeq = seq
                // 快照语义：先把服务端参数都回到默认值，再套上这份快照
                (instance.defs.params.keys + instance.graphDef.params.filterValues { !it.derived }.keys).forEach(instance::clearParam)
                for ((name, value) in values.entrySet()) {
                    if (!value.isJsonPrimitive) continue
                    val p = value.asJsonPrimitive
                    if (p.isNumber) instance.setParam(name, p.asDouble) else instance.setParam(name, p.asString)
                }
            }
        }
        for (message in AnimClient.drain(uuid)) {
            when (message) {
                is AnimClient.Message.Play -> if (!instance.actions.serverPlay(message.play)) {
                    Lantern.logger.debug("[Lantern] 动作播放未生效：{} {}", uuid, message.play.actionId ?: message.play.clip)
                }
                is AnimClient.Message.Control -> when (message.op) {
                    "stop-action" -> message.action?.let { instance.actions.stopAction(it) }
                    else -> instance.actions.control(message.instance, message.op, message.value)
                }
                is AnimClient.Message.Trigger -> instance.fireTrigger(message.name)
            }
        }
    }

    /** 调试叠层与按键动作用 */
    @JvmStatic
    fun instance(uuid: UUID): GraphInstance? = slots[uuid]?.instance

    /** 本地玩家按下动作键 */
    fun inputPressed(actionId: String, direction: String): Boolean {
        val player = Minecraft.getInstance().player ?: return false
        return slots[player.uuid]?.instance?.actions?.inputPressed(actionId, direction) ?: false
    }

    /** 本地玩家这一下左键交给连招、不发原版攻击（见 [org.lantern.core.animgraph.runtime.ActionRunner.takesMeleeClick]） */
    @JvmStatic
    fun ownerTakesMeleeClick(): Boolean {
        val player = Minecraft.getInstance().player ?: return false
        return slots[player.uuid]?.instance?.actions?.takesMeleeClick() ?: false
    }

    /**
     * 本地玩家在第一人称下不渲染自己，得不到渲染回调：时间轴不走、动作不收尾、播完不上报。
     * 每客户端 tick 补驱动一次——本 tick 已经被渲染驱动过就跳过，不会重复消费边沿
     */
    @JvmStatic
    fun tickLocalPlayer() {
        val client = Minecraft.getInstance()
        val player = client.player ?: return
        val level = client.level ?: return
        val last = lastDrivenFrame[player.uuid] ?: -1L
        if (last >= level.gameTime * 1000L) return
        val wrapper = org.lantern.costume.handler.CostumeHandler.hostWrapper(player.uuid) ?: return
        drivePose(player, wrapper)
    }

    /**
     * 该实体最近一次驱动出的姿势（每次推进整张替换，持有引用是安全的）。
     * 渲染过程之外跟骨的消费方（1.21.11 的盔甲、披风/鞘翅、手持物、原版部件）经它取姿态
     */
    @JvmStatic
    fun currentPose(uuid: UUID): Map<String, FloatArray>? = slots[uuid]?.instance?.pose

    @JvmStatic
    fun reset() {
        slots.clear()
        lastDrivenFrame.clear()
    }

    /** 实体离开世界时释放其动画状态（重新进入视野会重建，出生触发器也会重新触发） */
    @JvmStatic
    fun remove(uuid: UUID) {
        slots.remove(uuid)
        lastDrivenFrame.remove(uuid)
        AnimClient.forget(uuid)
    }

    // ------------------------------------------------------------ AnimHost

    override fun clips(library: String): Map<String, Clip>? = AnimationRepository.clips(library)

    override fun cosmeticEvent(entity: UUID, event: EventDef, locatorPose: Map<String, FloatArray>?) =
        ClientEffects.event(entity, event)

    override fun clipEvent(entity: UUID, kind: ClipEvent.Kind, effect: String, locator: String?) =
        ClientEffects.clipEvent(entity, kind, effect, locator)

    override fun startMotion(entity: UUID, motion: MotionDef, direction: String, clipLength: Float) {
        if (entity == Minecraft.getInstance().player?.uuid) org.lantern.action.PlayerActionStore.startDash(motion, direction, clipLength)
    }

    override fun stopMotion(entity: UUID) {
        if (entity == Minecraft.getInstance().player?.uuid) org.lantern.action.PlayerActionStore.clearDash()
    }

    override fun predictLock(entity: UUID, kind: String, seconds: Float) {
        val obj = JsonObject()
        obj.addProperty("id", "predict:$kind")
        obj.add("locks", JsonArray().also { it.add(kind) })
        obj.addProperty("durationMs", (seconds * 1000f).toLong())
        InputLockStore.handle(obj)
    }

    override fun reportStart(entity: UUID, action: ActionDef, step: Int, variant: String, instance: Long, clipLength: Float) =
        AnimClient.sendStart(action.id, step, variant, instance, clipLength)

    override fun requestStart(entity: UUID, action: ActionDef, variant: String) = AnimClient.sendRequest(action.id, variant)

    override fun reportFinish(entity: UUID, instance: Long, clipLength: Float) = AnimClient.sendFinish(entity, instance, clipLength)

    override fun missingClip(entity: UUID, library: String?, clip: String) {
        if (missingLogged.add("$library#$clip")) {
            Lantern.logger.warn("[Lantern] 动画库 {} 里没有剪辑 '{}'（对应的状态/动作会被跳过）", library, clip)
        }
    }
}
