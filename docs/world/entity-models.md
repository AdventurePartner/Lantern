# 生物模型

生物模型写在 `plugins/Lantern/entityModels.yml`。

当一个生物的名字和这里的 `name` 一致时，玩家客户端会把它显示成对应模型。

## 添加一个生物模型

```yml
example_pig:
  name: "TEST"
  geo: "geo/entity/example_pig.geo.json"
  texture: "textures/entity/example_pig.png"
  animation:
    graph: lantern:humanoid
    library: "animations/entity/example_pig.animation.json"
    clips:
      idle: "animation.example_pig.idle"
      walk: "animation.example_pig.walk"
      attack_right: "animation.example_pig.attack"
      hurt: "animation.example_pig.hurt"
      death: "animation.example_pig.death"
  scale: 1.0
  height: 1.0
  width: 1.0
  hidden: false
  offset-y: 0.0
```

最上面的 `example_pig` 只是这段配置的名字；真正用来匹配生物的是 `name`。

| 设置名 | 怎么填 |
|---|---|
| `name` | 生物显示名，必须和游戏里的名字一致；建议先用纯文字 |
| `geo` | 模型文件位置，从 `assets/lantern/` 后面开始写 |
| `texture` | 贴图位置；可以写资源包文件，也可以写图片网址 |
| `animation` | 动画绑定：`graph` 用哪张动画图、`library` 动画文件、`clips` 剪辑键对应的剪辑名。不写就是静止模型 |
| `scale` | 模型整体大小 |
| `height` | 生物可碰到的高度 |
| `width` | 生物可碰到的宽度 |
| `hidden` | `true` 隐藏名字，`false` 显示名字 |
| `offset-y` | 名字向上移动多少 |

## 让生物使用模型

给生物改成配置里的名字即可。例如配置里写：

```yml
name: "TEST"
```

那么游戏里的生物名字也要是 `TEST`。可以用命名牌，也可以用服务器已有的召唤或改名方式。

## 动画

`animation` 把模型绑到一张[动画图](../animation/graphs.md)上。用内置的 `lantern:humanoid` 时，只映射需要的剪辑键：`idle`、`walk` 就能动起来，`attack_right`（攻击）、`hurt`（受伤）、`death`（死亡）可选，全部剪辑键见[内置人形图](../animation/humanoid.md)。

和人形差别大的生物（四足、飞行、Boss 多阶段），在 `animation/` 下写一张自己的图，再把 `graph` 指向它，例子见[内置人形图 · 给怪物用](../animation/humanoid.md#给怪物用)。

配了 `death` 剪辑时，原版的倒地侧翻会关掉，交给动画。想让死亡动画完整播完再消失，给图加一个死亡演出动作，见[动作 · 受击、回血、死亡](../animation/actions.md#受击回血死亡)。

> 旧的 `animations: {file, states}` 与 `animation: "文件路径"` 写法已不再支持，加载时控制台会提示改写。

## 资源文件放哪里

```text
assets/lantern/geo/entity/example_pig.geo.json
assets/lantern/textures/entity/example_pig.png
assets/lantern/animations/entity/example_pig.animation.json
```

`geo`、`texture`、`animation.library` 都是从 `assets/lantern/` 后面开始写。

## 修改后生效

1. 保存 `entityModels.yml`。
2. 执行 `/lantern reload`。
3. 模型和贴图在玩家客户端后台读取，读完之前生物先显示原版样子，读完后自动换成自定义模型；一直没出现时，让玩家重新进入服务器。

## 让生物做动作

服务端可以随时让生物播一个[动作](../animation/actions.md)或直接播一段剪辑：

```
/lantern anim action near 咆哮               # 播动作（含伤害帧、窗口）
/lantern anim clip near skill_slash once     # 直接播一段剪辑，播一遍
/lantern anim clip near skill_slash loop     # 循环，直到停止
/lantern anim stop near                      # 停止全部动作
/lantern anim param near rage 80             # 设置服务端动画参数
/lantern anim trigger near enrage            # 发一个触发器
```

`near` 表示执行者 8 格内最近的已命名生物，也可以写玩家名或 `self`。完整命令见[命令与权限](../getting-started/commands.md#动画)。

## 配合 MythicMobs

让 MM 生物的 `Display` 名字和 `entityModels.yml` 里该条目的 `name` 一致（不是文件里的 key；颜色符号会自动忽略），客户端就会把这只生物渲染成对应模型。

技能里用 Lantern 的机制驱动动画：

```yml
Skills:
  - lanternaction{id=boss_slam} @Self          # 播一个动作
  - lanternanim{clip=skill_slash} @Self        # 播一段剪辑
  - lanternparam{k=phase;v=2} @Self            # 设置服务端参数
  - lanterntrigger{t=enrage} @Self             # 发触发器
```

完整参数见 [MythicMobs 机制](../integrations/mythic-mechanics.md)。没装 MythicMobs 时这些机制不会注册，插件其他功能不受影响。

动作、参数、触发器只发给实体周围的玩家，半径在 `config.yml` 的 `animation-broadcast-radius` 里调（默认 96 格）。玩家走进范围时，进行中的参数会自动补发。

## 常见问题

| 现象 | 检查 |
|---|---|
| 生物没有变样 | 生物名字是否和 `name` 完全一致 |
| 只有影子或不显示 | 模型、贴图、动画文件位置是否正确 |
| 模型显示了但不动 | `animation.clips` 有没有映射 `idle` / `walk`，剪辑名和动画文件里是否完全一致；`/lantern anim validate` |
| 名字挡住模型 | 调整 `offset-y` 或把 `hidden` 改成 `true` |
| 碰撞范围不合适 | 调整 `height` 和 `width` |
| 命令提示附近没有已命名生物 | `near` 找的是 8 格内最近的自定义名生物，先给生物命名 |
| 配置很多时报 “plugin message too large” | 同时更新服务端插件和客户端模组；新版会把大的模型配置自动拆包发送，不需要删配置 |
