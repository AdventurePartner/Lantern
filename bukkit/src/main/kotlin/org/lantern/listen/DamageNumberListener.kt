package org.lantern.listen

import org.bukkit.entity.LivingEntity
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.entity.EntityDamageEvent
import org.lantern.cache.WorldImageCache
import org.lantern.handler.CacheHandler
import org.lantern.worldimage.DamageNumbers

/**
 * 内置伤害数值弹出：没有属性插件接管时的兜底，按 normal 样式显示。
 *
 * MONITOR 只读不改伤害结算，数值取 finalDamage（修正后）。属性插件这一刻已经经
 * [org.lantern.api.LanternDamageNumbers] 显示过的实体跳过，同一次伤害不显示两份
 */
class DamageNumberListener : Listener {

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onDamage(event: EntityDamageEvent) {
        val cause = event.cause
        if (cause == EntityDamageEvent.DamageCause.VOID || cause == EntityDamageEvent.DamageCause.CUSTOM) return
        val target = event.entity as? LivingEntity ?: return

        val damage = CacheHandler.worldImages.damage
        if (!damage.enabled) return
        if (DamageNumbers.isClaimed(target.uniqueId)) return
        DamageNumbers.show(target, event.finalDamage, WorldImageCache.Damage.NORMAL, damage.normal, null)
    }
}
