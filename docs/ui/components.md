# 基础组件

节点都写在 `root`（或任意容器的 `children`）里，`type` 决定是什么组件。位置、大小、颜色等统一写在 `style` 里，见[样式写法](styling.md)。

## 面板 `panel`

用来装其它内容，也可以显示背景色。内容多了想滚动时写 `overflow-y: auto`，见[滚动](styling.md#滚动)。

```yml
- type: panel
  style:
    x: 10
    y: 10
    width: 200
    height: 80
    background: "#80000000"
  children:
    - type: text
      text: "面板里的文字"
      style:
        x: 8
        y: 8
```

## 区块 `div`

不画任何东西的空容器，只用来圈出一块区域，类似网页里的 `div`。可以用它占住一块空白、
在[自动排列](styling.md#自动排列)里当间隔，或者把一组内容包起来统一摆放、统一[裁掉超出部分](styling.md#裁掉超出部分)，
也可以做成内容多了能[滚动](styling.md#滚动)的列表。用法和 `panel` 完全一样，写了 `background` 也会画背景。

在一行里用固定宽度的 div 隔开两组内容：

```yml
- type: div
  style:
    display: flex
    flex-direction: row
    align-items: center
  children:
    - type: text
      text: "左边"
    - type: div
      style:
        width: 40
        height: 1
    - type: text
      text: "右边"
```

把一组内容包起来，整体挪位置时只改外层的 `x`、`y`：

```yml
- type: div
  style:
    x: 20
    y: 40
    width: 120
    height: 60
  children:
    - type: image
      texture: "lantern:textures/ui/icon.png"
    - type: text
      text: "说明"
      style:
        x: 20
        y: 4
```

## 文字 `text`

显示一段文字，可直接写变量插件文字。

```yml
- type: text
  text: "玩家：%player_name%"
  tooltip: "鼠标放上来时显示"
  style:
    x: 8
    y: 8
    color: "#ffffff"
```

文字里可以写[实时数值](status-widgets.md#实时数值)（如 `{health}`），由客户端每帧取值。

### 多行文字

用 `|` 或列表写多行，每行之间自动换行：

```yml
- type: text
  text: |-
    第一行
    第二行
  style:
    x: 8
    y: 8

- type: text
  text:
    - "§e标题"
    - "说明文字"
  style:
    x: 8
    y: 40
```

- 写了 `width` 时，超过宽度的部分会自动折到下一行。
- 放在[自动排列](styling.md#自动排列)的面板里时，没写 `width` 也会按面板给的宽度折行，后面的内容随之往下挤；
  面板被拖窄时折得更多。
- 不想折行就在 `style` 里写 `white-space: nowrap`。
- 没写 `height` 时，高度按行数自动撑开，背景也会跟着变高。
- `§` 颜色只对当前行有效，换行后要重新写；同一行因为太长被折开时，后半段颜色不变。

## 按钮 `button`

玩家点击后执行一个动作。

```yml
- type: button
  text: "打开菜单"
  action: "open:main_menu"
  style:
    x: 20
    y: 40
    width: 90
    height: 22
    background: "#4a90d9"
    color: "#ffffff"
```

按钮动作：

| 写法 | 效果 |
|---|---|
| `close` | 关闭当前弹出界面 |
| `command:spawn` | 让玩家执行 `spawn` 指令，前面不用写 `/` |
| `open:main_menu` | 打开另一个弹出界面 |
| `script:buy` | 调用本界面[脚本](scripting.md)里的 `buy` 函数，参数是这个按钮 |

界面脚本给按钮挂了点击处理（`on('click', ...)`）时，处理先执行；处理里调用了 `e.consume()` 就不再执行 `action`。

按钮文字也可以用 `|` 或列表写成多行，多行文字在按钮里上下、左右居中。按钮不会按宽度自动折行，记得把 `height` 调够。

`action` 只有按钮会执行。写在图片、文字、面板等其它节点上不会生效，服务端加载时会在后台打一条警告。

### 键盘快捷键 `key`

在弹出界面（`screen-type: gui`）里，按钮写了 `key` 后，按这个键就等于点一下按钮（先跑脚本的点击处理，再执行 `action`）：

```yml
- type: button
  text: "确定"
  key: "1"
  action: "script:submit"
```

- 写法同 [keys.yml](../interaction/keys.md)：`1`、`a`、`f5`、`enter`、`esc`、`space`，组合键用 `+`（如 `ctrl+s`）。
- 有输入框正在输入时快捷键不生效，按键照常打进输入框；点一下输入框以外的地方就恢复。
- 按住不放只触发一次。隐藏的按钮（自己或外层 `visible: false` / `display: none`）不触发。
- 写 `key: esc` 的按钮会接管 ESC，按 ESC 执行这个按钮而不是关闭界面。
- 同一个键对应多个按钮时触发写在前面的那个；同时写了 `s` 和 `ctrl+s` 时，按 Ctrl+S 只触发后者。
- 只在 gui 里生效；`key` 写在按钮以外的节点上不会生效，服务端加载时会提示。

### 胶囊按钮、带图标的按钮

按钮里不能再放别的组件。想做「左边一个红色圆圈数字、右边文字」这种按钮，用一个圆角 `div` 画外观，
最后放一个透明按钮盖在上面负责点击（后写的在上层，先接到点击）：

```yml
- type: div
  style:
    display: flex
    flex-direction: row
    align-items: center
    gap: 8
    padding-left: 10
    width: 140
    height: 26
    background: "#99202428"
    border-radius: 999
    border-color: "#80FFFFFF"
  children:
    - type: div
      style:
        display: flex
        justify-content: center
        align-items: center
        width: 14
        height: 14
        background: "#E53935"
        border-radius: 999
      children:
        - type: text
          text: "2"
    - type: text
      text: "取消"
    - type: button
      text: ""
      key: "2"
      action: "close"
      style:
        position: absolute
        anchor: top-left
        width: 100%
        height: 100%
        background: none
```

### 贴图按钮

想点一张图片，就把它做成按钮：`text` 留空，图片写进 `background`：

```yml
- type: button
  text: ""
  action: "script:teleport"
  style:
    x: 80
    y: 38
    width: 48
    height: 51
    background: "url(lantern:textures/ui/gui/chuansong.png)"
```

## 图片 `image`

显示资源包里的图片，也可以填写网址图片。

```yml
- type: image
  texture: "lantern:textures/example/logo.png"
  style:
    x: 8
    y: 8
    width: 32
    height: 32
```

网址示例：

```yml
texture: "https://example.com/icon.png"
```

本地和网址图片都可以用 gif，会播放动画，注意事项见[动图 gif](styling.md#动图-gif)。

图片只负责显示，不执行 `action`。要让图片能点，用上面的[贴图按钮](#贴图按钮)，或者在[界面脚本](scripting.md#组件事件)里给它写 `id` 再 `on('click', ...)`。

## 输入框 `input`

适合放在弹出界面里。玩家点进去后可以输入文字，按回车会执行 `on-change`（写法同按钮的 `action`，
`script:函数名` 时参数是这个输入框）。界面脚本还能监听每次输入（`input`）和回车（`submit`），见[界面脚本](scripting.md#组件事件)。

```yml
- type: input
  value: ""
  placeholder: "输入名字"
  max-length: 16
  on-change: "command:say 已提交"
  style:
    x: 20
    y: 40
    width: 140
    height: 20
    background: "#1a1a1a"
    color: "#ffffff"
    placeholder-color: "#888888"
    border-color: "#555555"
```

### 密码框 `password`

写 `password: true` 后输入的内容显示成 `*`，脚本和 `on-change` 拿到的仍是真实内容。
界面脚本可以随时切换（例如做「显示 / 隐藏」按钮）：

```yml
- type: input
  id: pwd
  password: true
  placeholder: "点击这里输入密码"
- type: button
  id: toggle
  text: "显示"
```

```js
ui.find('toggle').on('click', e => {
  const pwd = ui.find('pwd');
  pwd.password = !pwd.password;
  e.target.text = pwd.password ? '显示' : '隐藏';
  pwd.focus(); // 点按钮会让输入框失去焦点，切换后放回去
  e.consume();
});
```

把密码发给服务端请用脚本 `server.send`（见[界面脚本](scripting.md#与服务端通信)），不要拼进 `command:`：
服务端会把玩家执行的指令记进日志，密码会被写进日志文件。

只想要输入框下面一条横线：`border-width: 0`、`background: none`，再在输入框下面放一个 `height: 1` 的 `div`。

## 鼠标提示 `tooltip`

任何组件都可以写 `tooltip`，鼠标停在组件上时显示提示框。`tooltip` 和 `type` 写在同一层，不要写进 `style`。

```yml
- type: image
  texture: "lantern:textures/ui/coin.png"
  tooltip:
    - "§6金币"
    - ""
    - "§7用于在商店购买物品"
  style:
    x: 8
    y: 8
```

- 可以写一行，也可以用 `|` 或列表写多行；提示框不会自动折行，每行写多长就显示多长。
- 没写 `width`、`height` 的组件按显示出来的大小判断鼠标是否放在上面（文字按文字大小、图片 16×16、按钮 80×20、格子 18×18）。
- 只在弹出界面（gui）和贴在原版界面上的 overlay 里显示。HUD 不显示提示（包括聊天栏打开时的 `show-in-chat` HUD）；`index` 为负数的 overlay 是背景层，不参与鼠标，也不会显示。
- 弹出界面里，鼠标停在有物品的 `slot` 上时显示物品自己的提示。
- 组件互相重叠时，优先显示画在最上面那个组件的提示；它没写 `tooltip` 时，依次看它下面的组件和外层容器。
- `visible: false` 的组件和它里面的内容都不会显示提示。
- 提示文字里可以写界面 `placeholders` 里声明的变量（如 `%player_name%`），按 `update-interval` 刷新，见[变量文字](styling.md#变量文字)；`{health}` 这类[实时数值](status-widgets.md#实时数值)不会被替换。

## 拖拽调整大小 `resize`

和网页的 `resize` 一样：组件的 `style` 写了 `resize` 后，右下角出现一个斜纹把手，玩家按住拖动就能改它的大小。
配合[自动排列](styling.md#自动排列)，里面的内容会立即重新排：变窄时文字换行、后面的内容被挤下去，
写了[百分比](styling.md#百分比宽高)的内容按比例变化。

```yml
root:
  type: div
  style:
    position: absolute
    anchor: center
    width: 200
    display: flex
    gap: 4
    padding: 6
    background: "#C0000000"
    resize: both
    min-width: 80
    max-width: 400
  children:
    - type: text
      text: "一段很长的说明文字，面板变窄时会自动换行，把下面的内容挤下去。"
    - type: text
      text: "§7第二段"
```

| 取值 | 效果 |
|---|---|
| `none`（默认） | 不能拖 |
| `both` | 宽高都能拖 |
| `horizontal` | 只能拖宽度，高度仍按内容自动撑开（文字换行后自动变高） |
| `vertical` | 只能拖高度 |

- 能拖的地方：弹出界面（gui）、贴在原版界面上的 overlay，以及写了 [`show-in-chat: true`](screens.md#常驻提示-hud) 的 HUD（聊天栏打开时）。
  其它 HUD 不接收鼠标，把手也不显示。
- 大小受 `min-width`、`max-width`、`min-height`、`max-height` 限制，最小 12，最大不超过屏幕。
- 想让里面的内容随大小重新排列，被拖的面板要用[自动排列](styling.md#自动排列)；自由摆放（只写 `x`/`y`）的内容位置不会变。
- 居中摆放的面板拖动时向两边一起变大，把手始终跟着鼠标。贴右边或底边（`anchor` 是 `*-right`、`bottom-*`）的面板，
  右下角不随大小移动，把手不会跟手，这类面板建议改为居中或贴左上。
- `resize-handle-color` 改把手颜色（默认半透明白色，鼠标放上去或拖动时变成不透明）；写成全透明（如 `"#00000000"`）
  可以隐藏把手，自己用图片画一个，把手的位置固定是右下角 6×6。
- 拖出来的大小在关闭再打开同一个界面后仍然保留，服务端重新下发界面（`/lantern` 重载、重新进服）后恢复配置里的大小。

## 其它节点

| 类型 | 说明 | 文档 |
|---|---|---|
| `tabs`、`tab` | 选项卡：一排标签头，只显示选中的面板，可禁用、可键盘切换 | [选项卡](tabs.md) |
| `slot` | 映射玩家背包格子；gui 里可交互、overlay 里移动原版槽位、HUD 里镜像显示 | [背包格子与快捷栏](slots.md) |
| `hotbar-selection` | 自动跟随选中快捷栏格的选中框 | [背包格子与快捷栏](slots.md#快捷栏选中框-hotbar-selection) |
| `vanilla` | 把原版 HUD 元素摆到节点位置 | [覆盖原版 HUD](vanilla-hud.md#摆放原版元素-type-vanilla) |
| `icon-bar` | 心 / 鸡腿式图标行 | [状态控件](status-widgets.md#图标条-icon-bar) |
| `progress-bar` | 按比例裁切的进度条 | [状态控件](status-widgets.md#进度条-progress-bar) |
| `entity` | 纸娃娃：画玩家自己、准星目标或指定 UUID 的生物，可跟随鼠标或拖动旋转 | [纸娃娃](entity.md) |
