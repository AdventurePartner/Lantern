package org.lantern.uix.backdrop

import kotlin.math.max
import kotlin.math.min

/**
 * 液态玻璃一块的绘制参数，五端共用。长度全部是主画面物理像素（y 自上而下），
 * 三份 BackdropRenderer 原样交给着色器的 Rect / Shape / Look 三组 vec4；效果的常量只在这里调。
 */
class LiquidShape(
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    val radius: Float,
    /** 折射带宽：离边缘这么近的像素会被弯折，越靠外弯得越厉害 */
    val band: Float,
    /** 贴着边缘处向内取样的位移 */
    val displacement: Float,
    /** R 通道位移多、B 通道位移少的比例（色散） */
    val dispersion: Float,
    /** 高光倍数 */
    val highlight: Float,
    /** 边缘高光细边的宽度 */
    val rimWidth: Float,
    /** 玻璃内部提亮比例 */
    val brighten: Float
) {
    companion object {
        /** 折射带宽（GUI 像素），不超过短边一半的 [BAND_RATIO] */
        private const val BAND = 12f
        private const val BAND_RATIO = 0.6f
        /** 边缘位移 = 带宽 × 这个比例 × 折射强度 */
        private const val DISPLACEMENT = 0.8f
        private const val DISPERSION = 0.25f
        /** 高光细边宽度（GUI 像素） */
        private const val RIM = 1f
        private const val BRIGHTEN = 0.04f

        /** [x]–[radius] 已换算成物理像素，[guiScale] 用来换算上面按 GUI 像素写的常量。 */
        fun of(
            x: Float,
            y: Float,
            width: Float,
            height: Float,
            radius: Float,
            guiScale: Float,
            glass: BackdropFilter.Glass
        ): LiquidShape {
            val band = min(BAND * guiScale, min(width, height) * 0.5f * BAND_RATIO)
            return LiquidShape(
                x, y, width, height, radius, band,
                displacement = band * DISPLACEMENT * glass.refraction,
                dispersion = DISPERSION,
                highlight = glass.highlight,
                rimWidth = max(1.5f, RIM * guiScale),
                brighten = BRIGHTEN
            )
        }
    }
}
