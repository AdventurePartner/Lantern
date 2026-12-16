package org.lantern.uix.style

enum class StyleProperty(val key: String) {
    X("x"),
    Y("y"),
    WIDTH("width"),
    HEIGHT("height"),
    COLOR("color"),
    BACKGROUND("background"),
    // 行高（GUI 像素，原版 9）；字体 id（assets/<命名空间>/font/<名字>.json）
    FONT_SIZE("font-size"),
    FONT_FAMILY("font-family"),
    // 圆角（GUI 像素或按短边的百分比）与描边，所有组件通用
    BORDER_RADIUS("border-radius"),
    BORDER_WIDTH("border-width"),
    BORDER_COLOR("border-color"),
    // 毛玻璃 blur(N) / 液态玻璃 liquid-glass(...)：把组件区域背后的世界画面模糊（液态玻璃再加边缘折射与高光）后垫在背景之下，所有组件通用
    BACKDROP_FILTER("backdrop-filter"),
    PLACEHOLDER_COLOR("placeholder-color"),
    OPACITY("opacity"),
    VISIBLE("visible"),
    // text 按 width 或 flex 容器给的宽度折行，nowrap 关闭折行（换行符始终生效）
    WHITE_SPACE("white-space"),

    // 宽高上下限：数值或百分比（相对父容器内容区）
    MIN_WIDTH("min-width"),
    MAX_WIDTH("max-width"),
    MIN_HEIGHT("min-height"),
    MAX_HEIGHT("max-height"),

    // Layout properties
    DISPLAY("display"),
    POSITION("position"),
    FLEX_DIRECTION("flex-direction"),
    JUSTIFY_CONTENT("justify-content"),
    ALIGN_ITEMS("align-items"),
    FLEX_WRAP("flex-wrap"),
    FLEX_GROW("flex-grow"),
    FLEX_SHRINK("flex-shrink"),
    GAP("gap"),
    ANCHOR("anchor"),
    OVERFLOW("overflow"),
    // 单个轴的 overflow，写了就覆盖 overflow；auto / scroll 的容器可以滚动
    OVERFLOW_X("overflow-x"),
    OVERFLOW_Y("overflow-y"),

    // 滚动条：宽度（数字或 none）、颜色（`滑块 [轨道]`）、圆角；滚轮一格滚动的像素
    SCROLLBAR_WIDTH("scrollbar-width"),
    SCROLLBAR_COLOR("scrollbar-color"),
    SCROLLBAR_RADIUS("scrollbar-radius"),
    SCROLL_STEP("scroll-step"),

    // 过渡时长：tabs 指示器滑到新选中的标签头用，`200ms` / `0.2s` / 毫秒数 / `none`
    TRANSITION("transition"),

    // 玩家拖右下角把手调整大小：none / both / horizontal / vertical
    RESIZE("resize"),
    RESIZE_HANDLE_COLOR("resize-handle-color"),

    // Padding
    PADDING("padding"),
    PADDING_TOP("padding-top"),
    PADDING_BOTTOM("padding-bottom"),
    PADDING_LEFT("padding-left"),
    PADDING_RIGHT("padding-right"),

    // Margin
    MARGIN("margin"),
    MARGIN_TOP("margin-top"),
    MARGIN_BOTTOM("margin-bottom"),
    MARGIN_LEFT("margin-left"),
    MARGIN_RIGHT("margin-right"),

    // 原版元素节点（vanilla）
    STACKING("stacking"),

    // 自绘状态控件（icon-bar / progress-bar）
    ICON_WIDTH("icon-width"),
    ICON_HEIGHT("icon-height"),
    ICON_SPACING("icon-spacing"),
    ICONS_PER_ROW("icons-per-row"),
    ROW_SPACING("row-spacing"),
    ROW_DIRECTION("row-direction"),
    VALUE_PER_ICON("value-per-icon"),
    FILL_DIRECTION("fill-direction"),
    AUTO_HIDE("auto-hide"),
    ANIMATE("animate");

    companion object {
        private val BY_KEY = entries.associateBy { it.key }
        fun fromKey(key: String): StyleProperty? = BY_KEY[key]
    }
}
