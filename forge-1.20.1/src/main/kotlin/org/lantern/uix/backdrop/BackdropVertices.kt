package org.lantern.uix.backdrop

import com.mojang.blaze3d.vertex.BufferUploader
import com.mojang.blaze3d.vertex.DefaultVertexFormat
import com.mojang.blaze3d.vertex.Tesselator
import com.mojang.blaze3d.vertex.VertexFormat
import org.joml.Matrix4f

/** 毛玻璃的顶点提交（Forge 1.20.1 副本：vertex/uv/color/endVertex 链）。 */
object BackdropVertices {

    /** 模糊各遍的全屏四边形（0–1），着色器已经 apply，只画不换着色器。 */
    fun drawFullscreen() {
        val builder = Tesselator.getInstance().builder
        builder.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION)
        builder.vertex(0.0, 0.0, 0.0).endVertex()
        builder.vertex(1.0, 0.0, 0.0).endVertex()
        builder.vertex(1.0, 1.0, 0.0).endVertex()
        builder.vertex(0.0, 1.0, 0.0).endVertex()
        BufferUploader.draw(builder.end())
    }

    /** 玻璃取样块，用当前设置的着色器（position_tex_color）一次画完。 */
    fun drawQuads(matrix: Matrix4f, quads: BackdropGlass.GlassQuads) {
        if (quads.count == 0) return
        val data = quads.data
        val builder = Tesselator.getInstance().builder
        builder.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR)
        for (i in 0 until quads.count) {
            val o = i * BackdropGlass.GlassQuads.STRIDE
            val x0 = data[o]
            val y0 = data[o + 1]
            val x1 = data[o + 2]
            val y1 = data[o + 3]
            val u0 = data[o + 4]
            val v0 = data[o + 5]
            val u1 = data[o + 6]
            val v1 = data[o + 7]
            val alpha = data[o + 8]
            builder.vertex(matrix, x0, y0, 0f).uv(u0, v0).color(1f, 1f, 1f, alpha).endVertex()
            builder.vertex(matrix, x0, y1, 0f).uv(u0, v1).color(1f, 1f, 1f, alpha).endVertex()
            builder.vertex(matrix, x1, y1, 0f).uv(u1, v1).color(1f, 1f, 1f, alpha).endVertex()
            builder.vertex(matrix, x1, y0, 0f).uv(u1, v0).color(1f, 1f, 1f, alpha).endVertex()
        }
        BufferUploader.drawWithShader(builder.end())
    }

    /** 液态玻璃的盒子矩形（GUI 坐标），用当前设置的着色器（lantern_backdrop_liquid）画。 */
    fun drawRect(matrix: Matrix4f, x0: Float, y0: Float, x1: Float, y1: Float) {
        val builder = Tesselator.getInstance().builder
        builder.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION)
        builder.vertex(matrix, x0, y0, 0f).endVertex()
        builder.vertex(matrix, x0, y1, 0f).endVertex()
        builder.vertex(matrix, x1, y1, 0f).endVertex()
        builder.vertex(matrix, x1, y0, 0f).endVertex()
        BufferUploader.drawWithShader(builder.end())
    }
}
