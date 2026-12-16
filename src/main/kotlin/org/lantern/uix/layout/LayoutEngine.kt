package org.lantern.uix.layout

import org.lantern.uix.enums.AlignItems
import org.lantern.uix.enums.Anchor
import org.lantern.uix.enums.FlexDirection
import org.lantern.uix.enums.JustifyContent
import org.lantern.uix.enums.ResizeMode
import org.lantern.uix.style.Display
import org.lantern.uix.style.StyleProperty
import org.lantern.uix.style.StyleRule
import org.lantern.uix.widget.IWidget
import org.lantern.uix.widget.button.ButtonWidgetImpl
import org.lantern.uix.widget.entity.EntityWidgetImpl
import org.lantern.uix.widget.image.ImageWidgetImpl
import org.lantern.uix.widget.input.InputWidgetImpl
import org.lantern.uix.widget.panel.PanelWidgetImpl
import org.lantern.uix.widget.slot.SlotWidgetImpl
import org.lantern.uix.widget.stat.IconBarWidgetImpl
import org.lantern.uix.widget.stat.ProgressBarWidgetImpl
import org.lantern.uix.widget.text.TextWidgetImpl
import org.lantern.uix.widget.vanilla.VanillaElementWidgetImpl
import org.lantern.uix.util.TextFace
import org.lantern.uix.util.TextLines
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 无状态布局引擎核心，flex 规则对齐 CSS 的常用子集：
 * - 声明了 flex 属性的容器按 flex 排列子组件。容器宽度往下传：没写 width 的文字按可用宽度折行、把后面的兄弟挤开；
 *   支持 flex-grow / flex-shrink、flex-wrap、百分比宽高、min/max，没写交叉轴尺寸的子项按 align-items: stretch 拉伸；
 * - 声明了 position: absolute + anchor 的子组件按锚点定位（按内容的自然尺寸，不受 flex 影响）；
 * - 没有布局属性的容器保持自由摆放（style 的 x/y），向后兼容。
 *
 * 尺寸优先级：运行期覆盖（[LayoutOverrides]）> 样式数值或百分比 > 按内容测量，最后按 min/max 夹住。
 */
object LayoutEngine {

    private const val DEFAULT_IMAGE_SIZE = 16
    const val DEFAULT_BUTTON_WIDTH = 80
    const val DEFAULT_INPUT_WIDTH = 120
    private const val DEFAULT_SLOT_SIZE = 18

    /** 按钮、输入框文字上下留的空：原版字号时默认高 20 */
    private const val CONTROL_TEXT_PADDING = 11

    /** 按钮、输入框没写高度时的默认高度，随 `font-size` 变化 */
    fun controlHeight(face: TextFace): Int = face.lineHeight + CONTROL_TEXT_PADDING

    private data class MemoKey(val widget: IWidget, val availW: Int?, val cbW: Int?, val cbH: Int?)

    /** 单次 [layout] 内的测量缓存：嵌套 flex 会按同样的约束反复测量同一棵子树。 */
    private var memo: HashMap<MemoKey, MeasuredSize>? = null

    /**
     * [offsetX]/[offsetY] 将整棵树的布局原点从屏幕左上角平移到指定位置，
     * 用于容器锚定 overlay（以 AbstractContainerScreen 的 leftPos/topPos 为原点）。
     * 偏移只作用于根矩形；子组件坐标仍相对父级，渲染与命中沿用绝对坐标即可。
     */
    fun layout(
        root: IWidget,
        availableWidth: Int,
        availableHeight: Int,
        offsetX: Int = 0,
        offsetY: Int = 0
    ): LayoutResult {
        val result = LayoutResult()
        // 非容器根节点没有可排的子组件，渲染器按 style 坐标绘制
        if (root !is PanelWidgetImpl) return result
        memo = HashMap()
        try {
            // 将根 widget 放入布局结果，使渲染器能查到它的坐标；没写宽高时铺满可用空间
            val rootStyle = root.style
            val rootW = clampWidth(root, definiteWidth(root, availableWidth) ?: availableWidth, availableWidth)
            val rootH = clampHeight(root, definiteHeight(root, availableHeight) ?: availableHeight, availableHeight)
            val isAbsolute = rootStyle.getString(StyleProperty.POSITION, "") == "absolute"
            val rootRect = if (isAbsolute) {
                val (rootX, rootY) = resolveAnchoredPosition(rootStyle, availableWidth, availableHeight, rootW, rootH)
                LayoutRect(offsetX + rootX, offsetY + rootY, rootW, rootH)
            } else {
                LayoutRect(
                    offsetX + rootStyle.getInt(StyleProperty.X),
                    offsetY + rootStyle.getInt(StyleProperty.Y),
                    rootW,
                    rootH
                )
            }
            result.put(root, rootRect)
            layoutPanel(root, rootW, rootH, true, result)
        } finally {
            memo = null
        }
        return result
    }

