package org.lantern.uix.backdrop

import org.lantern.Lantern
import org.lantern.uix.style.StyleProperty
import org.lantern.uix.style.StyleRule
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * `backdrop-filter` 的写法与模糊档位，五端共用。写法有两种：毛玻璃 `blur(N)`，
 * 液态玻璃 `liquid-glass(模糊, 折射强度, 高光强度)`（参数可从后往前省略，见 [LiquidShape]）。
 * 模糊是 dual Kawase：主画面逐级降到 1/2、1/4……（下降链所有档位共用），再从第 n 级逐级升回 1/2 分辨率；
 * 档位 = 下降级数 n + 上升采样偏移，由物理像素半径换算。
 * 玻璃绘制时登记档位，下一帧画界面之前 [BackdropRenderer] 只计算最近几帧用到的档位。
 */
object BackdropFilter {

    /** 模糊半径上限（GUI 像素） */
    const val MAX_RADIUS = 32f
    const val MAX_ITERATIONS = 6
    /** 液态玻璃折射、高光倍数的上限 */
    const val MAX_STRENGTH = 3f
    /** 液态玻璃不写模糊时的模糊半径（GUI 像素） */
    const val LIQUID_BLUR = 2f
    private const val LIQUID = "liquid-glass"
    /** 一帧最多算几种档位；更多的就近取已算出的一种 */
    const val MAX_LEVELS = 4
    /** 这么多帧没再用到的档位不再计算 */
    private const val KEEP_FRAMES = 3

    private val SQRT_HALF = sqrt(0.5f)
    private val SQRT_TWO = sqrt(2f)

    /** 模糊档位：[iterations] 级下降，上升采样偏移 [offsetQuarters] / 4（1.0–2.0） */
    data class Level(val iterations: Int, val offsetQuarters: Int) {
        val offset: Float get() = offsetQuarters / 4f

        /** 强度刻度（约等于 log2 σ），挑最接近的已算档位用 */
        val strength: Float get() = iterations + log2(offset)
    }

    /**
     * 解析后的 `backdrop-filter`：[blur] 为模糊半径（GUI 像素）；
     * 液态玻璃另带折射、高光倍数（1 为默认，0 关闭）。
     */
    data class Glass(val liquid: Boolean, val blur: Float, val refraction: Float = 1f, val highlight: Float = 1f)

    /** 缓存里代表「不画」（ConcurrentHashMap 存不了 null） */
    private val NONE = Glass(false, 0f)

    private val cache = ConcurrentHashMap<String, Glass>()

    val selfCheckRequested: Boolean = System.getProperty("lantern.backdrop.selfcheck") == "true"

    /** style 的 `backdrop-filter`；没写、`none`、模糊为 0 的毛玻璃或写错时为 null。 */
    fun spec(style: StyleRule): Glass? = when (val raw = style.get(StyleProperty.BACKDROP_FILTER)) {
        null, false -> null
        is Number -> raw.toFloat().coerceAtMost(MAX_RADIUS).takeIf { it > 0f }?.let { Glass(false, it) }
        else -> cache.getOrPut(raw.toString()) { parse(raw.toString()) }.takeIf { it !== NONE }
    }

    private fun parse(raw: String): Glass {
        val text = raw.trim().lowercase()
        if (text.isEmpty() || text == "none") return NONE
        if (text == LIQUID || (text.startsWith("$LIQUID(") && text.endsWith(")"))) {
            parseLiquid(text.removePrefix(LIQUID).removePrefix("(").removeSuffix(")"))?.let { return it }
        } else {
            val inner = if (text.startsWith("blur(") && text.endsWith(")")) text.substring(5, text.length - 1) else text
            val value = number(inner)
            if (value != null) return if (value > 0f) Glass(false, value.coerceAtMost(MAX_RADIUS)) else NONE
        }
        Lantern.logger.warn(
            "[Lantern] 无法识别的 backdrop-filter 值 '{}'，已忽略（可用: none, blur(像素), liquid-glass(模糊, 折射强度, 高光强度)）",
            raw
        )
        return NONE
    }

    /** `liquid-glass(...)` 括号里的参数，逗号或空格分隔，最多 3 个、都不能为负 */
    private fun parseLiquid(args: String): Glass? {
        val values = args.split(',', ' ', '\t').filter { it.isNotBlank() }.map { number(it) ?: return null }
        if (values.size > 3) return null
        return Glass(
            liquid = true,
            blur = values.getOrNull(0)?.coerceAtMost(MAX_RADIUS) ?: LIQUID_BLUR,
            refraction = values.getOrNull(1)?.coerceAtMost(MAX_STRENGTH) ?: 1f,
            highlight = values.getOrNull(2)?.coerceAtMost(MAX_STRENGTH) ?: 1f
        )
    }

    private fun number(text: String): Float? =
        text.trim().removeSuffix("px").trim().toFloatOrNull()?.takeIf { it >= 0f }

    /** 物理像素半径（约等于高斯模糊的 σ）换算成档位。 */
    fun level(physicalRadius: Float): Level {
        val sigma = physicalRadius.coerceAtLeast(1f)
        val iterations = log2(sigma).roundToInt().coerceIn(1, MAX_ITERATIONS)
        // σ / 2^n 落在 [√½, √2]，线性映射到偏移 1.0–2.0；超出范围（n 被截断）时取两端
        val ratio = (sigma / 2f.pow(iterations)).coerceIn(SQRT_HALF, SQRT_TWO)
        val offset = 1f + (ratio - SQRT_HALF) / (SQRT_TWO - SQRT_HALF)
        return Level(iterations, (offset * 4f).roundToInt().coerceIn(4, 8))
    }

    /** 在 [available] 里挑强度最接近 [wanted] 的档位。 */
    fun nearest(wanted: Level, available: Collection<Level>): Level? =
        if (wanted in available) wanted else available.minByOrNull { abs(it.strength - wanted.strength) }

    // 以下只在渲染线程调用
    private var frame = 0
    private val lastUsed = HashMap<Level, Int>()

    /** 玻璃绘制时登记本帧用到的档位。 */
    fun request(level: Level) {
        lastUsed[level] = frame
    }

    /** 每帧画界面之前调用一次：推进帧号，返回这一帧要计算的档位（最近用过的，最多 [MAX_LEVELS] 种）。 */
    fun beginFrame(): List<Level> {
        frame++
        lastUsed.entries.removeIf { frame - it.value > KEEP_FRAMES }
        if (lastUsed.isEmpty()) return emptyList()
        return lastUsed.entries.sortedByDescending { it.value }.take(MAX_LEVELS).map { it.key }
    }

    /** 自检用的档位：最弱、居中、最强各一种 */
    fun selfCheckLevels(): List<Level> = listOf(Level(1, 4), Level(3, 6), Level(MAX_ITERATIONS, 8))
}
