package org.lantern.mythic

import io.lumine.mythic.api.adapters.AbstractEntity
import io.lumine.mythic.api.skills.ITargetedEntitySkill
import io.lumine.mythic.api.skills.SkillMetadata
import io.lumine.mythic.api.skills.SkillResult
import io.lumine.mythic.bukkit.MythicBukkit
import io.lumine.mythic.bukkit.events.MythicMechanicLoadEvent
import io.lumine.mythic.core.skills.SkillExecutor
import io.lumine.mythic.core.skills.SkillMechanic
import io.lumine.mythic.core.utils.annotations.MythicMechanic
import org.lantern.LanternPlugin
import org.lantern.animation.ParamService

/**
 * MythicMobs 技能机制：设置目标的服务端动画参数（客户端读作 `v.名字`）。
 * 参数要先声明（animation/ 的 params 段，或图里不带 expr 的参数）。
 *
 *   lanternparam{k=rage;v=1} @Self
 *   lanternparam{k=stance;v=aggressive} @Self     枚举参数
 *   lanternparam{k=rage;v=} @Self                 空值 = 清除，回到默认值
 */
@MythicMechanic(
    name = "lanternparam",
    aliases = ["lparam"],
    author = "Lantern",
    description = "Sets a Lantern animation parameter on the target"
)
class LanternParamMechanic(
    loader: MythicMechanicLoadEvent
) : SkillMechanic(
    MythicBukkit.inst().skillManager as SkillExecutor,
    loader.container.configLine,
    loader.config
), ITargetedEntitySkill {

    private val key: String? = loader.config.getString(arrayOf("k", "key"))
    private val value: String = loader.config.getString(arrayOf("v", "value"), "")

    override fun castAtEntity(data: SkillMetadata, target: AbstractEntity): SkillResult {
        val key = key ?: return SkillResult.INVALID_CONFIG
        val entity = target.bukkitEntity ?: return SkillResult.INVALID_TARGET
        MythicIntegration.onMainThread {
            val error = ParamService.set(entity, key, value.takeIf { it.isNotEmpty() })
            if (error != null) LanternPlugin.instance.logger.warning("[动画] lanternparam：$error")
        }
        return SkillResult.SUCCESS
    }
}