    /**
     * 容器尺寸已定，排它的子组件（坐标相对容器左上角），再逐层往下排子容器。
     * [heightDefinite]：容器高度是写定的（数值、百分比、覆盖或根节点），否则是按内容撑出来的——
     * 这时子组件的百分比高度按未设置处理（同 CSS），测量与排版两遍结果才一致。
     */
    private fun layoutPanel(panel: PanelWidgetImpl, width: Int, height: Int, heightDefinite: Boolean, result: LayoutResult) {
        val percentH = if (heightDefinite) height else null
        if (!isFlex(panel.style)) {
            layoutFreeform(panel, width, percentH, result)
            recordContentSize(panel, width, height, result)
            return
        }

        val padding = Edges.parsePadding(panel.style)
        val contentW = (width - padding.horizontal).coerceAtLeast(0)
        val contentH = (height - padding.vertical).coerceAtLeast(0)
        val contentPercentH = if (heightDefinite) contentH else null
        flex(panel, contentW, contentH, contentPercentH, result, padding.left, padding.top)

        panel.children.forEach { child ->
            if (isAbsolute(child) && !Display.isNone(child)) layoutAbsoluteChild(child, width, height, percentH, result)
        }

        panel.children.forEach { child ->
            if (child is PanelWidgetImpl && !Display.isNone(child)) {
                val childPercentBase = if (isAbsolute(child)) percentH else contentPercentH
                result.get(child)?.let {
                    layoutPanel(child, it.width, it.height, definiteHeight(child, childPercentBase) != null, result)
                }
            }
        }
        recordContentSize(panel, width, height, result)
    }

    /**
     * 滚动容器的内容尺寸：子组件（含 margin）最远到哪，加上右、下内边距，至少是容器自身尺寸。
     * 绝对定位的子组件也算在内（同 CSS），它们跟着内容一起滚。
     */
    private fun recordContentSize(panel: PanelWidgetImpl, width: Int, height: Int, result: LayoutResult) {
        if (!Overflow.scrolls(panel)) return
        val padding = Edges.parsePadding(panel.style)
        var right = 0
        var bottom = 0
        panel.children.forEach { child ->
            if (Display.isNone(child)) return@forEach
            val rect = result.get(child) ?: return@forEach
            val margin = Edges.parseMargin(child.style)
            right = maxOf(right, rect.x + rect.width + margin.right)
            bottom = maxOf(bottom, rect.y + rect.height + margin.bottom)
        }
        result.putContentSize(panel, ContentSize(maxOf(width, right + padding.right), maxOf(height, bottom + padding.bottom)))
    }

    /**
     * 自由摆放：子组件用 style 的 x/y，渲染器自己取尺寸。
     * 子组件需要确定尺寸时（flex 容器、百分比宽高、可拖拽调整、有运行期覆盖）才记录 rect，其余保持原样；
     * 滚动容器的子组件都记录 rect——滚动偏移是在 rect 上扣的。
     */
    private fun layoutFreeform(panel: PanelWidgetImpl, width: Int, percentH: Int?, result: LayoutResult) {
        val scrolls = Overflow.scrolls(panel)
        panel.children.forEach { child ->
            if (Display.isNone(child)) return@forEach
            val needsRect = scrolls ||
                (child is PanelWidgetImpl && isFlex(child.style)) ||
                LayoutOverrides.has(child) ||
                isPercent(child.style, StyleProperty.WIDTH) ||
                isPercent(child.style, StyleProperty.HEIGHT) ||
                ResizeMode.of(child.style) != ResizeMode.NONE
            if (needsRect) {
                val size = measure(child, null, width, percentH)
                val x = child.style.getInt(StyleProperty.X)
                val y = child.style.getInt(StyleProperty.Y)
                result.put(child, LayoutRect(x, y, size.width, size.height))
                if (child is PanelWidgetImpl) {
                    layoutPanel(child, size.width, size.height, definiteHeight(child, percentH) != null, result)
                }
            } else if (child is PanelWidgetImpl) {
                val styleH = child.style.getInt(StyleProperty.HEIGHT)
                layoutPanel(child, child.style.getInt(StyleProperty.WIDTH), styleH, styleH > 0, result)
            }
        }
    }

