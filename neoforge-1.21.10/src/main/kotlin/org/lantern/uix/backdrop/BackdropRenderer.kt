package org.lantern.uix.backdrop

import com.mojang.blaze3d.buffers.GpuBuffer
import com.mojang.blaze3d.buffers.Std140Builder
import com.mojang.blaze3d.pipeline.RenderPipeline
import com.mojang.blaze3d.pipeline.RenderTarget
import com.mojang.blaze3d.pipeline.TextureTarget
import com.mojang.blaze3d.shaders.UniformType
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.textures.FilterMode
import net.minecraft.Util
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.gui.render.TextureSetup
import net.minecraft.client.gui.render.state.BlitRenderState
import net.minecraft.client.renderer.RenderPipelines
import org.joml.Matrix3x2f
import org.lantern.Lantern
import org.lantern.platform.IdentifierBridge
import org.lwjgl.system.MemoryStack
import java.util.OptionalInt
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 毛玻璃的模糊画面（NeoForge 1.21.10 的 blaze3d 版；共享 GL 版与 1.21.11 副本同名）。
 * GameRendererMixin 在 render 里 guiRenderState.reset() 前调 [capture]：此时主画面是世界与手持物，
 * 界面要到帧末 guiRenderer.render 才统一绘制，本帧收集的取样块用的就是这里算出的结果。
 * 下降链读主画面逐级降到 1/2^n，每个档位再从第 n 级升回 1/2 分辨率。
 */
object BackdropRenderer {

    @JvmField
    val DOWN_PIPELINE: RenderPipeline = pipeline("down")

    @JvmField
    val UP_PIPELINE: RenderPipeline = pipeline("up")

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
    /** 各偏移值的 uniform 缓冲（取值只有几种，常驻） */
    private val configs = HashMap<Float, GpuBuffer>()
    private var width = 0
    private var height = 0
    private var lastUsed = 0L
    private var failed = false
    private var selfCheckDone = false

    private fun pipeline(name: String): RenderPipeline = RenderPipeline.builder(RenderPipelines.POST_PROCESSING_SNIPPET)
        .withLocation(IdentifierBridge.of(Lantern.MOD_ID, "pipeline/backdrop_$name"))
        .withVertexShader("core/screenquad")
        .withFragmentShader(IdentifierBridge.of(Lantern.MOD_ID, "backdrop/$name"))
        .withSampler("InSampler")
        .withUniform("BackdropConfig", UniformType.UNIFORM_BUFFER)
        .withoutBlend()
        .build()

    fun isReady(): Boolean = ready.isNotEmpty()

    @JvmStatic
    fun capture() {
        ready.clear()
        val minecraft = Minecraft.getInstance()
        // 自检等首轮资源加载结束后跑一次，此时多半在标题画面
        val selfCheck = BackdropFilter.selfCheckRequested && !selfCheckDone && minecraft.overlay == null
        val levels = if (selfCheck) BackdropFilter.selfCheckLevels() else BackdropFilter.beginFrame()
        val now = Util.getMillis()
        if (levels.isEmpty()) {
            if (width != 0 && now - lastUsed > IDLE_RELEASE_MS) release()
            return
        }
        lastUsed = now
        if (failed || (minecraft.level == null && !selfCheck)) return
        try {
            blur(minecraft.mainRenderTarget, levels)
            if (selfCheck) {
                selfCheckDone = true
                val compiled = listOf(DOWN_PIPELINE, UP_PIPELINE).all { RenderSystem.getDevice().precompilePipeline(it).isValid }
                if (!compiled || ready.size != levels.size) finishSelfCheck(false, "pipeline invalid or levels missing")
                else probe()
            }
        } catch (e: Exception) {
            failed = true
            ready.clear()
            Lantern.logger.error("[Lantern] 毛玻璃模糊失败，本次运行不再绘制 backdrop-filter", e)
            if (selfCheck) finishSelfCheck(false, e.toString())
        }
        if (selfCheck) ready.clear()
    }

