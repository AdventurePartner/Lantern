# 选项卡 `tabs`

一排标签头加上每个标签对应的面板，同一时间只显示选中的那个面板。点标签头切换，选中块会滑到新的标签头下面。
gui、overlay、hud 里都能用。

## 基本写法

```yml
- type: tabs
  id: menu
  selected: bag                 # 默认选中哪个，不写就选第一个没禁用的
  children:                     # 只能放 tab
    - type: tab
      id: bag
      title: "背包"
      children:                 # 这个 tab 的面板内容
        - type: text
          text: "背包里的东西"
    - type: tab
      id: quest
      title: "任务"
      children:
        - type: text
          text: "当前任务"
```

- `tabs` 里只能放 `tab`，写了别的节点会被忽略，加载时控制台会提示。
- `tab` 自己就是面板：它的 `children` 是面板内容，它的 `style` 作用于面板（`padding`、`gap`、`background` 等）。
- `tab` 的 `id` 就是选中时用的名字。没写 `id` 时用它在 tabs 里的序号（从 0 数）。
- 重新打开同一个界面时保留上次选中的标签；`/lantern` 重载或重新进服后回到 `selected`。

## 标签头

只写文字时用 `title`（可以带 `§` 颜色码，也可以写成列表变成多行）。`title` 和 `header` 都没写时，标签头显示 `id`。

想放图标、角标等任意内容时写 `header`，写法和 `children` 一样：

```yml
- type: tab
  id: bag
  header:
    - type: image
      texture: "minecraft:textures/item/book.png"
      style: { width: 10, height: 10 }
    - type: text
      text: "背包"
  children: [ ... ]
```

标签头默认横排、居中，内容之间隔 3 像素。标签头里**没写 `color` 的文字**跟着标签头当前的颜色走（选中、悬停、禁用时变色，见下）；写了 `color` 的文字保持自己的颜色。

## 禁用

```yml
- type: tab
  id: shop
  title: "商店"
  disabled: true
```

禁用的标签头变灰，点击和方向键都会跳过它。脚本里可以随时改 `disabled`。

## 外观

tabs 由四部分组成，每部分的样式写在 tabs 的 `style`（或它引用的样式）里对应的**样式块**中：

| 样式块 | 作用于 | 默认 |
|---|---|---|
| （顶层） | tabs 整体：标签栏和面板怎么排 | 竖排，间隔 4 |
| `list` | 标签栏 | 半透明黑底、圆角 6、内边距 2、标签之间隔 2 |
| `header` | 每个标签头 | 上下内边距 3、左右 8，文字 `#A0A0A0` |
| `indicator` | 选中指示器（垫在选中的标签头下面） | `#33FFFFFF` 圆角 4，切换时滑动 200 毫秒 |
| `panel` | 每个面板 | 竖排，间隔 4 |

`header` 块里还可以写三种状态，状态成立时叠在标签头样式上：

| 状态块 | 什么时候 |
|---|---|
| `hover` | 鼠标停在标签头上（没选中、没禁用时） |
| `selected` | 选中 |
| `disabled` | 禁用 |

```yml
- type: tabs
  style:
    gap: 6
    list:
      background: "#80000000"
      border-radius: 8
    header:
      color: "#909090"
      hover: { color: "#ffffff" }
      selected: { color: "#ffd75e" }
      disabled: { color: "#404040" }
    indicator:
      background: "#40ffd75e"
      border-radius: 6
  children: [ ... ]
```

样式块里的写法和普通样式相同，`background`、圆角、描边、毛玻璃都能用。只改某一个标签头时，在那个 `tab` 的 `style` 里写 `header` 块：

```yml
- type: tab
  id: vip
  title: "VIP"
  style:
    header:
      color: "#ffd75e"
```

> 内边距的简写 `padding: 4` 会覆盖默认的上下左右内边距；只想改一边时写 `padding-left` 这类分项。

标签很多时，在 `list` 块写 `overflow-x: auto`，标签栏放不下就能横向滚动（滚轮也能横滚），同时在 `header` 块写
`flex-shrink: 0`，免得标签头先被压窄。每页内容很多时，在 `panel` 块写 `overflow-y: auto` 和 `max-height`（或 `height`），
内容超出就能竖向滚动。见[滚动](styling.md#滚动)。

### 指示器的位置

指示器默认和选中的标签头一样大。`width`、`height` 可以写像素或百分比（按标签头算），`anchor` 和 `margin-*` 决定它在标签头里的位置，所以下划线、竖线都只是换个写法：

```yml
indicator:
  height: 2               # 2 像素高
  anchor: bottom-left     # 贴在标签头底边
  background: "#4a90d9"
  border-radius: 0
```

`transition` 是切换时滑动的时长：`200ms`、`0.2s` 或毫秒数，写 `none` 或 `0` 直接跳过去。

### 现成的外观

[全局样式目录](styling.md#全局样式目录)的 `styles/example.yml` 里带了三套，tabs 节点上 `style-ref` 引用即可：

| 样式名 | 样子 |
|---|---|
| `tabs-primary` | 填充块（不引用任何样式时就是这样） |
| `tabs-secondary` | 透明标签栏，选中的标签头下面一条下划线 |
| `tabs-vertical` | 竖排侧边栏，叠在 `tabs-secondary` 后面用：`style-ref: [tabs-secondary, tabs-vertical]` |

改 `styles/` 里这几个样式，所有引用它的选项卡一起变。

## 竖排

tabs 顶层写 `flex-direction: row`，标签栏就竖在左边，面板在右边：

```yml
- type: tabs
  style:
    flex-direction: row
    gap: 8
    header:
      justify-content: start      # 标签头文字靠左
    indicator:
      width: 2                    # 左侧竖线
      height: "100%"
  children: [ ... ]
```

## 键盘

gui 界面里（没有输入框在输入时）可以用键盘切换：

| 按键 | 作用 |
|---|---|
| `←` / `→` | 上一个 / 下一个（标签栏竖排时用 `↑` / `↓`） |
| `Home` / `End` | 第一个 / 最后一个 |

禁用的标签会跳过，到头后从另一头继续。界面里有多个 tabs 时，按键作用于最近一次点过的那个，还没点过时作用于第一个。
脚本的 `keydown` 和按钮的 `key` 先处理，它们用掉的键不会再切换标签。

## 脚本

```js
const menu = ui.find('menu');

menu.on('change', (id) => {          // 玩家点标签头或用方向键切换时
  server.send('tab', { id: id });
});

menu.selected = 'quest';             // 脚本切换，不触发 change
ui.find('shop').disabled = false;    // 解除禁用
```

| 属性 | 组件 | 说明 |
|---|---|---|
| `selected` | tabs | 选中的 tab 的 `id`，可写 |
| `selected` | tab | 是否选中（只读） |
| `disabled` | tab | 是否禁用，可写 |
| `header` | tab | 标签头，可以 `find`、`append`、改样式 |
| `children` | tabs | 所有 tab（不含标签栏） |

- `change` 只在玩家操作时触发，脚本写 `selected` 不触发。
- 在标签头上挂 `click` 回调并 `e.consume()`，可以拦下这次切换。
- 增删标签：`ui.create({ type: 'tab', id: 'new', title: '新标签', children: [...] })` 后用 `menu.append(tab)` 或 `menu.insert(位置, tab)`（位置按 tab 数）。`tab.remove()` 连同标签头一起删，删的是选中的那个时改选旁边的。
- tabs 里只能放 tab，tab 也只能放进 tabs；标签栏、指示器、标签头不能删也不能挪。