    // region flex

    private class FlexItem(
        val widget: IWidget,
        val margin: Edges,
        val marginMain: Int,
        val marginCross: Int,
        val definiteCross: Int?,
        /** 基准主轴尺寸：写了的尺寸，否则横排取不折行的宽度、竖排取在交叉宽度下量出的高度。 */
        val base: Int,
        /** 压缩下限 */
        val minMain: Int,
        val maxMain: Int,
        val grow: Float,
        val shrink: Float
    ) {
        var main = base
        var cross = 0
    }

    /**
     * 按 flex 排列 [panel] 的流内子组件，返回内容占用的尺寸。
     * [contentW]/[contentH] 是内容区尺寸，null 表示不确定（测量自然尺寸时）；
     * [percentH] 是子组件百分比高度的基准（容器高度按内容撑开时为 null，宽度的基准就是 [contentW]）；
     * [result] 为 null 时只测量不记录，坐标以 ([originX], [originY]) 为内容区原点。
     */
    private fun flex(
        panel: PanelWidgetImpl,
        contentW: Int?,
        contentH: Int?,
        percentH: Int?,
        result: LayoutResult?,
        originX: Int,
        originY: Int
    ): MeasuredSize {
        val style = panel.style
        val isRow = direction(style) == FlexDirection.ROW
        val justify = JustifyContent.fromKey(style.getString(StyleProperty.JUSTIFY_CONTENT, "start")) ?: JustifyContent.START
        val align = AlignItems.fromKey(style.getString(StyleProperty.ALIGN_ITEMS, "start")) ?: AlignItems.START
        val gap = style.getInt(StyleProperty.GAP)
        val mainAvail = if (isRow) contentW else contentH
        val crossAvail = if (isRow) contentH else contentW

        val items = inFlow(panel).map { flexItem(it, isRow, contentW, contentH, percentH) }
        if (items.isEmpty()) return MeasuredSize(0, 0)

        val lines = if (isWrap(style) && mainAvail != null) breakLines(items, mainAvail, gap) else listOf(items)
        if (mainAvail != null) lines.forEach { resolveFlexibleLengths(it, mainAvail, gap) }

        // 主轴尺寸定了再量交叉尺寸：横排里被压窄的文字会折行变高
        items.forEach { item ->
            item.cross = item.definiteCross ?: if (isRow) {
                heightAtWidth(item.widget, item.main, contentW, percentH)
            } else {
                measure(item.widget, crossAvail?.let { (it - item.marginCross).coerceAtLeast(0) }, contentW, percentH).width
            }
        }

        // 每行的交叉尺寸：单行且容器交叉尺寸确定时占满容器（同 CSS），否则取该行最大的子项
        val naturalLineCross = lines.map { line -> line.maxOf { it.cross + it.marginCross } }
        val lineCross = if (lines.size == 1 && crossAvail != null) listOf(crossAvail) else naturalLineCross

        if (align == AlignItems.STRETCH) {
            lines.forEachIndexed { index, line ->
                line.forEach { item ->
                    if (item.definiteCross != null) return@forEach
                    val stretched = (lineCross[index] - item.marginCross).coerceAtLeast(0)
                    item.cross = if (isRow) {
                        clampHeight(item.widget, stretched, percentH)
                    } else {
                        clampWidth(item.widget, stretched, contentW)
                    }
                }
            }
        }

        var mainExtent = 0
        var crossCursor = 0
        lines.forEachIndexed { index, line ->
            val used = line.sumOf { it.main + it.marginMain } + gap * (line.size - 1)
            mainExtent = maxOf(mainExtent, used)
            if (result != null) {
                placeLine(line, isRow, justify, align, gap, ((mainAvail ?: used) - used).coerceAtLeast(0),
                    crossCursor, lineCross[index], originX, originY, result)
            }
            crossCursor += lineCross[index] + gap
        }
        val crossExtent = naturalLineCross.sum() + gap * (lines.size - 1)
        return if (isRow) MeasuredSize(mainExtent, crossExtent) else MeasuredSize(crossExtent, mainExtent)
    }

