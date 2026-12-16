package org.lantern.uix.renderer.impl

import net.minecraft.client.gui.GuiGraphics
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Pose
import org.lantern.platform.TimeBridge
import org.lantern.uix.layout.LayoutCache
import org.lantern.uix.layout.WidgetGeometry
import org.lantern.uix.renderer.BackgroundPainter
import org.lantern.uix.renderer.GuiEntityDraw
import org.lantern.uix.renderer.IWidgetRenderer
import org.lantern.uix.renderer.UixRenderContext
import org.lantern.uix.style.StyleProperty
import org.lantern.uix.style.StyleRule
import org.lantern.uix.widget.entity.DollEntities
import org.lantern.uix.widget.entity.DollPose
import org.lantern.uix.widget.entity.DollRotation
import org.lantern.uix.widget.entity.EntityWidgetImpl
import kotlin.math.atan
import kotlin.math.max
import kotlin.math.min

/**
 * 纸娃娃：背景照常画，实体按站立尺寸自动缩放到框里、居中，朝向见 [DollRotation]。
 * 绘制本身有版本差异，在 [GuiEntityDraw]（NeoForge 1.21.10 / 1.21.11 各有画中画副本）。
 */
object EntityDollRenderer : IWidgetRenderer<EntityWidgetImpl> {

    /** 实体高度占框高的比例（原版背包 70 高的框里玩家约 54 像素） */
    private const val HEIGHT_FILL = 0.8f

    /** 横向按包围盒宽的 1.5 倍估算（四肢伸出、转身后的宽度），占框宽的比例 */
    private const val WIDTH_SPREAD = 1.5f
    private const val WIDTH_FILL = 0.9f

    override fun render(
        widget: EntityWidgetImpl,
        style: StyleRule,
        graphics: GuiGraphics,
        mouseX: Int,
        mouseY: Int,
        delta: Float
    ) {
        if (!style.getBoolean(StyleProperty.VISIBLE)) return
        val rect = LayoutCache.findRect(widget)
        val x = rect?.x ?: style.getInt(StyleProperty.X)
        val y = rect?.y ?: style.getInt(StyleProperty.Y)
        val w = WidgetGeometry.width(widget, EntityWidgetImpl.DEFAULT_WIDTH)
        val h = WidgetGeometry.height(widget, EntityWidgetImpl.DEFAULT_HEIGHT)
        BackgroundPainter.paint(graphics, style, x, y, w, h)
        if (w <= 0 || h <= 0) return

        val entity = DollEntities.resolve(widget.target) ?: return
        val (fitWidth, fitHeight) = fitSize(entity)
        val scale = min(h * HEIGHT_FILL / fitHeight, w * WIDTH_FILL / (fitWidth * WIDTH_SPREAD)) * widget.scale
        if (scale <= 0f || !scale.isFinite()) return
        val pose = poseOf(widget, x + w / 2f, y + h / 2f, mouseX, mouseY)
        // HUD 的 delta 恒为 0，统一取本帧的插值
        GuiEntityDraw.draw(graphics, entity, x, y, w, h, scale, fitHeight / 2f, pose, TimeBridge.partialTick())
    }

    /**
     * 缩放按站立尺寸算：下蹲、游泳时包围盒变矮，按它算的话实体会忽大忽小；
     * 实体模型改过的包围盒（[org.lantern.internal.mixin.EntityMixin]）比站立尺寸大时取包围盒
     */
    private fun fitSize(entity: LivingEntity): Pair<Float, Float> {
        val standing = entity.getDimensions(Pose.STANDING)
        val box = entity.boundingBox
        val width = max(standing.width, max(box.xsize, box.zsize).toFloat())
        val height = max(standing.height, box.ysize.toFloat())
        return max(width, 0.1f) to max(height, 0.1f)
    }

    private fun poseOf(widget: EntityWidgetImpl, centerX: Float, centerY: Float, mouseX: Int, mouseY: Int): DollPose {
        if (widget.rotate == DollRotation.MOUSE && UixRenderContext.interactive) {
            // 同原版背包：身体转 20°、头再多转 20°，整体随鼠标高低俯仰
            val yaw = atan((centerX - mouseX) / 40f)
            val pitch = atan((centerY - mouseY) / 40f)
            return DollPose(180f + yaw * 20f, yaw * 20f, -pitch * 20f, pitch * 20f)
        }
        return DollPose(180f - widget.yaw, 0f, 0f, -widget.pitch)
    }
}
