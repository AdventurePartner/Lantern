package org.lantern.animation

import org.bukkit.entity.Entity
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.entity.EntityDamageByEntityEvent
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.player.PlayerQuitEvent

/** 动作窗口在服务端的落地：无敌、原版攻击压制、死亡拦截，以及退服清理 */
class ActionListener : Listener {

    /**
     * 无敌窗口与死亡拦截。监听 EntityDamageEvent 而非 ByEntity——闪避要能躲开弹道、爆炸、火焰；
     * 虚空与 /kill 例外，否则会卡在世界外死不掉
     */
    @EventHandler(priority = EventPriority.HIGHEST)
    fun onDamage(event: EntityDamageEvent) {
        val entity = event.entity as? LivingEntity ?: return
        if (ActionAuthority.isDying(entity.uniqueId)) {
            event.isCancelled = true
            return
        }
        val cause = event.cause
        val bypass = cause == EntityDamageEvent.DamageCause.VOID || cause == EntityDamageEvent.DamageCause.CUSTOM
        if (!bypass && ActionAuthority.isInvulnerable(entity.uniqueId)) {
            event.isCancelled = true
            return
        }
        if (event.isCancelled || entity is Player) return
        if (event.finalDamage >= entity.health && ActionAuthority.interceptDeath(entity)) {
            event.isCancelled = true
        }
    }

    /**
     * 出招期间取消原版即时伤害：伤害改由动作时间线上的服务端事件结算。
     *
     * 只取消原版左键近战（ENTITY_ATTACK / ENTITY_SWEEP_ATTACK）。动作事件里放的 MM 技能、命令造成的伤害要放行：
     * MM 的 damage 机制默认也是 ENTITY_ATTACK、伤害者是施法者，压制期间不放行的话伤害帧永远打不出伤害
     */
    @EventHandler(priority = EventPriority.HIGHEST)
    fun onAttack(event: EntityDamageByEntityEvent) {
        val damager = event.damager as? LivingEntity ?: return
        val cause = event.cause
        if (cause != EntityDamageEvent.DamageCause.ENTITY_ATTACK && cause != EntityDamageEvent.DamageCause.ENTITY_SWEEP_ATTACK) return
        if (!ActionAuthority.isAttackSuppressed(damager.uniqueId)) return
        if (ActionAuthority.isExecutingEvent(damager.uniqueId) || isSkillDamage(damager, event.entity)) return
        event.isCancelled = true
    }

    /**
     * MythicMobs 技能伤害：结算期间施法者挂 `doing-skill-damage`、目标挂 `skill-damage`（Bukkit metadata，结算完即移除）。
     * 覆盖技能里 delay 之后、已不在动作事件调用栈里的伤害
     */
    private fun isSkillDamage(damager: Entity, target: Entity): Boolean =
        damager.hasMetadata("doing-skill-damage") || target.hasMetadata("skill-damage")

    @EventHandler
    fun onQuit(event: PlayerQuitEvent) {
        val uuid = event.player.uniqueId
        ActionAuthority.forget(uuid)
        ParamService.forgetViewer(uuid)
    }
}
