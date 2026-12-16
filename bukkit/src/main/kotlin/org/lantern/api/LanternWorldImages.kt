package org.lantern.api

import org.bukkit.Bukkit
import org.bukkit.entity.Entity
import org.lantern.LanternPlugin
import org.lantern.handler.CacheHandler
import org.lantern.worldimage.AttachedImageJson
import org.lantern.worldimage.AttachedImages

/**
 * 把世界图片挂在实体上（头顶称号、怪物血量文字）的接口，图片的样子写在 worldImages.yml 的 images 模板里。
 *
 * - 一只实体可以挂多个槽位（"title"、"guild"……），同一槽位再挂一次就是替换
 * - 文字里的 `%键%` 取这只实体的变量：[setVariable] 写一次就是静态，按需反复写就是动态刷新；
 *   只改变量不重发图片，循环动画不会重播。玩家目标挂上时，还没有值的 `%键%` 会按 PlaceholderAPI 解析一次
 * - 挂载跟着实体走：非玩家实体死亡或消失时自动撤下；玩家的挂载跨死亡、换世界、退服保留，
 *   服务器重启后清空，长期称号请在玩家进服时挂上
 * - 任意线程都能调用，写操作转到主线程执行；读到的是主线程已经生效的状态
 */
object LanternWorldImages {

    /**
     * 挂上（或替换）一个槽位。
     * @param overrides 覆盖模板的字段，如 `text`、`color`、`texture`、`scale`、`offset`（列表）、`animation`
     * @return 模板不存在时返回 false 并什么都不做
     */
    @JvmStatic
    @JvmOverloads
    fun attach(target: Entity, slot: String, template: String, overrides: Map<String, Any?>? = null): Boolean {
        if (!hasTemplate(template)) {
            LanternPlugin.instance.logger.warning("世界图片模板 '$template' 没有在 worldImages.yml 的 images 里登记，未挂载")
            return false
        }
        val json = overrides?.let(AttachedImageJson::overrides)
        onMainThread {
            AttachedImages.attach(target, slot, template, json)?.let {
                LanternPlugin.instance.logger.warning("世界图片挂载失败：$it")
            }
        }
        return true
    }

    /** 撤下一个槽位 */
    @JvmStatic
    fun detach(target: Entity, slot: String) {
        val uuid = target.uniqueId
        onMainThread { AttachedImages.detach(uuid, slot) }
    }

    /** 撤下全部槽位（变量保留） */
    @JvmStatic
    fun detachAll(target: Entity) {
        val uuid = target.uniqueId
        onMainThread { AttachedImages.detachAll(uuid) }
    }

    /** 已挂的槽位名 */
    @JvmStatic
    fun slots(target: Entity): Set<String> = AttachedImages.slots(target.uniqueId)

    /** 更新变量；value 为 null 删除该变量（文字里的 %键% 回到原样显示） */
    @JvmStatic
    fun setVariable(target: Entity, key: String, value: String?) {
        setVariables(target, mapOf(key to value))
    }

    /** 一次更新多个变量，只有真变了的才会下发 */
    @JvmStatic
    fun setVariables(target: Entity, values: Map<String, String?>) {
        val snapshot = HashMap(values)
        onMainThread { AttachedImages.setVariables(target, snapshot) }
    }

    /** 取变量当前值，没有时返回 null */
    @JvmStatic
    fun getVariable(target: Entity, key: String): String? = AttachedImages.getVariable(target.uniqueId, key)

    @JvmStatic
    fun getVariables(target: Entity): Map<String, String> = AttachedImages.getVariables(target.uniqueId)

    /** 模板有没有在 worldImages.yml 里登记，附属插件可在启动时自检 */
    @JvmStatic
    fun hasTemplate(template: String): Boolean = template in CacheHandler.worldImages.images

    private fun onMainThread(block: () -> Unit) {
        if (Bukkit.isPrimaryThread()) block()
        else Bukkit.getScheduler().runTask(LanternPlugin.instance, Runnable { block() })
    }
}
