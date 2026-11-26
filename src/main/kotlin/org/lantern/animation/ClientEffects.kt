package org.lantern.animation

import java.util.UUID
import net.minecraft.client.Minecraft
import net.minecraft.core.particles.SimpleParticleType
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.resources.ResourceLocation
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundSource
import net.minecraft.world.entity.Entity
import org.lantern.Lantern
import org.lantern.core.animgraph.clip.ClipEvent
import org.lantern.core.animgraph.def.EventDef
import org.lantern.internal.network.NetworkParser

/**
 * 动作与剪辑打点里的表现事件：音效、粒子、相机。每个看得到实体的客户端各自本地执行，不经服务端。
 * 五端共用：注册表取值只用 getOptional（1.21.2 起 get 改成返回 Holder）
 */
object ClientEffects {

    private val warned = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    fun event(entityId: UUID, event: EventDef) {
        val entity = find(entityId) ?: return
        val data = event.data
        when (event.kind) {
            EventDef.Kind.SOUND -> sound(
                entity, data.get("sound")?.asString ?: return,
                data.get("volume")?.asFloat ?: 1f, data.get("pitch")?.asFloat ?: 1f
            )
            EventDef.Kind.PARTICLE -> particle(
                entity, data.get("particle")?.asString ?: return, data.get("locator")?.asString,
                data.get("count")?.asInt ?: 1, data.get("spread")?.asDouble ?: 0.0, data.get("speed")?.asDouble ?: 0.0
            )
            EventDef.Kind.CAMERA -> camera(entity, data)
            else -> {}
        }
    }

    fun clipEvent(entityId: UUID, kind: ClipEvent.Kind, effect: String, locator: String?) {
        val entity = find(entityId) ?: return
        when (kind) {
            ClipEvent.Kind.SOUND -> sound(entity, effect, 1f, 1f)
            ClipEvent.Kind.PARTICLE -> particle(entity, effect, locator, 1, 0.0, 0.0)
            else -> {}
        }
    }

    private fun find(id: UUID): Entity? {
        val client = Minecraft.getInstance()
        if (client.player?.uuid == id) return client.player
        return client.level?.entitiesForRendering()?.firstOrNull { it.uuid == id }
    }

    private fun location(id: String): ResourceLocation? {
        val rl = ResourceLocation.tryParse(if (id.contains(':')) id else "minecraft:$id")
        if (rl == null && warned.add(id)) Lantern.logger.warn("[Lantern] 动作事件里的 id 不合法：{}", id)
        return rl
    }

    private fun sound(entity: Entity, id: String, volume: Float, pitch: Float) {
        val rl = location(id) ?: return
        val level = Minecraft.getInstance().level ?: return
        level.playLocalSound(
            entity.x, entity.y, entity.z, SoundEvent.createVariableRangeEvent(rl), SoundSource.NEUTRAL, volume, pitch, false
        )
    }

    /** 挂点：head 取眼睛高度，其余取身体中部（骨骼挂点要等渲染矩阵，这里不追） */
    private fun particle(entity: Entity, id: String, locator: String?, count: Int, spread: Double, speed: Double) {
        val rl = location(id) ?: return
        val type = BuiltInRegistries.PARTICLE_TYPE.getOptional(rl).orElse(null) as? SimpleParticleType ?: run {
            if (warned.add(id)) Lantern.logger.warn("[Lantern] 粒子 {} 不存在或需要额外参数（只支持无参数粒子）", id)
            return
        }
        val level = Minecraft.getInstance().level ?: return
        val y = if (locator == "head") entity.eyeY else entity.y + entity.bbHeight * 0.5
        val random = level.random
        repeat(count.coerceIn(1, 64)) {
            val ox = (random.nextDouble() - 0.5) * 2 * spread
            val oy = (random.nextDouble() - 0.5) * 2 * spread
            val oz = (random.nextDouble() - 0.5) * 2 * spread
            level.addParticle(
                type, entity.x + ox, y + oy, entity.z + oz,
                (random.nextDouble() - 0.5) * speed, (random.nextDouble() - 0.5) * speed, (random.nextDouble() - 0.5) * speed
            )
        }
    }

    /** 相机：只作用于本人；写了 radius 时范围内的玩家也跟着动 */
    private fun camera(entity: Entity, data: com.google.gson.JsonObject) {
        val player = Minecraft.getInstance().player ?: return
        val cam = data.getAsJsonObject("camera") ?: return
        val radius = data.get("radius")?.asDouble
        val mine = entity === player
        if (!mine && (radius == null || player.distanceToSqr(entity) > radius * radius)) return
        val action = cam.get("action")?.asString ?: return
        NetworkParser.cameraActionHandler?.invoke(action, cam)
    }
}
