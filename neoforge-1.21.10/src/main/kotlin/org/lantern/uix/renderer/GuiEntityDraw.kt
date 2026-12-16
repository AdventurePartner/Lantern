package org.lantern.uix.renderer

import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.renderer.entity.state.AvatarRenderState
import net.minecraft.client.renderer.entity.state.EntityRenderState
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState
import net.minecraft.world.entity.LivingEntity
import org.joml.Quaternionf
import org.joml.Vector3f
import org.lantern.uix.widget.entity.DollPose
import org.lantern.uix.widget.entity.EntityDollContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 在界面里画实体（画中画版）。朝向写在渲染状态上，不碰实体本身；
 * 画中画按屏幕整数坐标出框、自带当前裁切，不跟随位姿，所以先把局部坐标换成屏幕坐标。
 */
object GuiEntityDraw {

    private const val FULL_BRIGHT = 15728880

    /**
     * [x]/[y]/[width]/[height] 是当前位姿下的局部坐标，实体裁在这个框里；[scale] 是每格多少像素，
     * 脚底落在框中心往下 [lift] 格处。
     */
    fun draw(
        graphics: GuiGraphics,
        entity: LivingEntity,
        x: Int,
        y: Int,
        width: Int,
        height: Int,
        scale: Float,
        lift: Float,
        pose: DollPose,
        partialTick: Float
    ) {
        val a = GuiPose.toScreen(graphics, x.toFloat(), y.toFloat())
        val b = GuiPose.toScreen(graphics, (x + width).toFloat(), (y + height).toFloat())
        val x0 = min(a.x, b.x).roundToInt()
        val y0 = min(a.y, b.y).roundToInt()
        val x1 = max(a.x, b.x).roundToInt()
        val y1 = max(a.y, b.y).roundToInt()
        if (x1 <= x0 || y1 <= y0) return
        val poseScale = (x1 - x0).toFloat() / width

        val state = EntityDollContext.during { extract(entity, partialTick) }
        if (state is LivingEntityRenderState) {
            state.bodyRot = pose.bodyRot
            state.yRot = pose.headYaw
            state.xRot = pose.headPitch
        }
        val tilt = Quaternionf().rotateX(Math.toRadians(pose.tilt.toDouble()).toFloat())
        val rotation = Quaternionf().rotateZ(Math.PI.toFloat()).mul(tilt)
        graphics.submitEntityRenderState(state, scale * poseScale, Vector3f(0f, lift, 0f), rotation, tilt, x0, y0, x1, y1)
    }

    /** 必须走渲染器的 createRenderState(entity, partialTick)：外观层要的 UUID 由渲染状态修改器在这里挂上 */
    private fun extract(entity: LivingEntity, partialTick: Float): EntityRenderState {
        val renderer = Minecraft.getInstance().entityRenderDispatcher.getRenderer(entity)
        val state = renderer.createRenderState(entity, partialTick)
        state.lightCoords = FULL_BRIGHT
        state.shadowPieces.clear()
        state.outlineColor = EntityRenderState.NO_OUTLINE
        state.nameTag = null
        state.leashStates = null
        state.hitboxesRenderState = null
        state.serverHitboxesRenderState = null
        (state as? AvatarRenderState)?.scoreText = null
        return state
    }
}
