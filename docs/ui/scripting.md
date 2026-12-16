# 界面脚本

界面文件可以带一段 JavaScript 脚本，用来做 YAML 写不出来的交互：按条件改文字和颜色、动态生成列表、和服务端插件来回传数据。选项卡本身不用脚本，直接用 [`tabs`](tabs.md)。

脚本随界面一起下发，在玩家客户端上运行。进服、`/lantern reload` 时整个界面重建，脚本也重新执行一遍，之前的状态（变量、定时器、动态添加的组件）都会清空。

完整示例见插件目录里的 `screens/script_demo.yml.example` 和 `scripts/script_demo.js`。

## 写在哪里

在界面文件里加 `script`：

```yml
id: shop
screen-type: gui
script: shop.js        # plugins/Lantern/scripts/shop.js
root:
  ...
```

| 写法 | 效果 |
|---|---|
| `script: shop.js` | 读 `plugins/Lantern/scripts/` 里的文件，可以带子目录，如 `shop/main.js` |
| `script: \|` 加多行代码 | 直接写在界面文件里，适合几行的小脚本 |
| `script:` 加列表 | 按顺序执行，共用同一组变量，适合把公共函数放在前面 |

```yml
script:
  - lib/common.js
  - shop.js
  - |
    console.log('shop 加载完了')
```

每个界面的脚本互相独立：在 A 界面里定义的变量和函数，B 界面看不到。

## 第一个脚本

```yml
id: counter
screen-type: gui
script: counter.js
root:
  type: div
  style: { display: flex, justify-content: center, align-items: center }
  children:
    - type: div
      style: { display: flex, gap: 4, padding: 8, background: "#E0101018" }
      children:
        - { type: text, id: label, text: "点了 0 次" }
        - { type: button, id: plus, text: "+1", style: { width: 40, height: 14 } }
```

```js
// scripts/counter.js
let count = 0;
const label = ui.find('label');

ui.find('plus').on('click', () => {
  count++;
  label.text = `点了 ${count} 次`;
});
```

组件要写 `id` 才能被脚本找到。

## 查找和修改组件

`ui.find('id')` 返回本界面里第一个 `id` 相同的组件，找不到时是 `null`。同一个组件每次拿到的都是同一个对象，可以用 `===` 比较，也可以在上面存自己的数据（如 `row.itemId = 3`）。

