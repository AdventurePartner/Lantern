package org.lantern.uix.renderer

import net.minecraft.client.gui.GuiGraphics

/**
 * 共享渲染代码用的位姿推入/变换/弹出（PoseStack 版：Fabric 1.21.1、NeoForge 1.21.1 与 Forge 1.20.1 共用；
 * NeoForge 1.21.10 / 1.21.11 模块有同名的 Matrix3x2fStack 副本）。
 */
object GuiPose {

    fun push(graphics: GuiGraphics) {
        graphics.pose().pushPose()
    }

    fun pop(graphics: GuiGraphics) {
        graphics.pose().popPose()
    }

    fun translate(graphics: GuiGraphics, x: Float, y: Float) {
        graphics.pose().translate(x, y, 0f)
    }

    fun scale(graphics: GuiGraphics, sx: Float, sy: Float) {
        graphics.pose().scale(sx, sy, 1f)
    }
}
