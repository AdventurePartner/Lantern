package org.lantern.uix.renderer

import com.mojang.blaze3d.platform.Lighting
import com.mojang.blaze3d.systems.RenderSystem
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.world.entity.LivingEntity
import org.joml.Quaternionf
import org.lantern.platform.GuiEntityBridge
import org.lantern.uix.widget.entity.DollPose
import org.lantern.uix.widget.entity.EntityDollContext
import org.lwjgl.opengl.GL11

/**
 * 在界面里画实体（PoseStack 版：Fabric 1.21.1、NeoForge 1.21.1 与 Forge 1.20.1 共用；
 * NeoForge 1.21.10 / 1.21.11 模块有走画中画的同名副本）。
 *
 * 照原版 `InventoryScreen.renderEntityInInventory` 自己画，好用本帧真实的 partialTick（原版固定 1，肢体动画一卡一卡）。
 * 这两个版本的实体渲染器直接读实体的朝向，只能临时改写、画完还原。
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
        val real = EntityDollContext.RealRotations(entity, entity.yBodyRot, entity.yHeadRot, entity.xRot)
        val bodyRot = entity.yBodyRot
        val bodyRotO = entity.yBodyRotO
        val headRot = entity.yHeadRot
        val headRotO = entity.yHeadRotO
        val xRot = entity.xRot
        val xRotO = entity.xRotO
        ScissorClip.push(graphics, x, y, width, height)
        try {
            EntityDollContext.during(real) {
                entity.yBodyRot = pose.bodyRot
                entity.yBodyRotO = pose.bodyRot
                entity.yHeadRot = pose.bodyRot + pose.headYaw
                entity.yHeadRotO = entity.yHeadRot
                entity.xRot = pose.headPitch
                entity.xRotO = pose.headPitch
                render(graphics, entity, x + width / 2f, y + height / 2f, scale, lift, pose.tilt, partialTick)
            }
            // 清掉框里的深度：后画的组件照常盖在实体上（与 1.21.10 / 1.21.11 的画中画一致），只清裁切范围内
            RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX)
        } finally {
            entity.yBodyRot = bodyRot
            entity.yBodyRotO = bodyRotO
            entity.yHeadRot = headRot
            entity.yHeadRotO = headRotO
            entity.xRot = xRot
            entity.xRotO = xRotO
            ScissorClip.pop(graphics)
        }
    }

    private fun render(
        graphics: GuiGraphics,
        entity: LivingEntity,
        centerX: Float,
        centerY: Float,
        scale: Float,
        lift: Float,
        tiltDegrees: Float,
        partialTick: Float
    ) {
        val tilt = Quaternionf().rotateX(Math.toRadians(tiltDegrees.toDouble()).toFloat())
        val rotation = Quaternionf().rotateZ(Math.PI.toFloat()).mul(tilt)
        val poseStack = graphics.pose()
        poseStack.pushPose()
        poseStack.translate(centerX, centerY, 50f)
        poseStack.scale(scale, scale, -scale)
        poseStack.translate(0f, lift, 0f)
        poseStack.mulPose(rotation)
        Lighting.setupForEntityInInventory()
        val dispatcher = Minecraft.getInstance().entityRenderDispatcher
        dispatcher.overrideCameraOrientation(GuiEntityBridge.cameraOrientation(tilt))
        dispatcher.setRenderShadow(false)
        try {
            RenderSystem.runAsFancy {
                dispatcher.render(entity, 0.0, 0.0, 0.0, 0f, partialTick, poseStack, graphics.bufferSource(), FULL_BRIGHT)
            }
            graphics.flush()
        } finally {
            dispatcher.setRenderShadow(true)
            poseStack.popPose()
            Lighting.setupFor3DItems()
        }
    }
}
