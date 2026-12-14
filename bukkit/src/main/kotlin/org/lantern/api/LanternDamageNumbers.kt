package org.lantern.api

import org.bukkit.Bukkit
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.lantern.LanternPlugin
import org.lantern.cache.WorldImageCache
import org.lantern.cache.WorldImageCache.DamageStyle
import org.lantern.handler.CacheHandler
import org.lantern.worldimage.DamageNumbers
import java.util.concurrent.ConcurrentHashMap

/**
 * 给属性、技能插件用的伤害数字接口：在算出暴击、回血、闪避的地方调用，数字的颜色、
 * 图片、动画写在 worldImages.yml 的 damage.styles 里。
 *
 * - 同一实体、同一样式在 merge-ms 内的多次 [show] 累加成一个数字
 * - 在伤害事件里（MONITOR 之前）调用过的实体，内置监听这一次不再弹默认数字
 * - 不指定观看者时发给目标周围 radius 格内的玩家；指定时只发给这些人
 * - 任意线程都能调用，非主线程的调用转到主线程执行
 * - 没登记的样式按 normal 显示，并在后台警告一次
 */
object LanternDamageNumbers {

    private val warnedStyles: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** 显示一个数值，按样式的 format / digits 变成文字 */
    @JvmStatic
    @JvmOverloads
    fun show(
        target: Entity,
        amount: Double,
        style: String = WorldImageCache.Damage.NORMAL,
        viewers: Collection<Player>? = null
    ) {
        val snapshot = viewers?.toList()
        if (Bukkit.isPrimaryThread()) {
            DamageNumbers.claim(target.uniqueId)
            val (name, resolved) = resolve(style)
            DamageNumbers.show(target, amount, name, resolved, snapshot)
        } else {
            // 异步调用不可能发生在伤害事件里，不认领：免得下一刻误压内置数字
            Bukkit.getScheduler().runTask(LanternPlugin.instance, Runnable {
                val (name, resolved) = resolve(style)
                DamageNumbers.show(target, amount, name, resolved, snapshot)
            })
        }
    }

    /** 显示一段文字（闪避、格挡……），只用样式的颜色、大小与动画，不累加 */
    @JvmStatic
    @JvmOverloads
    fun showText(
        target: Entity,
        text: String,
        style: String = WorldImageCache.Damage.NORMAL,
        viewers: Collection<Player>? = null
    ) {
        val snapshot = viewers?.toList()
        if (Bukkit.isPrimaryThread()) {
            DamageNumbers.claim(target.uniqueId)
            val (name, resolved) = resolve(style)
            DamageNumbers.showText(target, text, name, resolved, snapshot)
        } else {
            Bukkit.getScheduler().runTask(LanternPlugin.instance, Runnable {
                val (name, resolved) = resolve(style)
                DamageNumbers.showText(target, text, name, resolved, snapshot)
            })
        }
    }

    /** 样式有没有在 worldImages.yml 里登记，附属插件可在启动时自检 */
    @JvmStatic
    fun hasStyle(style: String): Boolean = style in CacheHandler.worldImages.damage.styles

    private fun resolve(style: String): Pair<String, DamageStyle> {
        val damage = CacheHandler.worldImages.damage
        damage.styles[style]?.let { return style to it }
        if (warnedStyles.add(style)) {
            LanternPlugin.instance.logger.warning(
                "伤害数字样式 '$style' 没有在 worldImages.yml 的 damage.styles 里登记，按 normal 显示"
            )
        }
        return WorldImageCache.Damage.NORMAL to damage.normal
    }
}
