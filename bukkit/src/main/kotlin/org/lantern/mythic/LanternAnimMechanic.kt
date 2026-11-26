package org.lantern.mythic

import io.lumine.mythic.api.adapters.AbstractEntity
import io.lumine.mythic.api.config.MythicLineConfig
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
 * MythicMobs 技能机制：临时动作——不用预先在 actions 里定义，直接播一段剪辑。
 *
 *   lanternanim{clip=咆哮;file=animations/boss/king.animation.json} @Self     播一遍
 *   lanternanim{clip=蓄力;mode=loop;slot=upper} @Self                         上身循环播，直到停止
 *   lanternanim{clip=蓄力;stop=true} @Self                                    停止
 *   lanternanim{pause=true} @Self / lanternanim{pause=false} @Self            暂停 / 恢复实体上全部动作
 *   lanternanim{seek=1.5} @Self                                               跳到 1.5 秒
 *
 * 参数：clip|c 剪辑名（写 @键 走实体当前剪辑集）、file|lib 动画库、slot|s 动作槽（缺省图里第一个）、
 * mode|m once/loop、priority|pr（缺省 100，压过玩家自己的动作）、speed|sp、in 淡入秒、out 淡出秒。
 * 要伤害帧、无敌窗口、接续的演出请定义成动作，用 lanternaction 播。
 *
 * 注意：CustomComponentRegistry 通过 (MythicMechanicLoadEvent) 构造器实例化本类
 */
@MythicMechanic(
    name = "lanternanim",
    aliases = ["lanim"],
    author = "Lantern",
    description = "Plays an ad-hoc Lantern animation clip on the target"
)
class LanternAnimMechanic(
    loader: MythicMechanicLoadEvent
) : SkillMechanic(
    MythicBukkit.inst().skillManager as SkillExecutor,
    loader.container.configLine,
    loader.config
), ITargetedEntitySkill {

    private val config: MythicLineConfig = loader.config
    private val clip: String? = config.getString(arrayOf("clip", "c", "anim", "a"))
    private val library: String? = config.getString(arrayOf("file", "lib"))?.takeIf { it.isNotBlank() }
    private val slot: String? = config.getString(arrayOf("slot", "s"))?.takeIf { it.isNotBlank() }
    private val loop: Boolean = config.getString(arrayOf("mode", "m"), "once").equals("loop", ignoreCase = true)
    private val priority: Int = config.getInteger(arrayOf("priority", "pr"), 100)
    private val speed: Float = config.getString(arrayOf("speed", "sp"), "1.0").toFloatOrNull()
        ?.takeIf { kotlin.math.abs(it) > 0.01f } ?: 1f
    private val blendIn: Float = config.getString(arrayOf("in"), "0.25").toFloatOrNull()?.coerceAtLeast(0f) ?: 0.25f
    private val blendOut: Float = config.getString(arrayOf("out"), "0.25").toFloatOrNull()?.coerceAtLeast(0f) ?: 0.25f
    private val stop: Boolean = config.getBoolean(arrayOf("stop", "remove", "r"), false)
    private val seek: Float? = config.getString(arrayOf("seek", "sk"))?.toFloatOrNull()
    private val pause: Boolean? = config.getString(arrayOf("pause", "p"))?.toBooleanStrictOrNull()

    override fun castAtEntity(data: SkillMetadata, target: AbstractEntity): SkillResult {
        val entity = target.bukkitEntity ?: return SkillResult.INVALID_TARGET
        if (clip == null && seek == null && pause == null && !stop) return SkillResult.INVALID_CONFIG
        MythicIntegration.onMainThread {
            when {
                stop -> if (clip != null) ActionAuthority.stopAction(entity, "clip:$clip") else ActionAuthority.stop(entity)
                seek != null -> ActionAuthority.seek(entity, null, seek)
                pause != null -> if (pause) ActionAuthority.pause(entity) else ActionAuthority.resume(entity)
                else -> ActionAuthority.playClip(entity, clip!!, library, slot, priority, loop, speed, blendIn, blendOut)
            }
        }
        return SkillResult.SUCCESS
    }
}