    private fun flexItem(child: IWidget, isRow: Boolean, contentW: Int?, contentH: Int?, percentH: Int?): FlexItem {
        val style = child.style
        val margin = Edges.parseMargin(style)
        val marginMain = if (isRow) margin.horizontal else margin.vertical
        val marginCross = if (isRow) margin.vertical else margin.horizontal
        val definiteW = definiteWidth(child, contentW)?.let { clampWidth(child, it, contentW) }
        val definiteH = definiteHeight(child, percentH)?.let { clampHeight(child, it, percentH) }
        val definiteMain = if (isRow) definiteW else definiteH
        val mainPercentBase = if (isRow) contentW else percentH
        val crossAvail = if (isRow) contentH else contentW

        val base = definiteMain ?: if (isRow) {
            measure(child, null, contentW, percentH).width
        } else {
            measure(child, crossAvail?.let { (it - marginCross).coerceAtLeast(0) }, contentW, percentH).height
        }
        val explicitMin = style.getLength(if (isRow) StyleProperty.MIN_WIDTH else StyleProperty.MIN_HEIGHT, mainPercentBase)
        val maxMain = style.getLength(if (isRow) StyleProperty.MAX_WIDTH else StyleProperty.MAX_HEIGHT, mainPercentBase)
        // 压缩下限：写了 min 用 min；写了固定尺寸的不压；主轴方向能滚动的容器可以压到 0（同 CSS，压掉的部分滚动）；
        // 横排压到内容最窄宽度为止，竖排不压到内容以下
        val scrollsOnMain = if (isRow) Overflow.scrollsX(child) else Overflow.scrollsY(child)
        val floor = explicitMin ?: definiteMain ?: when {
            scrollsOnMain -> 0
            isRow -> minOf(minContentWidth(child, contentW, percentH), base)
            else -> base
        }

        return FlexItem(
            widget = child,
            margin = margin,
            marginMain = marginMain,
            marginCross = marginCross,
            definiteCross = if (isRow) definiteH else definiteW,
            base = base,
            minMain = floor,
            maxMain = maxOf(maxMain ?: Int.MAX_VALUE, floor),
            grow = style.getFloat(StyleProperty.FLEX_GROW, 0f).coerceAtLeast(0f),
            shrink = style.getFloat(StyleProperty.FLEX_SHRINK, 1f).coerceAtLeast(0f)
        )
    }

    /** flex-wrap：按基准尺寸依次放，放不下就开新行，每行至少一个。 */
    private fun breakLines(items: List<FlexItem>, mainAvail: Int, gap: Int): List<List<FlexItem>> {
        val lines = mutableListOf<List<FlexItem>>()
        var current = mutableListOf<FlexItem>()
        var used = 0
        for (item in items) {
            val outer = item.base + item.marginMain
            if (current.isNotEmpty() && used + gap + outer > mainAvail) {
                lines.add(current)
                current = mutableListOf()
                used = 0
            }
            used += if (current.isEmpty()) outer else gap + outer
            current.add(item)
        }
        if (current.isNotEmpty()) lines.add(current)
        return lines
    }