    /** 提交玻璃取样块：用档位最接近的模糊结果，alpha 乘覆盖率。 */
    fun draw(graphics: GuiGraphics, level: BackdropFilter.Level, quads: BackdropGlass.GlassQuads) {
        val target = BackdropFilter.nearest(level, ready.keys)?.let { ready[it] } ?: return
        val view = target.colorTextureView ?: return
        val setup = TextureSetup.singleTexture(view)
        val pose = Matrix3x2f(graphics.pose())
        val scissor = graphics.peekScissorStack()
        val data = quads.data
        for (i in 0 until quads.count) {
            val o = i * BackdropGlass.GlassQuads.STRIDE
            val alpha = (data[o + 8] * 255f).roundToInt().coerceIn(0, 255)
            if (alpha == 0) continue
            graphics.submitGuiElementRenderState(
                BlitRenderState(
                    RenderPipelines.GUI_TEXTURED, setup, pose,
                    data[o].toInt(), data[o + 1].toInt(), data[o + 2].toInt(), data[o + 3].toInt(),
                    data[o + 4], data[o + 6], data[o + 5], data[o + 7],
                    (alpha shl 24) or 0xFFFFFF,
                    scissor
                )
            )
        }
    }

    private fun blur(main: RenderTarget, levels: List<BackdropFilter.Level>) {
        resize(main.width, main.height)
        val deepest = levels.maxOf { it.iterations }
        val mainFilter = main.filterMode
        main.setFilterMode(FilterMode.LINEAR)
        try {
            var source: RenderTarget = main
            for (i in 1..deepest) {
                val target = down[i]!!
                pass(DOWN_PIPELINE, source, target, DOWN_OFFSET)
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
                pass(UP_PIPELINE, source, target, level.offset)
                source = target
            }
            ready[level] = output
        }
    }

    private fun pass(pipeline: RenderPipeline, source: RenderTarget, target: RenderTarget, offset: Float) {
        val encoder = RenderSystem.getDevice().createCommandEncoder()
        encoder.createRenderPass({ "Lantern backdrop" }, target.colorTextureView!!, OptionalInt.empty()).use { pass ->
            pass.setPipeline(pipeline)
            pass.setUniform("BackdropConfig", config(offset))
            pass.bindSampler("InSampler", source.colorTextureView)
            pass.draw(0, 3)
        }
    }

    private fun config(offset: Float): GpuBuffer = configs.getOrPut(offset) {
        MemoryStack.stackPush().use { stack ->
            val data = Std140Builder.onStack(stack, 16).putVec4(offset, 0f, 0f, 0f).get()
            RenderSystem.getDevice().createBuffer({ "Lantern backdrop config" }, GpuBuffer.USAGE_UNIFORM, data)
        }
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
        TextureTarget("Lantern backdrop", max(1, w), max(1, h), false).apply { setFilterMode(FilterMode.LINEAR) }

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

    /**
     * 自检：纯色经一遍降采样、一遍升采样后应保持原色且不透明，验证着色器、采样器与 uniform 都接上了。
     * 读回是异步的（等 GPU 栅栏），结果在之后几帧里记日志。
     */
    private fun probe() {
        val device = RenderSystem.getDevice()
        val encoder = device.createCommandEncoder()
        val source = target(8, 8)
        val middle = target(4, 4)
        val result = target(8, 8)
        encoder.clearColorTexture(source.colorTexture!!, 0xFF4080BF.toInt())
        pass(DOWN_PIPELINE, source, middle, DOWN_OFFSET)
        pass(UP_PIPELINE, middle, result, 1.5f)
        val buffer = device.createBuffer({ "Lantern backdrop probe" }, GpuBuffer.USAGE_COPY_DST or GpuBuffer.USAGE_MAP_READ, 8 * 8 * 4)
        encoder.copyTextureToBuffer(result.colorTexture!!, buffer, 0, {
            try {
                encoder.mapBuffer(buffer, true, false).use { view ->
                    val data = view.data()
                    val offset = (4 * 8 + 4) * 4
                    val rgba = IntArray(4) { data.get(offset + it).toInt() and 0xFF }
                    val ok = abs(rgba[0] - 64) <= 3 && abs(rgba[1] - 128) <= 3 && abs(rgba[2] - 191) <= 3 && rgba[3] == 255
                    finishSelfCheck(ok, if (ok) "" else "probe got rgba ${rgba.joinToString()}")
                }
            } finally {
                buffer.close()
                source.destroyBuffers()
                middle.destroyBuffers()
                result.destroyBuffers()
            }
        }, 0)
    }

    private fun finishSelfCheck(ok: Boolean, detail: String) {
        selfCheckDone = true
        Lantern.logger.info("[Lantern/Backdrop] selfcheck {} {}", if (ok) "PASS" else "FAIL", detail)
    }
}
