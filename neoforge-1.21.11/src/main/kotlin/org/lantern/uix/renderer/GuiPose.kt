package org.lantern.uix.renderer

import net.minecraft.client.gui.GuiGraphics

/** 共享渲染代码用的位姿推入/变换/弹出（Matrix3x2fStack 版）。 */
object GuiPose {

    fun push(graphics: GuiGraphics) {
        graphics.pose().pushMatrix()
    }

    fun pop(graphics: GuiGraphics) {
        graphics.pose().popMatrix()
    }

    fun translate(graphics: GuiGraphics, x: Float, y: Float) {
        graphics.pose().translate(x, y)
    }

    fun scale(graphics: GuiGraphics, sx: Float, sy: Float) {
        graphics.pose().scale(sx, sy)
    }
}