    /**
     * CSS 的「解析弹性长度」：剩余空间按 flex-grow 分，不够时按 flex-shrink × 基准尺寸压，
     * 碰到 min/max 的项冻结在边界上、剩下的重新分，直到没有越界。
     */
    private fun resolveFlexibleLengths(line: List<FlexItem>, mainAvail: Int, gap: Int) {
        val inner = (mainAvail - gap * (line.size - 1) - line.sumOf { it.marginMain }).toFloat()
        val baseTotal = line.sumOf { it.base }
        if (inner == baseTotal.toFloat()) return
        val growing = inner > baseTotal

        val target = FloatArray(line.size) { line[it].base.toFloat() }
        val clamped = FloatArray(line.size)
        val frozen = BooleanArray(line.size) { (if (growing) line[it].grow else line[it].shrink) <= 0f }
        while (true) {
            var frozenSize = 0f
            var unfrozenBase = 0f
            var factorSum = 0f
            var rawFactorSum = 0f
            for (i in line.indices) {
                val item = line[i]
                if (frozen[i]) {
                    frozenSize += target[i]
                    continue
                }
                unfrozenBase += item.base
                rawFactorSum += if (growing) item.grow else item.shrink
                factorSum += if (growing) item.grow else item.shrink * item.base
            }
            if (factorSum <= 0f) break
            var free = inner - frozenSize - unfrozenBase
            // 系数之和不足 1 时只分出相应比例（flex-grow: 0.5 只占一半剩余空间）
            if (rawFactorSum < 1f) free *= rawFactorSum

            var violation = 0f
            for (i in line.indices) {
                if (frozen[i]) continue
                val item = line[i]
                val share = if (growing) item.grow / factorSum else item.shrink * item.base / factorSum
                target[i] = item.base + free * share
                clamped[i] = target[i].coerceIn(item.minMain.toFloat(), item.maxMain.toFloat())
                violation += clamped[i] - target[i]
            }
            if (abs(violation) < 0.001f) {
                for (i in line.indices) if (!frozen[i]) target[i] = clamped[i]
                break
            }
            for (i in line.indices) {
                if (frozen[i]) continue
                val minViolated = clamped[i] > target[i]
                val maxViolated = clamped[i] < target[i]
                if ((violation > 0f && minViolated) || (violation < 0f && maxViolated)) {
                    frozen[i] = true
                    target[i] = clamped[i]
                }
            }
        }

        // 累计取整：整行加起来与分到的空间一致，不会因逐项取整多出或缺像素
        var cumulative = 0f
        var previous = 0
        for (i in line.indices) {
            cumulative += target[i]
            val rounded = cumulative.roundToInt()
            line[i].main = (rounded - previous).coerceAtLeast(0)
            previous = rounded
        }
    }

    private fun placeLine(
        line: List<FlexItem>,
        isRow: Boolean,
        justify: JustifyContent,
        align: AlignItems,
        gap: Int,
        freeSpace: Int,
        lineStart: Int,
        lineCross: Int,
        originX: Int,
        originY: Int,
        result: LayoutResult
    ) {
        // 根据 justify-content 计算主轴起始偏移和间距
        var mainOffset: Int
        val extraGap: Int
        when (justify) {
            JustifyContent.START -> {
                mainOffset = 0
                extraGap = 0
            }
            JustifyContent.CENTER -> {
                mainOffset = freeSpace / 2
                extraGap = 0
            }
            JustifyContent.END -> {
                mainOffset = freeSpace
                extraGap = 0
            }
            JustifyContent.SPACE_BETWEEN -> {
                mainOffset = 0
                extraGap = if (line.size > 1) freeSpace / (line.size - 1) else 0
            }
            JustifyContent.SPACE_EVENLY -> {
                val evenSpace = freeSpace / (line.size + 1)
                mainOffset = evenSpace
                extraGap = evenSpace
            }
        }

        line.forEach { item ->
            val outerCross = item.cross + item.marginCross
            val crossOffset = when (align) {
                AlignItems.START, AlignItems.STRETCH -> 0
                AlignItems.CENTER -> (lineCross - outerCross) / 2
                AlignItems.END -> lineCross - outerCross
            }
            val margin = item.margin
            val rect = if (isRow) {
                LayoutRect(
                    originX + mainOffset + margin.left,
                    originY + lineStart + crossOffset + margin.top,
                    item.main,
                    item.cross
                )
            } else {
                LayoutRect(
                    originX + lineStart + crossOffset + margin.left,
                    originY + mainOffset + margin.top,
                    item.cross,
                    item.main
                )
            }
            result.put(item.widget, rect)
            mainOffset += item.main + item.marginMain + gap + extraGap
        }
    }

    // endregion

