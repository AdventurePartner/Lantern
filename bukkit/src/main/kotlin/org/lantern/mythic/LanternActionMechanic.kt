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
import org.lantern.animation.ActionAuthority
import org.lantern.animation.AnimationRegistry

/**
 * MythicMobs 技能机制：让目标播一个定义好的动作（animation/ 下 actions 里的条目），
 * 连同它的伤害帧、无敌窗口、输入锁、接续一起生效。
 *
 *   lanternaction{id=咆哮} @Self
 *   lanternaction{id=重劈;step=2} @Self              从第三段开始
 *   lanternaction{id=咆哮;stop=true} @Self           停止
 */
@MythicMechanic(
    name = "lanternaction",
    aliases = ["laction"],
    author = "Lantern",
    description = "Plays a Lantern action on the target"
)
class LanternActionMechanic(
    loader: MythicMechanicLoadEvent
) : SkillMechanic(
    MythicBukkit.inst().skillManager as SkillExecutor,
    loader.container.configLine,
    loader.config
), ITargetedEntitySkill {

    private val id: String? = loader.config.getString(arrayOf("id", "action", "a"))
    private val step: Int = loader.config.getInteger(arrayOf("step"), 0)
    private val direction: String = loader.config.getString(arrayOf("direction", "dir"), "none")
    private val stop: Boolean = loader.config.getBoolean(arrayOf("stop", "remove", "r"), false)

    override fun castAtEntity(data: SkillMetadata, target: AbstractEntity): SkillResult {
        val id = id ?: return SkillResult.INVALID_CONFIG
        val entity = target.bukkitEntity ?: return SkillResult.INVALID_TARGET
        MythicIntegration.onMainThread {
            if (stop) {
                ActionAuthority.stopAction(entity, id)
            } else if (AnimationRegistry.action(id) == null) {
                LanternPlugin.instance.logger.warning("[动画] lanternaction：动作 '$id' 不存在")
            } else {
                ActionAuthority.play(entity, id, step, direction)
            }
        }
        return SkillResult.SUCCESS
    }
}
