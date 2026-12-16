package org.lantern.uix.backdrop

import com.mojang.blaze3d.pipeline.RenderTarget
import com.mojang.blaze3d.pipeline.TextureTarget
import com.mojang.blaze3d.systems.RenderSystem
import net.minecraft.Util
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.renderer.GameRenderer
import net.minecraft.client.renderer.ShaderInstance
import org.lantern.Lantern
import org.lwjgl.BufferUtils
import org.lwjgl.opengl.GL11
import kotlin.math.abs
import kotlin.math.max

/**
 * 毛玻璃的模糊画面（GL 版：Fabric 1.21.1、NeoForge 1.21.1 与 Forge 1.20.1 共用；
 * NeoForge 1.21.10 / 1.21.11 模块有同名的 blaze3d 副本）。
 * GameRendererMixin 在 render 里 new GuiGraphics 时调 [capture]：此时主画面是世界与手持物，界面还没开始画。
 * 下降链读主画面逐级降到 1/2^n，每个档位再从第 n 级升回 1/2 分辨率；结果只在本帧有效。
 * 液态玻璃在画界面时由 [drawLiquid] 直接用 lantern_backdrop_liquid 着色器逐块画到主画面上。
 * 着色器 json 的 blend 必须与原版 position_tex 等相同：1.20.1 的 ShaderInstance.apply 按静态缓存的 BlendMode
 * 切换混合，写成不透明会让之后第一个原版着色器重设混合函数，冲掉暗角自设的混合，整个世界画面被盖黑。
 */
object BackdropRenderer {

    /** 着色器由各加载器的注册回调给出，资源重载后换成新实例。 */
    @JvmStatic
    var downShader: ShaderInstance? = null
        set(value) {
            field = value
            failed = false
        }

    @JvmStatic
    var upShader: ShaderInstance? = null
        set(value) {
            field = value
            failed = false
        }

    @JvmStatic
    var liquidShader: ShaderInstance? = null

    /** 下降时按一个源纹素取对角，比半纹素更不容易在画面移动时闪 */
    private const val DOWN_OFFSET = 2f
    private const val IDLE_RELEASE_MS = 10_000L

    /** 下标 i = 第 i 级（尺寸为主画面的 1/2^i），0 不用 */
    private val down = arrayOfNulls<TextureTarget>(BackdropFilter.MAX_ITERATIONS + 1)
    /** 升采样的中间级，下标同上，只用 2..n-1 */
    private val up = arrayOfNulls<TextureTarget>(BackdropFilter.MAX_ITERATIONS)
    /** 各档位的 1/2 分辨率结果 */
    private val outputs = ArrayList<TextureTarget>()
    private val ready = HashMap<BackdropFilter.Level, RenderTarget>()
    private var width = 0
    private var height = 0
    private var lastUsed = 0L
    private var failed = false
    private var selfCheckDone = false

    fun isReady(): Boolean = ready.isNotEmpty()

    @JvmStatic
    fun capture() {
        ready.clear()
        val minecraft = Minecraft.getInstance()
        // 自检等首轮资源加载结束（加载画面期间着色器还没注册）后跑一次，此时多半在标题画面
        val selfCheck = BackdropFilter.selfCheckRequested && !selfCheckDone && minecraft.overlay == null
        val levels = if (selfCheck) BackdropFilter.selfCheckLevels() else BackdropFilter.beginFrame()
        val now = Util.getMillis()
        if (levels.isEmpty()) {
            if (width != 0 && now - lastUsed > IDLE_RELEASE_MS) release()
            return
        }
        lastUsed = now
        if (failed || (minecraft.level == null && !selfCheck)) return
        val downShader = downShader
        val upShader = upShader
        if (downShader == null || upShader == null) {
            if (selfCheck) finishSelfCheck(false, "着色器没有加载")
            return
        }
        val main = minecraft.mainRenderTarget
        try {
            RenderSystem.disableBlend()
            blur(main, levels, downShader, upShader)
            if (selfCheck) {
                if (liquidShader == null) finishSelfCheck(false, "液态玻璃着色器没有加载")
                else finishSelfCheck(ready.size == levels.size && probe(downShader, upShader), "")
            }
        } catch (e: Exception) {
            failed = true
            ready.clear()
            Lantern.logger.error("[Lantern] 毛玻璃模糊失败，资源重载前不再绘制 backdrop-filter", e)
            if (selfCheck) finishSelfCheck(false, e.toString())
        } finally {
            main.bindWrite(true)
        }
        if (selfCheck) ready.clear()
    }

    /** 画玻璃取样块：用档位最接近的模糊结果，alpha 乘覆盖率。 */
    fun draw(graphics: GuiGraphics, level: BackdropFilter.Level, quads: BackdropGlass.GlassQuads) {
        val target = BackdropFilter.nearest(level, ready.keys)?.let { ready[it] } ?: return
        if (quads.count == 0) return
        graphics.flush()
        RenderSystem.setShaderTexture(0, target.colorTextureId)
        RenderSystem.setShader(GameRenderer::getPositionTexColorShader)
        RenderSystem.enableBlend()
        RenderSystem.defaultBlendFunc()
        BackdropVertices.drawQuads(graphics.pose().last().pose(), quads)
        RenderSystem.disableBlend()
    }

