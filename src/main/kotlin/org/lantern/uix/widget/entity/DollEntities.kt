package org.lantern.uix.widget.entity

import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.Player
import org.lantern.platform.EntityLookupBridge
import org.lantern.platform.GuiEntityBridge

/**
 * 纸娃娃要画的实体。客户端世界里找不到、但对方是在线玩家（在 Tab 列表里）时，临时造一个不进世界的假人：
 * 用真实 UUID（Lantern 外观、动画照样生效），皮肤按 UUID 固定选 Steve 或 Alex，没有装备与手持物。
 * [resolve] 只在渲染线程上调用；[standIn] 可能在渲染状态提取时调用，所以表用并发容器。
 */
object DollEntities {

    private class Fake(val entity: Player, @Volatile var lastUsed: Long)

    private val fakes = ConcurrentHashMap<UUID, Fake>()
    private var lastSweep = 0L

    /** 假人多久没被画到就丢掉 */
    private const val FAKE_TTL_MS = 10_000L
    private const val SWEEP_INTERVAL_MS = 5_000L

    fun resolve(target: DollTarget): LivingEntity? {
        val mc = Minecraft.getInstance()
        val level = mc.level ?: return null
        sweep(level)
        return when (target) {
            DollTarget.Self -> mc.player
            DollTarget.Crosshair -> mc.crosshairPickEntity as? LivingEntity
            is DollTarget.ById -> byUuid(level, target.uuid)
            is DollTarget.ByName -> mc.connection?.getPlayerInfo(target.name)?.let { byUuid(level, it.profile.id) }
            DollTarget.None -> null
        }
    }

    /**
     * [uuid] 的玩家不在客户端世界里、正由假人代画时返回假人。
     * 1.21.10 / 1.21.11 的外观渲染按 UUID 找玩家实体与皮肤，找不到时用它
     */
    @JvmStatic
    fun standIn(uuid: UUID): Player? =
        fakes[uuid]?.entity?.takeIf { Minecraft.getInstance().level?.getPlayerByUUID(uuid) == null }

    fun clear() {
        fakes.clear()
    }

    private fun byUuid(level: ClientLevel, uuid: UUID): LivingEntity? {
        EntityLookupBridge.byUuid(uuid)?.let { return it as? LivingEntity }
        val info = Minecraft.getInstance().connection?.getPlayerInfo(uuid) ?: return null
        val now = System.currentTimeMillis()
        fakes[uuid]?.takeIf { it.entity.level() === level }?.let {
            it.lastUsed = now
            return it.entity
        }
        val entity = GuiEntityBridge.fakePlayer(level, info.profile, slim = (uuid.hashCode() and 1) == 1)
        fakes[uuid] = Fake(entity, now)
        return entity
    }

    private fun sweep(level: ClientLevel) {
        if (fakes.isEmpty()) return
        val now = System.currentTimeMillis()
        if (now - lastSweep < SWEEP_INTERVAL_MS) return
        lastSweep = now
        fakes.values.removeIf { it.entity.level() !== level || now - it.lastUsed > FAKE_TTL_MS }
    }
}
