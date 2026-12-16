package org.lantern.mythic

import com.google.gson.JsonObject
import io.lumine.mythic.api.adapters.AbstractEntity
import io.lumine.mythic.api.skills.ITargetedEntitySkill
import io.lumine.mythic.api.skills.SkillMetadata
import io.lumine.mythic.api.skills.SkillResult
import io.lumine.mythic.api.skills.placeholders.PlaceholderString
import io.lumine.mythic.bukkit.MythicBukkit
import io.lumine.mythic.bukkit.events.MythicMechanicLoadEvent
import io.lumine.mythic.core.skills.SkillExecutor
import io.lumine.mythic.core.skills.SkillMechanic
import io.lumine.mythic.core.utils.annotations.MythicMechanic
import org.lantern.LanternPlugin
import org.lantern.worldimage.AttachedImages

/**
 * MythicMobs 技能机制：把 worldImages.yml 的图片模板挂在目标身上（怪物头顶称号、血量文字）。
 * 挂载跟着实体走，怪物死亡时自动撤下。
 *
 *   - lanternimage{slot=title;template=boss_title} @Self ~onSpawn
 *   - lanternimage{slot=title;template=boss_title;text="<caster.name>"} @Self ~onSpawn
 *   - lanternimage{slot=title;remove=true} @Self
 *
 * 参数：
 *   slot      槽位名，缺省 title；同一槽位再挂一次就是替换
 *   template  images 里的模板名（remove=true 时不用写）
 *   text      覆盖模板的文字，支持 MM 占位符；文字里的 %键% 取实体变量（见 lanternimagevar）
 *   remove    true = 撤下这个槽位
 */
@MythicMechanic(
    name = "lanternimage",
    aliases = ["limage"],
    author = "Lantern",
    description = "Attaches a Lantern world image (head title) to the target"
)
class LanternImageMechanic(
    loader: MythicMechanicLoadEvent
) : SkillMechanic(
    MythicBukkit.inst().skillManager as SkillExecutor,
    loader.container.configLine,
    loader.config
), ITargetedEntitySkill {

    private val slot: String = loader.config.getString(arrayOf("slot", "s"), "title")
    private val template: String? = loader.config.getString(arrayOf("template", "t"))?.takeIf { it.isNotBlank() }
    private val text: PlaceholderString? = loader.config.getPlaceholderString(arrayOf("text"), null)
    private val remove: Boolean = loader.config.getBoolean(arrayOf("remove"), false)
    private val configLine: String = loader.container.configLine

    override fun castAtEntity(data: SkillMetadata, target: AbstractEntity): SkillResult {
        val entity = target.bukkitEntity ?: return SkillResult.INVALID_TARGET
        if (remove) {
            MythicIntegration.onMainThread { AttachedImages.detach(entity.uniqueId, slot) }
            return SkillResult.SUCCESS
        }
        val template = template ?: run {
            LanternPlugin.instance.logger.warning("[Lantern] lanternimage 缺少 template（该行: $configLine）")
            return SkillResult.INVALID_CONFIG
        }
        val resolvedText = text?.get(data, target)
        MythicIntegration.onMainThread {
            val overrides = resolvedText?.let { JsonObject().apply { addProperty("text", it) } }
            AttachedImages.attach(entity, slot, template, overrides)?.let {
                LanternPlugin.instance.logger.warning("[Lantern] lanternimage 挂载失败：$it（该行: $configLine）")
            }
        }
        return SkillResult.SUCCESS
    }
}