    /**
     * 画一块液态玻璃：按 GUI 位姿画盒子矩形，片元着色器按 [shape] 逐像素算圆角、折射与高光，
     * scissor 照常生效。着色器没加载时返回 false，由调用方退回毛玻璃。
     */
    fun drawLiquid(
        graphics: GuiGraphics,
        level: BackdropFilter.Level,
        x: Int, y: Int, width: Int, height: Int,
        shape: LiquidShape
    ): Boolean {
        val shader = liquidShader ?: return false
        val target = BackdropFilter.nearest(level, ready.keys)?.let { ready[it] } ?: return true
        val main = Minecraft.getInstance().mainRenderTarget
        graphics.flush()
        shader.safeGetUniform("Rect").set(shape.x, shape.y, shape.width, shape.height)
        shader.safeGetUniform("Shape").set(shape.radius, shape.band, shape.displacement, shape.dispersion)
        shader.safeGetUniform("Look").set(shape.highlight, shape.rimWidth, shape.brighten, 0f)
        shader.safeGetUniform("Target").set(main.width.toFloat(), main.height.toFloat(), 0f, 0f)
        RenderSystem.setShaderTexture(0, target.colorTextureId)
        RenderSystem.setShader { shader }
        RenderSystem.enableBlend()
        RenderSystem.defaultBlendFunc()
        BackdropVertices.drawRect(
            graphics.pose().last().pose(),
            x.toFloat(), y.toFloat(), (x + width).toFloat(), (y + height).toFloat()
        )
        RenderSystem.disableBlend()
        return true
    }

    private fun blur(main: RenderTarget, levels: List<BackdropFilter.Level>, downShader: ShaderInstance, upShader: ShaderInstance) {
        resize(main.width, main.height)
        val deepest = levels.maxOf { it.iterations }
        val mainFilter = main.filterMode
        main.setFilterMode(GL11.GL_LINEAR)
        try {
            var source: RenderTarget = main
            for (i in 1..deepest) {
                val target = down[i]!!
                pass(downShader, source, target, DOWN_OFFSET)
                source = target
            }
        } finally {
            main.setFilterMode(mainFilter)
        }
        levels.forEachIndexed { index, level ->
            val n = level.iterations
            if (n == 1) {
                ready[level] = down[1]!!
                return@forEachIndexed
            }
            val output = output(index)
            var source: RenderTarget = down[n]!!
            for (i in n - 1 downTo 1) {
                val target = if (i == 1) output else up[i]!!
                pass(upShader, source, target, level.offset)
                source = target
            }
            ready[level] = output
        }
    }

    private fun pass(shader: ShaderInstance, source: RenderTarget, target: RenderTarget, offset: Float) {
        target.bindWrite(true)
        shader.setSampler("InSampler", source.colorTextureId)
        shader.safeGetUniform("Offset").set(offset)
        shader.apply()
        BackdropVertices.drawFullscreen()
        shader.clear()
    }

    private fun resize(w: Int, h: Int) {
        if (w == width && h == height) return
        release()
        width = w
        height = h
        for (i in 1..BackdropFilter.MAX_ITERATIONS) down[i] = target(w shr i, h shr i)
        for (i in 2 until BackdropFilter.MAX_ITERATIONS) up[i] = target(w shr i, h shr i)
    }

    private fun output(index: Int): TextureTarget {
        while (outputs.size <= index) outputs.add(target(width shr 1, height shr 1))
        return outputs[index]
    }

    private fun target(w: Int, h: Int): TextureTarget =
        TextureTarget(max(1, w), max(1, h), false, Minecraft.ON_OSX).apply { setFilterMode(GL11.GL_LINEAR) }

    private fun release() {
        for (i in down.indices) {
            down[i]?.destroyBuffers()
            down[i] = null
        }
        for (i in up.indices) {
            up[i]?.destroyBuffers()
            up[i] = null
        }
        outputs.forEach { it.destroyBuffers() }
        outputs.clear()
        ready.clear()
        width = 0
        height = 0
    }

    /** 自检：纯色经一遍降采样、一遍升采样后应保持原色且不透明，验证着色器、采样器与 uniform 都接上了。 */
    private fun probe(downShader: ShaderInstance, upShader: ShaderInstance): Boolean {
        val source = target(8, 8)
        val middle = target(4, 4)
        val result = target(8, 8)
        try {
            source.setClearColor(0.25f, 0.5f, 0.75f, 1f)
            source.clear(Minecraft.ON_OSX)
            pass(downShader, source, middle, DOWN_OFFSET)
            pass(upShader, middle, result, 1.5f)
            result.bindWrite(false)
            val pixel = BufferUtils.createByteBuffer(4)
            GL11.glReadPixels(4, 4, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel)
            val rgba = IntArray(4) { pixel.get(it).toInt() and 0xFF }
            val ok = abs(rgba[0] - 64) <= 3 && abs(rgba[1] - 128) <= 3 && abs(rgba[2] - 191) <= 3 && rgba[3] == 255
            if (!ok) Lantern.logger.warn("[Lantern/Backdrop] selfcheck probe got rgba {}", rgba.joinToString())
            return ok
        } finally {
            source.destroyBuffers()
            middle.destroyBuffers()
            result.destroyBuffers()
        }
    }

    private fun finishSelfCheck(ok: Boolean, detail: String) {
        selfCheckDone = true
        Lantern.logger.info("[Lantern/Backdrop] selfcheck {} {}", if (ok) "PASS" else "FAIL", detail)
    }
}
