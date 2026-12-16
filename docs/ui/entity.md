# 纸娃娃

`type: entity` 在界面里画一个 3D 实体，像原版背包左边的人物预览。可以画玩家自己、准星指着的生物，或者按 UUID / 玩家名指定的任意生物。hud、gui、overlay 三种界面都能用。

```yml
- type: entity
  entity: self        # 画谁
  rotate: drag        # 朝向：跟随鼠标 / 固定 / 拖动旋转
  yaw: -20
  style:
    width: 90
    height: 120
    background: "#30000000"
    border-radius: 6
```

完整示例见插件目录 `screens/entity_doll.yml.example`（改名为 `.yml` 后 `/lantern reload`，再 `/lantern open entity_doll`）。

| 设置名 | 默认值 | 说明 |
|---|---|---|
| `entity` | `self` | 画谁，见[画谁](#画谁-entity) |
| `rotate` | `mouse` | 朝向，见[朝向](#朝向-rotate) |
| `yaw` | `0` | 身体朝向（度），`0` 正面朝屏幕，正数往屏幕右边转 |
| `pitch` | `0` | 整体俯仰（度），正数从上往下看 |
| `scale` | `1` | 在自动大小的基础上再放大几倍 |

## 画谁 `entity`

| 写法 | 画的是 |
|---|---|
| `self` | 玩家自己 |
| `target` | 准星正对着的生物，没对着时不画 |
| 玩家 UUID，如 `069a79f4-44e9-4726-a5be-fca90e38aaf5` | 这个 UUID 的生物或玩家 |
| 玩家名，如 `Notch` | 这个在线玩家 |
| 含 `%变量%`，如 `"%xxx_target_uuid%"` | 变量换成的 UUID 或玩家名，随界面变量刷新 |

用变量时要在界面的 [`placeholders`](screens.md#一个界面文件的基本样子) 里声明它，变量值可以是 UUID，也可以是玩家名。变量还没刷新到时什么都不画。

指定的生物**不在你的视野里**（离得太远、在别的世界）时：

- 对方是在线玩家（在 Tab 列表里）：画一个替身，皮肤固定是 Steve 或 Alex（同一个人每次都一样），没有盔甲和手持物品；玩家外观照常显示。
- 其它生物：不画。

只画生物（含盔甲架），掉落物、矿车、物品展示框这类实体不画。

## 朝向 `rotate`

| 写法 | 效果 |
|---|---|
| `mouse` | 跟随鼠标，同原版背包：身体和头转向鼠标，整体随鼠标高低俯仰 |
| `fixed` | 按 `yaw`、`pitch` 固定朝向 |
| `drag` | 按住左键拖动旋转，左右拖转身、上下拖俯仰（俯仰最多 ±45°）；初始角度取 `yaw`、`pitch` |

HUD 里没有鼠标，`mouse` 按 `yaw`、`pitch` 固定朝向；写了 [`show-in-chat: true`](screens.md#常驻提示-hud) 的 HUD 在聊天栏打开时跟随鼠标。`drag` 只在能接收鼠标的地方有效（gui、overlay、聊天栏里的 HUD），背景层 overlay（`index` 为负）不接收点击。

## 大小与外观

- 实体按站立时的大小自动缩放到框里、居中摆放：高度约占框高的八成，太宽的生物按宽度缩小。`scale` 在此基础上再乘。下蹲、游泳时不会忽大忽小。
- 没写宽高时是 50×70（和原版背包的人物框差不多大）。
- 实体只画在自己的框里，超出部分被裁掉；`background`、`border-radius`、描边等样式照常画在实体后面。
- 写在它后面的组件会盖在实体上面。
- 不画名牌（包括计分板那一行）、影子；玩家外观、生物模型照常显示，动作动画照常播放。
- 玩家外观里整个替换身体的外观，头的朝向来自动画，不跟着鼠标转。

## 脚本

| 属性 | 说明 |
|---|---|
| `entity` | 画谁，可写（写法同上）。脚本写过之后，界面变量刷新不再改它 |
| `rotate` | `'mouse'` / `'fixed'` / `'drag'`，可写，写别的值报错 |
| `yaw`、`pitch` | 当前角度，可写；`drag` 模式下玩家拖动后读到的是拖完的角度 |
| `scale` | 放大倍数，可写 |
| `present` | 现在有没有能画的生物（只读），例如准星没对着生物时是 `false` |

没有目标时换成提示文字：

```js
var target = ui.find('target');
var hint = ui.find('no-target');
ui.on('tick', () => {
  target.display = target.present ? null : 'none';
  hint.display = target.present ? 'none' : 'flex';
});
```

收到服务端消息再切换画谁：

```js
server.on('inspect', (data) => { ui.find('doll').entity = data.uuid; });
```

## 常见问题

| 现象 | 检查 |
|---|---|
| 框是空的 | `entity` 写的玩家是否在线、生物是否在视野里；用变量时是否在 `placeholders` 里声明、变量值是不是 UUID 或玩家名 |
| 服务端日志提示 entity 认不出 | 只认 `self`、`target`、UUID、玩家名（字母数字下划线，最多 16 个字）和含 `%` 的变量 |
| 拖不动 | `rotate` 是否写成 `drag`；HUD 只有聊天栏打开时、且写了 `show-in-chat: true` 才接收鼠标 |
| 实体太小或被裁掉 | 调 `scale`，或把框的宽高写大 |
