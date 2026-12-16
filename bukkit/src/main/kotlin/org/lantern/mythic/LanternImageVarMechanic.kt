package org.lantern.mythic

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
import org.lantern.worldimage.AttachedImages

/**
 * MythicMobs 技能机制：写目标的实体变量（挂在它身上的世界图片文字里的 %键%）。
 * 值支持 MM 占位符，配合触发器就是动态刷新，只改变量不重发图片：
 *
 *   - lanternimagevar{key=hp;value="<caster.hp>"} @Self ~onDamaged
 *   - lanternimagevar{key=phase;value="二阶段"} @Self
 *   - lanternimagevar{key=hp;value=} @Self        空值 = 删除该变量
 *
 * 目标是玩家时，值里的 PlaceholderAPI 变量也会按该玩家解析。
 */
@MythicMechanic(
    name = "lanternimagevar",
    aliases = ["limagevar"],
    author = "Lantern",
    description = "Sets a variable used by the Lantern world images attached to the target"
)
class LanternImageVarMechanic(
    loader: MythicMechanicLoadEvent
) : SkillMechanic(
    MythicBukkit.inst().skillManager as SkillExecutor,
    loader.container.configLine,
    loader.config
), ITargetedEntitySkill {

    private val key: String? = loader.config.getString(arrayOf("key", "k"))?.takeIf { it.isNotBlank() }
    private val value: PlaceholderString = loader.config.getPlaceholderString(arrayOf("value", "v"), "")

    override fun castAtEntity(data: SkillMetadata, target: AbstractEntity): SkillResult {
        val key = key ?: return SkillResult.INVALID_CONFIG
        val entity = target.bukkitEntity ?: return SkillResult.INVALID_TARGET
        val resolved = value.get(data, target)
        MythicIntegration.onMainThread {
            val final = resolved.takeIf { it.isNotEmpty() }?.let { AttachedImages.withPlaceholders(entity, it) }
            AttachedImages.setVariables(entity, mapOf(key to final))
        }
        return SkillResult.SUCCESS
    }
}
