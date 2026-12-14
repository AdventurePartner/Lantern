package org.lantern.worldimage

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import org.bukkit.Bukkit
import org.bukkit.entity.Entity
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Player
import org.lantern.LanternPlugin
import org.lantern.cache.WorldImageCache.DamageStyle
import java.util.UUID

/**
 * 伤害数字的生成与投递，内置监听与 [org.lantern.api.LanternDamageNumbers] 共用，只在主线程调用。
 *
 * 同一实体、同一样式、同一批观看者在 merge-ms 内的多次数值累加成一个数字并即时刷新
 * （同 id 替换：动画重播、数字滚动增长），跨过窗口重开累计。窗口起点进 id：上一窗口的
 * 累计数字自然播完淡出，而不是被新窗口的小数值顶掉。
 *
 * 认领：接口在这一刻显示过某个实体的数字，内置监听这一刻就不再为它弹默认数字——属性插件
 * 在伤害事件里调接口时，同一次伤害不会显示两份。认领在下一刻清掉。
 */
object DamageNumbers {

    /** 窗口锚点创建时定死（固定窗口，非滑动）：连续 DOT 不会无限续窗口 */
    private class Accumulator(val at: Long, val windowMs: Long, var amount: Double)

    private val pending = HashMap<String, Accumulator>()
    private val claimed = HashSet<UUID>()
    private var claimClearScheduled = false
    private var sequence = 0L

    fun show(target: Entity, amount: Double, styleName: String, style: DamageStyle, viewers: Collection<Player>?) {
        if (amount < style.minDamage) return
        val now = System.currentTimeMillis()
        val viewerKey = viewerKey(viewers)
        val key = "${target.uniqueId}|$styleName|$viewerKey"
        var acc = pending[key]
        if (acc == null || now - acc.at >= style.mergeMs) {
            acc = Accumulator(now, style.mergeMs, 0.0)
            pending[key] = acc
        }
        acc.amount += amount
        if (pending.size > 256) {
            // 逐出已过窗口的条目，防长期运行无界增长；正常流量到不了这个量
            pending.entries.removeIf { now - it.value.at > it.value.windowMs }
        }
        val id = "dmg-${target.uniqueId}-$styleName-${viewerKey.hashCode()}-${acc.at}"
        send(target, viewers, style, build(id, style.text(acc.amount), style, entityBind(target), headHeight(target)))
    }

    /** 文字（闪避、格挡……）不套 format / digits、不累加，每次都是新的一个 */
    fun showText(target: Entity, text: String, styleName: String, style: DamageStyle, viewers: Collection<Player>?) {
        if (text.isBlank()) return
        val id = "dmg-${target.uniqueId}-$styleName-t${++sequence}"
        send(target, viewers, style, build(id, text, style, entityBind(target), headHeight(target)))
    }

    /** 预览命令：钉在玩家视线前方 2.5 格，只发给本人，第一人称也看得见 */
    fun preview(player: Player, text: String, style: DamageStyle) {
        val eye = player.eyeLocation
        val at = eye.toVector().add(eye.direction.multiply(2.5))
        val bind = JsonObject()
        bind.addProperty("world", player.world.key.toString())
        val pos = JsonArray()
        pos.add(at.x)
        pos.add(at.y)
        pos.add(at.z)
        bind.add("pos", pos)
        WorldImageService.spawn(listOf(player), listOf(build("dmg-preview-${++sequence}", text, style, bind, 0.0)))
    }

    fun claim(target: UUID) {
        claimed.add(target)
        if (!claimClearScheduled) {
            claimClearScheduled = true
            Bukkit.getScheduler().runTask(LanternPlugin.instance, Runnable {
                claimed.clear()
                claimClearScheduled = false
            })
        }
    }

    fun isClaimed(target: UUID): Boolean = target in claimed

    private fun send(target: Entity, viewers: Collection<Player>?, style: DamageStyle, instance: JsonObject) {
        val receivers = viewers?.filter { it.isOnline } ?: WorldImageService.receivers(target.location, style.radius)
        WorldImageService.spawn(receivers, listOf(instance))
    }

    private fun build(id: String, text: String, style: DamageStyle, bind: JsonObject, height: Double): JsonObject {
        val instance = JsonObject()
        instance.addProperty("id", id)
        instance.addProperty("type", "text")
        instance.addProperty("text", text)
        instance.addProperty("color", style.color)
        instance.addProperty("shadow", style.shadow)
        instance.addProperty("size", style.size)
        instance.addProperty("scale", style.scale)
        instance.addProperty("animation", style.animation)
        instance.addProperty("first-person", style.firstPerson)
        instance.add("bind", bind)
        val offset = JsonArray()
        offset.add((Math.random() - 0.5) * 0.3)
        offset.add(height)
        offset.add((Math.random() - 0.5) * 0.3)
        instance.add("offset", offset)
        return instance
    }

    private fun entityBind(target: Entity): JsonObject {
        val bind = JsonObject()
        bind.addProperty("entity", target.uniqueId.toString())
        return bind
    }

    private fun headHeight(target: Entity): Double =
        (if (target is LivingEntity) target.eyeHeight else target.height) * 0.85

    /** 按半径下发的共用一份累计；指定观看者时按人分开，各看各的 */
    private fun viewerKey(viewers: Collection<Player>?): String =
        viewers?.map { it.uniqueId.toString() }?.sorted()?.joinToString(",") ?: "*"
}