    /** 按 `anchor` 与 margin 把 [widgetW]×[widgetH] 放进容器，返回相对容器左上角的坐标（tabs 指示器也用它）。 */
    internal fun resolveAnchoredPosition(
        style: StyleRule,
        containerW: Int,
        containerH: Int,
        widgetW: Int,
        widgetH: Int
    ): Pair<Int, Int> {
        val margin = Edges.parseMargin(style)
        val anchorStr = style.getString(StyleProperty.ANCHOR, "top-left")
        val anchor = Anchor.fromKey(anchorStr) ?: Anchor.TOP_LEFT

        return when (anchor) {
            Anchor.TOP_LEFT -> margin.left to margin.top
            Anchor.TOP_CENTER -> (containerW - widgetW) / 2 to margin.top
            Anchor.TOP_RIGHT -> (containerW - widgetW - margin.right) to margin.top
            Anchor.CENTER_LEFT -> margin.left to (containerH - widgetH) / 2
            Anchor.CENTER -> (containerW - widgetW) / 2 to (containerH - widgetH) / 2
            Anchor.CENTER_RIGHT -> (containerW - widgetW - margin.right) to (containerH - widgetH) / 2
            Anchor.BOTTOM_LEFT -> margin.left to (containerH - widgetH - margin.bottom)
            Anchor.BOTTOM_CENTER -> (containerW - widgetW) / 2 to (containerH - widgetH - margin.bottom)
            Anchor.BOTTOM_RIGHT -> (containerW - widgetW - margin.right) to (containerH - widgetH - margin.bottom)
        }
    }

    /** 锚点定位的子组件按内容的自然尺寸（不随容器宽度折行），百分比相对容器整体尺寸。 */
    private fun layoutAbsoluteChild(
        child: IWidget,
        containerW: Int,
        containerH: Int,
        percentH: Int?,
        result: LayoutResult
    ) {
        val size = measure(child, null, containerW, percentH)
        val (x, y) = resolveAnchoredPosition(child.style, containerW, containerH, size.width, size.height)
        result.put(child, LayoutRect(x, y, size.width, size.height))
    }

    // region 测量

    internal data class MeasuredSize(val width: Int, val height: Int)

    /** 不受父容器约束的自然尺寸，用于没参与布局计算的组件补齐命中与裁切区域。 */
    internal fun measureWidget(widget: IWidget): MeasuredSize = measure(widget, null, null, null)

    /**
     * [availW]：可用宽度上限，文字按它折行、auto 宽度的容器不超过它；null 表示不限。
     * [cbW]/[cbH]：父容器内容区尺寸，百分比按它解析；null 表示不确定（百分比按未设置处理）。
     */
    private fun measure(widget: IWidget, availW: Int?, cbW: Int?, cbH: Int?): MeasuredSize {
        val key = MemoKey(widget, availW, cbW, cbH)
        memo?.get(key)?.let { return it }
        val size = measureUncached(widget, availW, cbW, cbH)
        memo?.put(key, size)
        return size
    }

    private fun measureUncached(widget: IWidget, availW: Int?, cbW: Int?, cbH: Int?): MeasuredSize {
        if (Display.isNone(widget)) return MeasuredSize(0, 0)
        val definiteW = definiteWidth(widget, cbW)?.let { clampWidth(widget, it, cbW) }
        val definiteH = definiteHeight(widget, cbH)?.let { clampHeight(widget, it, cbH) }
        val size = measureContent(widget, definiteW, definiteH, availW, cbW, cbH)
        val width = clampWidth(widget, size.width, cbW)
        val height = if (width != size.width && definiteH == null && (widget is TextWidgetImpl || widget is PanelWidgetImpl)) {
            // min/max 改了宽度：文字与容器的高度随宽度变，按夹住后的宽度重量
            measureContent(widget, width, null, width, cbW, cbH).height
        } else {
            size.height
        }
        return MeasuredSize(width, clampHeight(widget, height, cbH))
    }

    /** 宽度已由 flex 分配好时的高度。 */
    private fun heightAtWidth(widget: IWidget, width: Int, cbW: Int?, cbH: Int?): Int {
        definiteHeight(widget, cbH)?.let { return clampHeight(widget, it, cbH) }
        return clampHeight(widget, measureContent(widget, width, null, width, cbW, cbH).height, cbH)
    }

