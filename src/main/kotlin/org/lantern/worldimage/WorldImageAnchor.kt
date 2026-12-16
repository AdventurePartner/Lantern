package org.lantern.worldimage

import net.minecraft.client.Minecraft
import net.minecraft.util.Mth
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import org.joml.Vector3d
import org.lantern.core.image.ImagePose
import org.lantern.core.image.ImageVars
import kotlin.math.cos
import kotlin.math.sin

/**
 * 绑定实体的世界图片的落点、可见性与文字，三份 [WorldImageRenderer]（根源码、1.20.1、1.21.11）共用。
 * 只用五个版本签名一致的实体 API，平台差异留在渲染器里。
 *
 * 可见性与原版名牌同一套规则：对本地玩家隐身、F1 隐藏界面时不画；实体蹲下时不再穿墙可见。
 */
object WorldImageAnchor {

    fun hidden(client: Minecraft, entity: Entity): Boolean {
        if (client.options.hideGui) return true
        val viewer = client.player ?: return false
        return entity.isInvisibleTo(viewer)
    }

    /** 蹲下的实体压掉 see-through（原版名牌同款：潜行时隔墙看不到名字） */
    fun seeThrough(spec: WorldImageSpec, entity: Entity?): Boolean =
        spec.seeThrough && entity?.isDiscrete != true

    /**
     * 世界坐标中心：插值脚底 + 锚点高度（每帧现取）+ 基础偏移 + 动画偏移。
     * follow-yaw 时偏移在实体局部系里（x 右、y 上、z 前），按身体朝向转回世界系
     */
    fun center(entity: Entity, spec: WorldImageSpec, pose: ImagePose, partialTick: Float, out: Vector3d): Vector3d {
        val feet = entity.getPosition(partialTick)
        val anchorY = when (spec.anchor) {
            ImageAnchor.FEET -> 0.0
            ImageAnchor.HEAD -> entity.bbHeight.toDouble()
            ImageAnchor.EYES -> entity.eyeHeight.toDouble()
        }
        val localX = spec.offsetX + pose.offsetX
        val localZ = spec.offsetZ + pose.offsetZ
        var dx = localX
        var dz = localZ
        if (spec.followYaw) {
            // yaw 0 面向 +Z：前 = (-sin, 0, cos)，右 = (-cos, 0, -sin)
            val yaw = Math.toRadians(yaw(entity, partialTick).toDouble())
            val s = sin(yaw)
            val c = cos(yaw)
            dx = -c * localX - s * localZ
            dz = -s * localX + c * localZ
        }
        return out.set(feet.x + dx, feet.y + anchorY + spec.offsetY + pose.offsetY, feet.z + dz)
    }

    /** 实体朝向（度）：活体取身体朝向，其余取实体 yaw，都按 partialTick 插值 */
    fun yaw(entity: Entity, partialTick: Float): Float =
        if (entity is LivingEntity) Mth.rotLerp(partialTick, entity.yBodyRotO, entity.yBodyRot)
        else Mth.rotLerp(partialTick, entity.yRotO, entity.yRot)

    /** 文字里的 %键% 换成所绑定实体的变量；取不到的原样保留 */
    fun text(spec: WorldImageSpec, entity: Entity?): String {
        if (entity == null || !spec.textHasVars) return spec.text
        val uuid = entity.uuid
        return ImageVars.substitute(spec.text) { WorldImageVariables.get(uuid, it) }
    }
}
