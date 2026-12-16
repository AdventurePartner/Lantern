# 样式写法

所有组件的位置、大小、颜色都写在 `style` 里。本页集中说明通用样式：常用设置、背景、圆角与描边、毛玻璃与液态玻璃、文字大小与字体、贴屏幕边缘、自动排列、裁切、滚动、复用和变量文字。

## 常用设置

| 设置名 | 说明 |
|---|---|
| `x`、`y` | 离左上角的距离 |
| `width`、`height` | 宽和高；可以写百分比（如 `50%`），见[百分比宽高](#百分比宽高) |
| `min-width`、`max-width`、`min-height`、`max-height` | 宽高的下限和上限，也可以写百分比 |
| `color` | 文字颜色 |
| `background` | 背景，所有组件通用，写法见下 |
| `border-radius` | 圆角，所有组件通用，见[圆角与描边](#圆角与描边) |
| `border-width`、`border-color` | 描边宽度和颜色，所有组件通用，见[圆角与描边](#圆角与描边) |
| `backdrop-filter` | 毛玻璃或液态玻璃：把组件背后的游戏画面模糊（液态玻璃还会在边缘折射、加高光）后垫在背景下面，所有组件通用，见[毛玻璃](#毛玻璃-backdrop-filter)、[液态玻璃](#液态玻璃-liquid-glass) |
| `font-size`、`font-family` | 文字大小和字体（text、button、input），见[文字大小与字体](#文字大小与字体) |
| `placeholder-color` | 输入框提示文字颜色 |
| `visible` | 是否显示，`true` 或 `false`；隐藏后仍占着位置 |
| `display` | 写 `none` 时隐藏且不占位置，自动排列里后面的内容会补上来（折叠面板常用；选项卡直接用 [`tabs`](tabs.md)）；写 `flex` 开启[自动排列](#自动排列) |
| `overflow` | 写 `hidden` 时裁掉超出自己区域的部分，见[裁掉超出部分](#裁掉超出部分)；写 `auto` 或 `scroll` 时内容多了可以滚动，见[滚动](#滚动) |
| `overflow-x`、`overflow-y` | 只设横向或竖向，写法同 `overflow`，见[滚动](#滚动) |
| `white-space` | 写 `nowrap` 时文字不自动折行（换行符照常生效），见[多行文字](components.md#多行文字) |
| `resize` | 让玩家拖右下角调整大小，见[拖拽调整大小](components.md#拖拽调整大小-resize) |

鼠标提示 `tooltip` 不是样式，要和 `type` 写在同一层，见[鼠标提示](components.md#鼠标提示-tooltip)。

颜色可以写成 `#ffffff`，也可以写成带透明度的 `#80ffffff`。配置里颜色值要加引号（`#` 在 YAML 里是注释）。

## 背景 `background`

和 CSS 一样，所有组件（panel、div、button、input、slot、text、image、hotbar-selection、
vanilla、icon-bar、progress-bar）都用同一个 `background`，写法与效果完全一致：

| 写法 | 效果 |
|---|---|
| 不写 | 组件自己的默认背景（见下表） |
| `none`、`transparent` 或 `false` | 不画背景 |
| `"#RRGGBB"`、`"#AARRGGBB"` | 纯色铺满组件区域 |
| `"url(lantern:textures/ui/bg.png)"` | 贴图拉伸铺满组件区域，也支持 http(s) 地址；可以用 png 或 gif，gif 会播放动画（见[动图 gif](#动图-gif)） |

写错的值会回退到默认背景，并在客户端日志里提示一次。

| 组件 | 默认背景 |
|---|---|
| panel、div、text、image、hotbar-selection、vanilla、icon-bar、progress-bar | 无 |
| button | `#333333` |
| input | `#1a1a1a`（另有 1 像素边框，见[圆角与描边](#圆角与描边)） |
| slot | 原版风格灰框 |

image、hotbar-selection 的背景画在它们的 `texture` 之下。

### 动图 gif

所有能填贴图的地方都能用 gif：`background: url(...)`、image 和 hotbar-selection 的 `texture`、
icon-bar 与 progress-bar 的贴图、gui 的 `backdrop`。本地资源包里的 gif 和 http(s) 地址的 gif 都会逐帧播放。

- 资源包里的文件靠扩展名识别，文件名必须以 `.gif` 结尾；http(s) 地址按文件内容识别，扩展名不限。
- 第一次显示时要先在后台解码，解码完成前这块什么都不画（按钮也不画默认底色）。资源刷新或按 F3+T 后会重新解码，动画从头播放。
- 最多每秒 20 帧：播放速度按 gif 里写的时长走，但帧间隔小于 50 毫秒的 gif 会跳帧。
- 同一个 gif 文件用在多处时共用一个播放进度，画面同步；重新打开界面不会从第一帧开始。
- 每一帧都按整张画布解码后放在内存里，大约占 宽 × 高 × 帧数 × 4 字节（512×512、100 帧约 100 MB），界面用的 gif 尽量做小。
- 和 png 一样，圆角不裁切贴图背景。

## 圆角与描边

和 CSS 一样，所有组件都能写圆角和描边，不需要贴图：

```yml
- type: div
  style:
    width: 300
    height: 90
    background: "#CC202428"
    border-radius: 8
    border-width: 0.5
    border-color: "#60FFFFFF"
```

| 设置名 | 说明 |
|---|---|
| `border-radius` | 圆角半径（像素，可以带小数），或按短边算的百分比（如 `50%`）。超过短边一半时按一半画，所以写一个很大的数（如 `999`）就是两头半圆的胶囊形，宽高相等时就是圆 |
| `border-width` | 描边宽度（像素，可以带小数）。按屏幕实际像素画，界面缩放 2 以上时写 `0.5` 能得到比 1 更细的线；最细是屏幕上的 1 个像素 |
| `border-color` | 描边颜色，支持透明度 |

- 只写 `border-color` 不写 `border-width` 时描边宽 1；写 `border-width: 0` 去掉描边。
- input 自带 1 像素边框：没写 `border-color` 时平时灰色、获得焦点时变蓝；写了 `border-color` 后两种状态都用它。
- 圆角对纯色背景和描边生效，按屏幕实际像素画并做了边缘平滑。贴图背景（`url(...)`）和 slot 的默认灰框仍是直角。
- 描边画在组件区域以内，不额外占位置；描边和背景不重叠，都是半透明时也不会叠出更深的边。
- 圆角只影响画出来的样子：点击范围和 `overflow: hidden` 的裁切范围仍是整个矩形。

## 毛玻璃 `backdrop-filter`

和 CSS 的 `backdrop-filter: blur()` 类似，把组件背后的游戏画面模糊后垫在背景下面，再配上半透明背景和浅色描边，就是常见的毛玻璃面板，不需要贴图：

```yml
- type: div
  style:
    width: 380
    height: 120
    backdrop-filter: blur(6)
    background: "#59202428"
    border-radius: 10
    border-width: 0.5
    border-color: "#50FFFFFF"
```

| 写法 | 效果 |
|---|---|
| `blur(6)`、`blur(6px)` 或 `6` | 模糊半径（像素），数字越大越糊，最大 `32` |
| `none` 或不写 | 不模糊 |

- 所有组件都能写，按钮、输入框也可以做成毛玻璃。模糊按组件的圆角裁好边，`background` 和描边照常画在它上面；背景写成半透明色才看得出玻璃效果，写成不透明色就把玻璃整个盖住了。
- 模糊的是**游戏世界的画面**（含手里拿的东西）。原版 HUD、其他界面面板、原版界面自带的暗色底这些先画的东西不会透过玻璃显示，而是被玻璃盖住。
- 在 `gui` 界面里，界面的 `backdrop` 是纯色时，玻璃上会补一层同样的颜色，和周围一样暗；`backdrop` 写成贴图时不补。
- 模糊强度按档位近似，相近的数字可能看起来一样。同一时刻用到的不同强度超过 4 种时，多出来的按最接近的一种画。
- 玻璃刚出现的第一帧只有背景色，下一帧起才有模糊；没有进入世界时（例如标题画面）只画背景色。
- 模糊每帧计算一次，界面上没有毛玻璃时不计算；多块面板用同一强度时只算一遍。

## 液态玻璃 `liquid-glass`

`backdrop-filter` 写 `liquid-glass` 就是类似 iOS 的液态玻璃：背后的游戏画面轻微模糊，靠近圆角边缘的地方像透过一块厚玻璃那样被弯折放大，边缘带一点彩色色散，左上和右下有一圈高光。圆形按钮、胶囊按钮和圆角面板都能用：

```yml
- type: div
  style:
    width: 40
    height: 40
    border-radius: 50%
    backdrop-filter: liquid-glass

- type: button
  text: "确定"
  style:
    width: 80
    height: 24
    border-radius: 12
    backdrop-filter: liquid-glass(3, 1.5, 0.8)
    background: "#10FFFFFF"
```

括号里的三个参数都可以省略，省略时用默认值；只想改后面的参数时，前面的也要写上：

| 写法 | 效果 |
|---|---|
| `liquid-glass` | 全用默认值：模糊 `2`、折射 `1`、高光 `1` |
| `liquid-glass(模糊)` | 内部模糊半径（像素），和 `blur()` 的数字一样，最大 `32`；写 `0` 基本清透 |
| `liquid-glass(模糊, 折射)` | 折射强度，`1` 是默认，`0` 不弯折（也没有色散），最大 `3` |
| `liquid-glass(模糊, 折射, 高光)` | 边缘高光强度，`1` 是默认，`0` 不要高光，最大 `3` |

参数之间用逗号或空格分隔都可以，例如 `liquid-glass(3 1.5 0.8)`。

- 圆角跟随 `border-radius`，写 `50%` 就是圆形或胶囊。边缘弯折的宽度按组件大小自动调整，小按钮和大面板都能用。
- 玻璃自带高光边，一般不用再写描边。`background` 写成很淡的半透明色（如 `#10FFFFFF`）或不写，才看得出折射；颜色越深，玻璃越不明显。
- 和毛玻璃一样，透过玻璃看到、被弯折的只有**游戏世界的画面**，先画的 HUD、其他面板、原版界面的暗色底不会透过来。
- 和毛玻璃一样，刚出现的第一帧只有背景色，没进入世界时只画背景色，界面上没有液态玻璃时不做任何计算。
- 每块液态玻璃单独计算一次，比毛玻璃略费性能，同一时刻画得越多、面积越大越明显。

## 文字大小与字体

text、button、input（含提示文字）可以改文字大小和字体：

```yml
- type: text
  text: "注册系统"
  style:
    font-size: 18
    font-family: "lantern:smooth"
    color: "#4FC3F7"
```

| 设置名 | 说明 |
|---|---|
| `font-size` | 文字行高（像素），原版文字是 `9`。写 `18` 就是原版的 2 倍；可以写小数或比 9 小的值 |
| `font-family` | 字体 id，对应资源包里 `assets/<命名空间>/font/<名字>.json`，例如 `lantern:smooth` 对应 `assets/lantern/font/smooth.json`。字体文件怎么放见[自定义字体](../assets/assets-and-icons.md#自定义字体) |

- 原版文字是像素字，`font-size` 写 9 的整数倍（18、27）最清晰；其他值也能用，但像素粗细会不均匀。要平滑的大字请配合 TrueType 字体。
- 文字大小会参与排版：文字宽度、自动换行、flex 压缩、按钮和输入框没写 `height` 时的默认高度（行高 + 11）都按新大小算。
- 字体还没加载完（资源在后台加载时）先用原版字体，加载完自动换上并重新排版；写错的字体 id 会在客户端日志里提示一次，并一直用原版字体。
- 鼠标提示 `tooltip` 不受这两个设置影响。

## 贴到屏幕边缘

把 `position` 写成 `absolute`，再用 `anchor` 选择位置。

```yml
style:
  position: absolute
  anchor: bottom-right
  margin-right: 10
  margin-bottom: 10
  width: 140
  height: 30
```

可选位置：

`top-left`、`top-center`、`top-right`、`center-left`、`center`、`center-right`、`bottom-left`、`bottom-center`、`bottom-right`

## 自动排列

当一个面板里有多个内容时，可以让它们自动横排或竖排，规则和网页的 flex 布局一致：
面板的宽度会传给里面的内容，文字放不下就自动换行，并把后面的内容往下挤；
面板被玩家[拖拽调整大小](components.md#拖拽调整大小-resize)后，里面会立即重新排列。

```yml
style:
  display: flex
  flex-direction: row
  justify-content: center
  align-items: center
  gap: 8
  padding-left: 6
  padding-right: 6
```

面板上的设置：

| 设置名 | 可选值 |
|---|---|
| `flex-direction` | `row` 横排，`column` 竖排（默认） |
| `justify-content` | `start`、`center`、`end`、`space-between`、`space-evenly` |
| `align-items` | `start`、`center`、`end`、`stretch` |
| `flex-wrap` | `wrap`：一行放不下时换到下一行（例如图标格子随面板宽度改变列数） |
| `gap` | 内容之间的间距，换行后行与行之间也用它 |
| `padding`、`padding-left` 等 | 内容离面板边缘的距离 |

里面每个内容上的设置：

| 设置名 | 说明 |
|---|---|
| `flex-grow` | 有剩余空间时按这个比例分给它，默认 `0`（不分）。例如标题写 `flex-grow: 1` 占满按钮以外的宽度 |
| `flex-shrink` | 空间不够时按这个比例压缩它，默认 `1`；写 `0` 不压缩 |
| `margin`、`margin-top` 等 | 自己离外面内容的距离 |

排列规则：

- 没写 `width` 的文字按面板给的宽度自动换行；不想换行时写 `white-space: nowrap`。
- 横排放不下时，内容按 `flex-shrink` 一起变窄，文字随之换行变高。只有文字和自动大小的面板会被压缩，
  写了固定宽度（或百分比）的内容、图片、按钮、输入框、槽位不会被压到比自己小；想让它们也能被压缩，写 `min-width`。
  文字最窄压到最长的一个词（中文按单字）。
- `align-items: stretch` 把没写交叉方向尺寸的内容拉满：竖排时拉满宽度，横排时拉满高度。
- `gap` 单独写不触发自动排列，需要 `display: flex`（或写任一 flex 设置）；flex 子项的 `x`/`y` 不生效，
  要用 `margin-top` / `margin-left` 微调。
- 写了 `position: absolute` 的内容不参与排列，按 `anchor` 贴边，大小按自己的内容算（文字不会随面板换行）。
- `display: none` 的内容不画、点不到，也不占位置；`visible: false` 只是不画，位置还留着。
  `display: none` 的面板本身不按自动排列算，要显示时把它改回 `display: flex`（例如在[界面脚本](scripting.md)里切换）。
- 没有自动排列的面板里，内容按 `x`/`y` 自由摆放，不会随面板大小变化。

## 百分比宽高

`width`、`height`、`min-width` 等都可以写百分比，按所在面板的内容区（去掉 `padding`）计算；
最外层面板按整个屏幕（或容器 overlay 的容器面板）计算。

```yml
- type: div
  style:
    width: 50%
```

- 面板被拖拽调整大小时，里面写百分比的内容按比例跟着变。
- 所在面板的高度是由内容撑开的（没写 `height`）时，百分比高度不生效，按没写处理。

## 裁掉超出部分

和 CSS 的 `overflow: hidden` 一样：组件写了 `overflow: hidden` 后，自己和里面的内容
只在自己的区域内显示，超出的部分被裁掉。适合固定大小的列表框、只露出一部分的贴图、
限定宽度的长文字。

```yml
- type: div
  style:
    x: 20
    y: 20
    width: 100
    height: 40
    overflow: hidden
  children:
    - type: text
      text: "这一行很长，超过 100 宽度的部分不会显示"
    - type: image
      texture: "lantern:textures/ui/banner.png"
      style:
        y: 20
        width: 160
        height: 40
```

- 区域就是组件的 `x`、`y`、`width`、`height`；在[自动排列](#自动排列)里按排好的位置和大小算。
- 没写宽高时按组件的自动大小算：文字是文字宽度，面板和区块是里面内容撑开的大小，
  所以不写宽高不会把内容全部裁掉。
- 可以多层嵌套，内层只会在外层区域和自己区域重叠的部分显示。
- 被裁掉的部分不能点击，鼠标放上去也不会显示 `tooltip`。提示文字本身不会被裁。
- 宽或高为 0 时整个组件不显示。
- `vanilla` 节点不受裁切影响（原版元素由原版自己画）。
- 容器 `overlay` 里的 `slot` 节点移动的是原版槽位，没法只显示一部分：物品格没有完整落在裁切区域里时，
  这个槽位整个藏起来（不显示、点不到）。
- `hotbar-selection` 自己写 `overflow` 无效，但放在写了 `overflow: hidden` 的容器里时会被容器正常裁掉。

## 滚动

和 CSS 一样，`overflow` 写 `auto` 或 `scroll` 的 panel、div 在内容超出自己区域时可以滚动：
鼠标滚轮滚动、按住滚动条拖动，也可以用[界面脚本](scripting.md#滚动)读写滚动位置。
做竖向列表一般这样写：

```yml
- type: div
  id: list
  style:
    width: 160
    height: 120
    display: flex
    gap: 2
    padding: 4
    padding-right: 10      # 给滚动条留出位置
    overflow-y: auto
    scroll-step: 22        # 一行按钮 20 高 + gap 2，滚一格正好一行
    background: "#80000000"
  children:
    - type: button
      text: "第 1 项"
      style:
        width: 100%
    - type: button
      text: "第 2 项"
      style:
        width: 100%
    # ……更多行
```

| 设置名 | 说明 |
|---|---|
| `overflow` | `auto`：内容超出时能滚动并显示滚动条；`scroll`：能滚动，并且一直显示滚动条（内容没超出时滑块占满轨道）；`hidden`：只裁切，不能滚 |
| `overflow-x`、`overflow-y` | 只设横向或竖向，写法同 `overflow`，会覆盖 `overflow` 对这个方向的设置。竖向列表写 `overflow-y: auto` 就够了 |
| `scrollbar-width` | 滚动条粗细（像素），默认 `4`；`thin` 是 `2`；`none` 不画滚动条，但仍然能用滚轮和脚本滚动 |
| `scrollbar-color` | `"滑块颜色 轨道颜色"`，例如 `"#C0FFFFFF #30000000"`；只写一个颜色时只改滑块。默认滑块 `#80FFFFFF`、轨道 `#1AFFFFFF` |
| `scrollbar-radius` | 滚动条圆角，默认是粗细的一半（两头半圆）；写 `0` 是直角 |
| `scroll-step` | 滚轮滚一格移动多少像素，默认 `20`。每行高度固定时写成行高加 `gap`，滚一格正好一行 |

- 只有 panel、div 和选项卡的各部分能滚动（例如选项卡的 `list` 样式块写 `overflow-x: auto`，标签多了可以横向滚动；
  `panel` 样式块写 `overflow-y: auto`，每页内容多了可以竖向滚动）。其他组件写 `auto` 或 `scroll` 只裁切。
- 容器要有确定的高度，内容才会超出：写 `height`；或写 `max-height`（内容少时跟着内容变矮，多了才滚动）；
  或者在定高的[自动排列](#自动排列)里写 `flex-grow: 1` 占满剩下的空间——能滚动的方向上它会被压到放得下为止（同 CSS）。
  高度由内容撑开时永远不会超出，也就不会滚动。
- 滚动条浮在内容上面，贴着容器内侧的右边（横向的贴着下边），不占位置。不想让它挡住内容，就在那一侧多留 `padding`。
  容器开了 [`resize`](components.md#拖拽调整大小-resize) 时，滚动条给右下角的把手让出位置。
- 滚轮：鼠标停在容器上滚动时，先交给脚本的 `wheel` 回调，回调没有 `consume()` 才滚动，滚动有很短的平滑过渡。
  已经滚到头时不拦这次滚动，外层的滚动容器接着滚，没有外层时交给原版界面（例如聊天记录）。
  按住 Shift，或者容器只能横向滚动时，滚轮改为横向滚动。
- 滚动条：按住滑块拖动；点在轨道的空白处，滑块直接跳到那里，然后可以接着拖。鼠标放到滚动条上时滑块会变亮。
- 能用滚轮和滚动条的地方：`gui`、`overlay`（`index` 不小于 0 的）、聊天栏打开时的 `show-in-chat` hud。
  普通 hud 收不到鼠标，只显示滚动条，可以用脚本滚动（例如有新消息时滚到最底）。
- 滚动位置在界面关掉再打开后保留，执行 `/lantern` 重新下发界面后回到最上面。内容变少时自动退回到还能滚到的最远处。
- 横向列表（`flex-direction: row` 加 `overflow-x: auto`）里，内容会先按 `flex-shrink` 被压窄，压不动了才超出；
  不想被压窄就给里面的内容写 `flex-shrink: 0`（同 CSS）。竖向列表里内容本来就不会被压到比自己矮。
- 写了 `position: absolute` 的内容也跟着一起滚动。
- 只写了 `overflow-y` 时，横向超出的部分照样被裁掉，但不能横向滚动；反过来也一样。
- 容器 `overlay` 里的 `slot` 节点会跟着滚动，滚到物品格不完整时整个藏起来。`vanilla` 节点不受裁切，不要放进滚动容器。

## 复用外观

多个按钮或文字长得一样时，可以把样式写成一个有名字的样式，再用 `style-ref` 引用。
样式可以写在两个地方：

- **服务端 `plugins/Lantern/styles/` 目录**：所有界面（`screens/`、`huds/`）都能引用。适合统一全服的按钮、卡片风格；改完执行 `/lantern`，所有引用它的界面一起变。
- **界面文件自己的 `styles`**：只有这个界面能用。

### 全局样式目录

`styles/` 下每个 `.yml` 文件的顶层键就是一个样式名，文件名随意，可以按用途分成多个文件。
首次启动会生成一个 `styles/example.yml` 示例。

```yml
# plugins/Lantern/styles/buttons.yml
button:
  height: 22
  background: "#4a90d9"
  color: "#ffffff"
  border-radius: 4

button-danger:
  background: "#d9534f"
```

任意界面里直接引用：

```yml
root:
  type: panel
  children:
    - type: button
      text: "确认"
      style-ref: button
      style:
        x: 20
        y: 80
        width: 90
      action: "close"
```

### 界面自己的样式

只在一个界面里用的样式写在界面顶部的 `styles` 里，写法相同：

```yml
styles:
  blue-button:
    width: 90
    height: 22
    background: "#4a90d9"
    color: "#ffffff"

root:
  type: panel
  children:
    - type: button
      text: "确认"
      style-ref: blue-button
```

### 同时引用多个样式

`style-ref` 可以写成列表，或用空格分隔多个名字，和网页里一个元素写多个 class 一样：

```yml
- type: button
  text: "删除"
  style-ref: [button, button-danger]   # 也可以写 "button button-danger"
```

### 叠加顺序

同一个设置出现在多处时，按下面的顺序叠加，后面的覆盖前面的：

1. `styles/` 目录里的样式。不同文件里有同名样式时按文件名顺序合并，加载时会在控制台提示。
2. 界面自己的 `styles` 里的同名样式：只覆盖它写了的设置，其他设置仍用全局的。
3. `style-ref` 里的多个名字，从左到右。
4. 节点自己的 `style`。

例如全局 `button` 写了 `height: 22` 和 `background: "#4a90d9"`，某个界面的 `styles` 里也定义了
`button`，只写了 `background: "#2e7d32"`。这个界面里的按钮就是绿色背景，高度仍是 22。

- 样式名不能含空格（空格用来分隔多个名字）。
- 引用了本界面 `styles` 和 `styles/` 目录里都没有的名字时，加载界面时控制台会提示，这个名字不生效。

### 样式块

[选项卡](tabs.md#外观)的各部分写在样式里的嵌套块中：`list`、`header`、`indicator`、`panel`，
`header` 里再分 `hover`、`selected`、`disabled` 三种状态。一个样式名就能装下整套选项卡外观：

```yml
# plugins/Lantern/styles/tabs.yml
gold-tabs:
  list: { background: "#80000000" }
  header:
    color: "#909090"
    selected: { color: "#ffd75e" }
  indicator: { background: "#40ffd75e" }
```

叠加时样式块也是逐项合并：上面的 `gold-tabs` 之后再叠一个只写了 `header: { color: "#ffffff" }` 的样式，
`selected` 里的金色仍然保留。只有这几个名字能写成块，其他设置写成 `{ ... }` 会在加载时提示并忽略。

## 变量文字

安装 PlaceholderAPI 后，可以在文字里写变量。先在界面顶部声明要用哪些变量：

```yml
id: status_hud
screen-type: hud
placeholders:
  - "%player_name%"
  - "%player_health%"
update-interval: 1000

root:
  type: panel
  children:
    - type: text
      text: "%player_name% 当前体力 %player_health%"
      style:
        x: 8
        y: 8
        color: "#ffffff"
```

- `text`、`button` 的文字和任何组件的 `tooltip` 都可以写变量；用到的变量都要列进 `placeholders`，没列的原样显示。
- `update-interval` 是变量刷新间隔（毫秒），不填时 2000。
- 如果没有安装 PlaceholderAPI，变量文字不会自动变成真实数值。
- 血量、饥饿等客户端本地状态不用 PlaceholderAPI，直接写[实时数值](status-widgets.md#实时数值)（`{health}` 等）。