    /** [width]/[height] 为已确定的尺寸（null = 按内容测量）。 */
    private fun measureContent(
        widget: IWidget,
        width: Int?,
        height: Int?,
        availW: Int?,
        cbW: Int?,
        cbH: Int?
    ): MeasuredSize = when (widget) {
        is TextWidgetImpl -> measureText(widget, width, height, availW)

        is ImageWidgetImpl -> MeasuredSize(width ?: DEFAULT_IMAGE_SIZE, height ?: DEFAULT_IMAGE_SIZE)

        is ButtonWidgetImpl -> MeasuredSize(width ?: DEFAULT_BUTTON_WIDTH, height ?: controlHeight(TextFace.of(widget.style)))

        is InputWidgetImpl -> MeasuredSize(width ?: DEFAULT_INPUT_WIDTH, height ?: controlHeight(TextFace.of(widget.style)))

        is SlotWidgetImpl -> MeasuredSize(width ?: DEFAULT_SLOT_SIZE, height ?: DEFAULT_SLOT_SIZE)

        is VanillaElementWidgetImpl -> MeasuredSize(
            width = width ?: widget.element?.naturalWidth ?: 0,
            height = height ?: widget.element?.naturalHeight ?: 0
        )

        is IconBarWidgetImpl -> MeasuredSize(width ?: widget.rowWidth, height ?: widget.iconHeight)

        is ProgressBarWidgetImpl -> MeasuredSize(
            width = width ?: ProgressBarWidgetImpl.DEFAULT_WIDTH,
            height = height ?: ProgressBarWidgetImpl.DEFAULT_HEIGHT
        )

        is EntityWidgetImpl -> MeasuredSize(
            width = width ?: EntityWidgetImpl.DEFAULT_WIDTH,
            height = height ?: EntityWidgetImpl.DEFAULT_HEIGHT
        )

        is PanelWidgetImpl -> measurePanel(widget, width, height, availW)
        else -> MeasuredSize(width ?: 0, height ?: 0)
    }

    /**
     * 多行文字：高按行数，折行规则同 TextRenderer（[TextLines]）。
     * 发生了折行就占满折行宽度（同 CSS 的 fit-content），渲染时按 rect 宽度再折一次结果不变；没折行时宽取最宽一行。
     */
    private fun measureText(widget: TextWidgetImpl, width: Int?, height: Int?, availW: Int?): MeasuredSize {
        if (width != null && height != null) {
            return MeasuredSize(width, height)
        }
        val face = TextFace.of(widget.style)
        val wrapWidth = TextLines.wrapWidth(widget.style, width ?: availW ?: 0)
        if (TextLines.isSingleLine(face, widget.text, wrapWidth)) {
            return MeasuredSize(
                width = width ?: face.width(widget.text),
                height = height ?: face.lineHeight
            )
        }
        val lines = TextLines.layout(face, widget.text, wrapWidth)
        val wrapped = wrapWidth > 0 && lines.size > TextLines.split(widget.text).size
        return MeasuredSize(
            width = width ?: if (wrapped) wrapWidth else TextLines.width(face, lines),
            height = height ?: lines.size * face.lineHeight
        )
    }

    /** auto 宽度的 flex 容器：宽 = min(内容不折行时的宽, 可用宽)，高按这个宽度排出来的内容算。 */
    private fun measurePanel(widget: PanelWidgetImpl, width: Int?, height: Int?, availW: Int?): MeasuredSize {
        if (width != null && height != null) {
            return MeasuredSize(width, height)
        }

        val style = widget.style
        val padding = Edges.parsePadding(style)
        if (!isFlex(style)) {
            val content = measureFreeformContent(widget, width, height)
            return MeasuredSize(
                width = width ?: content.width + padding.horizontal,
                height = height ?: content.height + padding.vertical
            )
        }

        val innerH = height?.let { (it - padding.vertical).coerceAtLeast(0) }
        if (width == null) {
            val natural = flex(widget, null, innerH, innerH, null, 0, 0)
            val naturalW = natural.width + padding.horizontal
            if (availW == null || naturalW <= availW) {
                return MeasuredSize(naturalW, height ?: natural.height + padding.vertical)
            }
        }
        val resolvedW = width ?: availW!!.coerceAtLeast(0)
        val content = flex(widget, (resolvedW - padding.horizontal).coerceAtLeast(0), innerH, innerH, null, 0, 0)
        return MeasuredSize(resolvedW, height ?: content.height + padding.vertical)
    }

    private fun measureFreeformContent(widget: PanelWidgetImpl, cbW: Int?, cbH: Int?): MeasuredSize {
        var width = 0
        var height = 0

        widget.children.forEach { child ->
            if (Display.isNone(child)) return@forEach
            val childSize = measure(child, null, cbW, cbH)
            val x = child.style.getInt(StyleProperty.X)
            val y = child.style.getInt(StyleProperty.Y)
            val margin = Edges.parseMargin(child.style)

            width = maxOf(width, x + childSize.width + margin.horizontal)
            height = maxOf(height, y + childSize.height + margin.vertical)
        }

        return MeasuredSize(width, height)
    }

