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
import org.lantern.animation.ActionAuthority

/**
 * MythicMobs 技能机制：给目标发一个动画触发器。图里写 `trigger: 名字` 的状态转移、
 * 动作里写 `trigger: 名字` 的 local 动作都会响应（各客户端本地演，不经服务端时间线）。
 *
 *   lanterntrigger{t=enrage} @Self
 */
@MythicMechanic(
    name = "lanterntrigger",
    aliases = ["ltrigger"],
    author = "Lantern",
    description = "Fires a Lantern animation trigger on the target"
)
class LanternTriggerMechanic(
    loader: MythicMechanicLoadEvent
) : SkillMechanic(
    MythicBukkit.inst().skillManager as SkillExecutor,
    loader.container.configLine,
    loader.config
), ITargetedEntitySkill {

    private val triggerName: String? = loader.config.getString(arrayOf("t", "trigger"))?.lowercase()

    override fun castAtEntity(data: SkillMetadata, target: AbstractEntity): SkillResult {
        val name = triggerName ?: return SkillResult.INVALID_CONFIG
        val entity = target.bukkitEntity ?: return SkillResult.INVALID_TARGET
        MythicIntegration.onMainThread { ActionAuthority.trigger(entity, name) }
        return SkillResult.SUCCESS
    }
}