| 属性 | 说明 |
|---|---|
| `id`、`type` | 节点的 `id` 和类型（只读） |
| `text` | 文字和按钮的文字 |
| `tooltip` | 鼠标提示 |
| `texture` | 图片的贴图 |
| `value`、`placeholder` | 输入框的内容和提示文字 |
| `password` | 输入框是否显示成 `*`（`true` / `false`），见[密码框](components.md#密码框-password) |
| `key` | 按钮的[键盘快捷键](components.md#键盘快捷键-key)，写法同 YAML；写 `''` 或 `null` 取消 |
| `action` | 按钮的 `action`，输入框的 `on-change` |
| `visible` | `false` 隐藏，仍占位置 |
| `display` | `'none'` 隐藏且不占位置，`'flex'` 自动排列，`''` 删掉这项 |
| `width`、`height` | 读：当前实际大小；写：固定成这个大小（优先于样式），写 `null` 恢复按样式 |
| `rect` | 在屏幕上的区域 `{x, y, width, height}`（只读） |
| `scrollTop`、`scrollLeft` | panel / div 的滚动位置（像素），可写，见[滚动](#滚动) |
| `scrollHeight`、`scrollWidth`、`clientHeight`、`clientWidth` | panel / div 内容的总高宽、自身的高宽（只读），见[滚动](#滚动) |
| `style` | 样式，见下 |
| `parent`、`children` | 父组件和子组件列表（只读） |
| `hovered`、`focused` | 鼠标是否停在上面、输入框是否正在输入（只读） |
| `selected` | tabs：选中的 tab 的 `id`，可写；tab：是否选中（只读）。见[选项卡](tabs.md#脚本) |
| `disabled`、`header` | tab 是否禁用（可写）、tab 的标签头 |
| `entity`、`rotate`、`yaw`、`pitch`、`scale`、`present` | 纸娃娃画谁、朝向、角度、放大倍数（可写）与有没有能画的生物（只读），见[纸娃娃](entity.md#脚本) |

样式按名字读写，`font-size` 和 `fontSize` 两种写法都行：

```js
const box = ui.find('box');
box.style.background = '#80ff0000';
box.style['flex-direction'] = 'row';
box.style.set('padding', 6);
box.style.remove('width');                 // 回到默认
box.style = { color: '#ffffff', gap: 2 };  // 一次写多个
```

改了文字、样式、大小后，排列在本次脚本执行完时统一重算，后面的内容会跟着挪动。

## 组件事件

```js
ui.find('buy').on('click', (e) => {
  e.consume();          // 不再执行按钮的 action
});
```

事件分两种：所有组件都有的**基础事件**，和只有某种组件才有的**扩展事件**。对组件挂它没有的事件会报错，报错里列出这个组件能用的事件。

**基础事件**（所有组件）：

| 事件 | 什么时候 | 回调参数 |
|---|---|---|
| `click` | 鼠标按下（左、中、右键都算，按下就触发，不等松开） | 鼠标事件 |
| `dblclick` | 250 毫秒内在同一个组件上按两次同一个键，跟在第二次 `click` 后面 | 鼠标事件 |
| `pointerdown` | 鼠标按下（先于 `click`） | 鼠标事件 |
| `pointerdrag` | 按住拖动，每帧一次 | 鼠标事件，带 `dx`、`dy` |
| `pointerup` | 松开 | 鼠标事件 |
| `enter`、`leave` | 鼠标移入、移出 | 鼠标事件 |
| `move` | 鼠标停在组件上移动，每帧最多一次 | 鼠标事件 |
| `wheel` | 鼠标停在组件上滚动滚轮 | 鼠标事件，带 `scrollX`、`scrollY` |

**扩展事件**：

| 组件 | 事件 | 什么时候 | 回调参数 |
|---|---|---|---|
| input | `input` | 每次输入或删除字符 | 新的内容 |
| input | `submit` | 按回车（失去焦点之后、执行 `on-change` 之前） | 内容 |
| input | `focus`、`blur` | 获得、失去焦点（点击、`focus()` / `blur()`、ESC、回车、界面关闭） | 无 |
| input | `keydown` | 正在输入时按键，按住会重复触发 | 键盘事件，见[界面事件](#界面事件) |
| tabs | `change` | 被玩家切换（点标签头、方向键；脚本写 `selected` 不触发） | 新选中的 tab 的 `id` |
| panel、div、tabs、tab | `scroll` | 被玩家滚动（滚轮、拖滚动条；脚本写 `scrollTop` 不触发），见[滚动](#滚动) | 无 |

鼠标事件有：

| 字段 | 说明 |
|---|---|
| `x`、`y` | 相对**挂着回调的组件**左上角的位置 |
| `button` | 0 左键，1 右键，2 中键 |
| `dx`、`dy` | `pointerdrag` 距上一次的移动距离 |
| `scrollX`、`scrollY` | `wheel` 的滚动量，向上（向左）为正，滚一格是 1 |
| `target` | 鼠标真正点中的组件（最里层的那个） |
| `currentTarget` | 挂着回调的组件，同回调里的 `this` |
| `consume()` | 拦下这次事件，见下 |

`click`、`dblclick`、`wheel` 会从鼠标点中的最里层组件往外传：先交给它，没被 `consume()` 就交给下面重叠的组件，再交给父组件，直到有回调调用 `e.consume()`。所以可以只在列表容器上挂一个回调，用 `e.target` 区分点的是哪一行：

```js
ui.find('list').on('click', (e) => {
  console.log('点了', e.target.id);
});
```

`enter`、`leave`、`move` 不往外传，鼠标下的每个组件（连同它的父组件）各自收到。

调用 `e.consume()` 后：

- `click`：不再往外传，按钮不再执行 `action`，原版界面不再处理这次点击。
- `wheel`：不再往外传，[滚动容器](styling.md#滚动)不再滚动，原版也不再滚动（聊天记录、创造模式物品栏等）。
- 输入框的 `keydown`：不做默认处理（打字以外的退格、方向键、ESC 失焦、回车提交都不执行），可以自己处理 ↑↓、Tab 之类的键。

其它说明：

- 想收到 `pointerdrag` / `pointerup`，要在 `pointerdown` 里调用 `e.consume()`，之后即使鼠标移出组件也会一直收到。
- 没打开任何界面时的 hud 只收到 `click`（左键）、`enter`、`leave`、`move`；聊天栏里的 `show-in-chat` hud、gui 和 overlay 收得到全部事件。负 `index` 的背景层 overlay 收不到点击和滚轮。
- `on` 可以对同一个事件挂多个回调；`off('click', 回调)` 取消一个，`off('click')` 全部取消。
- 回调里的 `this` 是这个组件。

也可以不写 `on`，直接在 YAML 里让按钮调用脚本函数：

```yml
- type: button
  text: "购买"
  action: "script:buy"
```

```js
function buy(button) {
  server.send('buy', { item: button.id });
}
```

## 界面事件

```js
ui.on('open', () => { ... });
```

| 事件 | gui | overlay | hud |
|---|---|---|---|
| `open` | 界面打开时 | 它贴着的原版界面打开时 | 不触发 |
| `close` | 界面关闭时 | 原版界面关闭时 | 不触发 |
| `tick` | 打开期间每 tick（1 秒 20 次） | 打开期间每 tick | 一直每 tick |
| `placeholders` | 界面的变量刷新后 | 同左 | 同左 |
| `keydown` | 按下键盘（没有输入框在输入时） | 不触发 | 不触发 |
| `keyup` | 松开键盘（只发给按下时触发过 `keydown` 的键） | 不触发 | 不触发 |

`ui.isOpen` 表示界面现在是否打开。

`keydown` / `keyup` 的回调参数（键盘事件）有 `key`（键名，写法同按钮的 `key`：`'1'`、`'a'`、`'f5'`、`'enter'`、`'esc'`、`'up'`……，认不出的键是空串）、
`code`（GLFW 键码）、`shift`、`ctrl`、`alt` 和 `consume()`。界面的 `keydown` 按住不放只触发一次。
调用 `e.consume()` 后，这次按键不再触发按钮快捷键，也不交给原版处理（例如 ESC 不会关闭界面）：

```js
ui.on('keydown', e => {
  if (e.key === 'esc') {
    ui.find('confirm_leave').display = 'flex'; // 先问一句再走
    e.consume();
  }
});
```

## 增删组件

`ui.create` 新建组件，写法和 YAML 节点一样（`style-ref` 能用本界面的 `styles` 和 `styles/` 目录里的全局样式，多个名字写成数组或空格分隔），建好后用 `append` 放进某个 `panel` / `div`：

```js
const list = ui.find('list');
const row = ui.create({
  type: 'div',
  style: { display: 'flex', 'flex-direction': 'row', gap: 4 },
  children: [
    { type: 'text', text: '钻石剑', style: { 'flex-grow': 1 } },
    { type: 'button', text: '删除', style: { width: 30, height: 12 } }
  ]
});
row.children[1].on('click', () => row.remove());
list.append(row);
```

| 方法 | 说明 |
|---|---|
| `parent.append(组件)` | 放到最后；组件原来在别处时会被移过来 |
| `parent.insert(位置, 组件)` | 放到第几个（从 0 数） |
| `组件.remove()` | 从界面上删掉 |
| `parent.clear()` | 删掉全部子组件 |
| `组件.find('id')` | 在它里面找组件 |
| `组件.click()` | 模拟点一下：触发它的 `click` 回调和按钮的 `action`，不会点到槽位（点槽位用 `ui.clickSlot`） |
| `输入框.focus()`、`blur()` | 让输入框开始、结束输入 |
| `组件.scrollIntoView()` | 滚动外面的滚动容器，让这个组件完整露出来，见[滚动](#滚动) |

动态添加的 `vanilla` 节点不会摆放原版 HUD 元素，这类节点请写在 YAML 里。

tabs 里只能 `append` / `insert` tab（位置按 tab 数），标签头会跟着一起建好；`tab.remove()` 连同标签头一起删。见[选项卡](tabs.md#脚本)。

## 滚动

写了 `overflow: auto` / `scroll` 的 panel、div 是滚动容器（写法见[样式写法 · 滚动](styling.md#滚动)），脚本可以读写它的滚动位置：

| 属性 | 说明 |
|---|---|
| `scrollTop`、`scrollLeft` | 竖向、横向滚动了多少像素。写入时立即跳过去，超出范围的值按最远处算，所以写个很大的数就是滚到底 |
| `scrollHeight`、`scrollWidth` | 内容的总高度、总宽度（含 `padding`）；不能滚动的容器就是自身大小 |
| `clientHeight`、`clientWidth` | 容器自身的高度、宽度 |

最多能滚到 `scrollHeight - clientHeight`。玩家滚动时触发容器的 `scroll` 事件，脚本自己写 `scrollTop` 不触发。

```js
const list = ui.find('list');

// 新消息加到最后并滚到底
function addLine(text) {
  list.append(ui.create({ type: 'text', text }));
  list.scrollTop = list.scrollHeight;
}

// 快滚到底时向服务端要下一页
list.on('scroll', () => {
  if (list.scrollTop + list.clientHeight >= list.scrollHeight - 20) server.send('more', {});
});

// 选中某一行后让它露出来
ui.find('row_42').scrollIntoView();
```

- 在同一段脚本里先增删组件、改文字或样式，再读 `scrollHeight`、`width`、`rect` 这些和大小位置有关的属性，读到的是改完之后的值。
- `scrollTop` 读到的是滚动的目标位置：滚轮滚动的平滑过渡还没走完时，读到的已经是终点。
- `scrollIntoView()` 从最近的一层滚动容器往外逐层滚：已经完整露出的不动，在上面就滚到它贴着顶，在下面就滚到它贴着底。
- 想自己处理滚轮（例如滚轮切换数值）就在 `wheel` 回调里 `e.consume()`，容器不会再滚。

## 点击槽位

`ui.clickSlot(槽位, 操作)` 替玩家点一下当前界面里的格子，服务端收到的和玩家亲手点的一样。常见用法是给服务端的箱子菜单贴 overlay 皮肤，用自己画的按钮去点菜单里的格子：

```js
ui.find('btn1').on('click', (e) => {
  ui.clickSlot('slot_10');   // 左键点菜单第 11 格
  e.consume();
});
```

槽位的写法和 slot 节点的 `source` 一样：`'slot_10'`（或数字 `10`）是当前菜单第 N 格，箱子界面里就是箱子的格子；`'hotbar_0'`、`'inventory_5'`、`'offhand'`、`'armor_head'` 按玩家背包定位。也可以直接传 slot 组件：`ui.clickSlot(ui.find('mySlot'))`。

操作不写时是左键：

| 操作 | 相当于 |
|---|---|
| `'left'` | 左键 |
| `'right'` | 右键 |
| `'shift'` | Shift + 左键，快速移动 |
| `'double'` | 双击，手上拿着物品时把同类物品收到手上 |
| `'drop'`、`'drop_all'` | 按 Q 丢一个、Ctrl + Q 丢一组 |
| `'hotbar_0'` ~ `'hotbar_8'` | 按数字键 1~9，和快捷栏那一格交换 |
| `'offhand'` | 按 F，和副手交换 |

- 返回 `true` 表示点了；界面没打开、当前菜单里没有这一格、旁观模式时返回 `false`，什么也不做。
- 只有 gui 和 overlay 界面的脚本能用：overlay 点的是它贴着的原版容器界面（箱子、熔炉、背包……，创造模式物品栏除外），gui 点的是玩家背包。
- 每秒最多 20 次，超过会报错。

## 定时器

```js
const id = setInterval(() => { ... }, 1000);
setTimeout(() => clearInterval(id), 10000);
```

时间单位是毫秒，按客户端 tick（50 毫秒）推进，最短 1 tick。定时器不管界面是否打开都会跑；只想在打开时刷新，用 `ui.on('tick', ...)`。

## 玩家状态和变量

`player` 是本地玩家的状态，只读：

| 属性 | 说明 |
|---|---|
| `name`、`uuid` | 名字、UUID |
| `health`、`maxHealth`、`absorption` | 血量、最大血量、伤害吸收 |
| `food`、`saturation` | 饥饿值、饱和度 |
| `armor`、`armorToughness` | 护甲值、盔甲韧性 |
| `air`、`maxAir` | 氧气 |
| `level`、`expProgress` | 等级、当前等级的经验进度（0~1） |
| `x`、`y`、`z`、`yaw`、`pitch` | 位置和朝向 |

界面 `placeholders` 里声明的变量（如 `%vault_eco_balance%`）用 `ui.placeholder('%vault_eco_balance%')` 读，刷新时触发 `placeholders` 事件。只能读声明过的变量。

脚本改过的文字不再随变量刷新：文字里原本带 `%变量%` 的组件，一旦被脚本写了 `text`，就由脚本负责。

## 与服务端通信

脚本发给服务端：

```js
server.send('buy', { item: 'diamond_sword', count: 1 });
```

服务端插件监听 `LanternUiScriptEvent`，回复用 `NetworkHandler.sendUiScriptMessage`：

```kotlin
import org.lantern.network.NetworkHandler
import org.lantern.ui.LanternUiScriptEvent

@EventHandler
fun onUiScript(event: LanternUiScriptEvent) {
    if (event.screenId != "shop" || event.name != "buy") return
    val item = event.data.asJsonObject.get("item")?.asString ?: return
    // 先检查玩家能不能买：消息内容是客户端发来的，不能直接相信
    val reply = JsonObject().apply { addProperty("message", "购买成功") }
    NetworkHandler.sendUiScriptMessage(event.player, "shop", "bought", reply)
}
```

没有附属插件时，也可以用命令（配合 keys.yml、MythicMobs 等）发给脚本：

```
/lantern uisend Steve shop bought {"message":"购买成功"}
```

脚本里接收：

```js
server.on('bought', (data) => {
  ui.find('tip').text = data.message;
});
```

- 消息名最长 64 字，数据转成 JSON 后不超过约 32 KB。
- `server.send` 和 `ui.command` 每秒各最多 10 次，超过会报错。
- 服务端只接受它加载过的界面发来的消息；数据可以是任意 JSON，插件里要自己校验。
- 服务端推送不管界面是否打开，脚本都会收到。

## 其它

| 写法 | 说明 |
|---|---|
| `ui.id` | 本界面的 id |
| `ui.root` | 最外层组件 |
| `ui.open('id')`、`ui.close()` | 打开另一个弹出界面、关闭当前界面 |
| `ui.command('spawn')` | 让玩家执行指令；和按钮的 `command:` 不同，不会顺带关闭界面 |
| `ui.screen('id')` | 别的界面，有 `find`、`root`、`isOpen` |
| `console.log(...)`、`warn`、`error` | 输出到客户端日志 `logs/latest.log` |

## 语法与限制

脚本由 Rhino 引擎执行，支持 ES5 和常用的新语法：`let` / `const`、箭头函数、模板字符串、解构、默认参数、`**`、`??`、`?.`、对象展开 `{...a}`、数组展开 `[...a]`、`Map` / `Set`、`Promise`。

不支持或和浏览器不一样的地方：

- 不支持 `class`、`async` / `await`、`import`、函数调用展开 `f(...args)`（用 `f.apply(null, args)`）、解构里的 `...rest`；
- `for (const x of 列表)`、`for (const k in 对象)` 会报语法错误，改用 `let` 或 `var`；
- `for (let i = 0; ...)` 里的 `i` 不是每轮一份：循环里创建的回调全都拿到循环结束时的值。要在循环里挂事件，用 `列表.forEach((x, i) => ...)`。

为了保护玩家，脚本运行在沙箱里：

- 只能用本页列出的对象，碰不到 Java、文件和网络；
- 一次执行（加载、一次回调、一次定时器）超过 0.1 秒（加载 0.5 秒）会被打断，通常是写了死循环；
- 每个界面最多 64 个定时器、`ui.create` 最多建 4096 个组件。

脚本出错时会在客户端 `logs/latest.log` 里记一行 `[Lantern/Script]`，写明界面、文件、行号和原因，不会影响游戏。同一个界面累计出错 20 次后停用它的脚本，重新下发界面（`/lantern reload` 或重进服务器）后恢复。