    /** flex 横排压缩的下限宽度：文字压到最长的词，flex 容器按子项递归，其余组件不压。 */
    private fun minContentWidth(widget: IWidget, cbW: Int?, cbH: Int?): Int {
        val style = widget.style
        style.getLength(StyleProperty.MIN_WIDTH, cbW)?.let { return it }
        definiteWidth(widget, cbW)?.let { return clampWidth(widget, it, cbW) }
        return when {
            widget is TextWidgetImpl && !TextLines.isNoWrap(style) ->
                TextLines.minContentWidth(TextFace.of(style), widget.text)
            // 能横滚的容器再窄也能看全内容
            Overflow.scrollsX(widget) -> Edges.parsePadding(style).horizontal
            widget is PanelWidgetImpl && isFlex(style) -> {
                val children = inFlow(widget)
                val mins = children.map { minContentWidth(it, null, null) + Edges.parseMargin(it.style).horizontal }
                val content = if (direction(style) == FlexDirection.ROW && !isWrap(style)) {
                    mins.sum() + style.getInt(StyleProperty.GAP) * (children.size - 1).coerceAtLeast(0)
                } else {
                    mins.maxOrNull() ?: 0
                }
                content + Edges.parsePadding(style).horizontal
            }
            else -> measure(widget, null, cbW, cbH).width
        }
    }

    // endregion

    // region 样式解析

    private fun definiteWidth(widget: IWidget, cbW: Int?): Int? =
        LayoutOverrides.width(widget) ?: widget.style.getLength(StyleProperty.WIDTH, cbW)

    private fun definiteHeight(widget: IWidget, cbH: Int?): Int? =
        LayoutOverrides.height(widget) ?: widget.style.getLength(StyleProperty.HEIGHT, cbH)

    private fun clampWidth(widget: IWidget, value: Int, cbW: Int?): Int =
        clamp(value, widget.style.getLength(StyleProperty.MIN_WIDTH, cbW), widget.style.getLength(StyleProperty.MAX_WIDTH, cbW))

    private fun clampHeight(widget: IWidget, value: Int, cbH: Int?): Int =
        clamp(value, widget.style.getLength(StyleProperty.MIN_HEIGHT, cbH), widget.style.getLength(StyleProperty.MAX_HEIGHT, cbH))

    /** min 优先于 max（同 CSS）。 */
    private fun clamp(value: Int, min: Int?, max: Int?): Int {
        var result = value
        if (max != null) result = minOf(result, max)
        if (min != null) result = maxOf(result, min)
        return result
    }

    /** 写了任一 flex 属性的容器按 flex 排列；单独写 gap 不触发，`display: none` 不算。 */
    private fun isFlex(style: StyleRule): Boolean =
        (style.get(StyleProperty.DISPLAY) != null && !Display.isNone(style)) ||
            style.get(StyleProperty.FLEX_DIRECTION) != null ||
            style.get(StyleProperty.JUSTIFY_CONTENT) != null ||
            style.get(StyleProperty.ALIGN_ITEMS) != null ||
            style.get(StyleProperty.FLEX_WRAP) != null

    private fun direction(style: StyleRule): FlexDirection =
        FlexDirection.fromKey(style.getString(StyleProperty.FLEX_DIRECTION, "column")) ?: FlexDirection.COLUMN

    private fun isWrap(style: StyleRule): Boolean = style.getString(StyleProperty.FLEX_WRAP) == "wrap"

    private fun isAbsolute(widget: IWidget): Boolean =
        widget.style.getString(StyleProperty.POSITION, "") == "absolute"

    /** 参与 flex 排列的子组件：锚点定位的另排，`display: none` 的不占位。 */
    private fun inFlow(panel: PanelWidgetImpl): List<IWidget> =
        panel.children.filter { !isAbsolute(it) && !Display.isNone(it) }

    private fun isPercent(style: StyleRule, property: StyleProperty): Boolean =
        (style.get(property) as? String)?.trim()?.endsWith("%") == true

    // endregion
}
