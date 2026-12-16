package org.lantern.uix.layout

import kotlin.math.roundToInt

/**
 * 滚动容器的偏移（GUI 像素，向下 / 向右为正）：[x]/[y] 是目标位置，滚轮从当前位置缓动过去，拖动滚动条与脚本直接跳到位。
 * 当前位置按读取时刻现算（同 tabs 指示器），同一帧里渲染、命中与槽位摆放读到的一致；上限由 [Scrolling] 读取时夹住。
 * 状态挂在容器实例上：重排后保留，界面重新下发时随组件一起换掉。
 */
class ScrollState {

    var x = 0
        private set
    var y = 0
        private set

    private var fromX = 0
    private var fromY = 0
    private var startMs = 0L
    private var durationMs = 0L

    /** 没滚过、也不在滚回原点的路上：子组件坐标不用换算 */
    val atOrigin: Boolean
        get() = x == 0 && y == 0 && fromX == 0 && fromY == 0

    fun currentX(now: Long): Int = lerp(fromX, x, progress(now))

    fun currentY(now: Long): Int = lerp(fromY, y, progress(now))

    fun jumpTo(x: Int, y: Int) {
        this.x = x.coerceAtLeast(0)
        this.y = y.coerceAtLeast(0)
        fromX = this.x
        fromY = this.y
        durationMs = 0
    }

    /** 从本帧位置缓动到 ([x], [y])；连续滚动时接着当前位置继续，不会跳回上一段的起点。 */
    fun animateTo(x: Int, y: Int, now: Long, durationMs: Long) {
        fromX = currentX(now)
        fromY = currentY(now)
        this.x = x.coerceAtLeast(0)
        this.y = y.coerceAtLeast(0)
        startMs = now
        this.durationMs = durationMs
    }

    /** 内容变少或容器变大后，把目标与缓动起点夹回 [0, max]。 */
    fun clamp(maxX: Int, maxY: Int) {
        if (x > maxX) x = maxX
        if (y > maxY) y = maxY
        if (fromX > maxX) fromX = maxX
        if (fromY > maxY) fromY = maxY
    }

    private fun progress(now: Long): Float {
        if (durationMs <= 0) return 1f
        val t = ((now - startMs).toFloat() / durationMs).coerceIn(0f, 1f)
        if (t >= 1f) {
            fromX = x
            fromY = y
            durationMs = 0
            return 1f
        }
        // ease-out cubic
        return 1f - (1f - t) * (1f - t) * (1f - t)
    }

    private fun lerp(a: Int, b: Int, t: Float): Int = if (t >= 1f) b else (a + (b - a) * t).roundToInt()
}
