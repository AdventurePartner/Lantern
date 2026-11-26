# 玩家外观

玩家外观写在 `plugins/Lantern/costumes.yml`。

这个文件负责登记可用外观。给玩家安排外观有三条路：

- **衣柜**：玩家自己在界面里挑，见[衣柜](wardrobe.md)；
- **命令**：`/lantern costume equip <玩家> <槽位> <装扮ID>`，见[命令与权限](../getting-started/commands.md#装扮)；
- **其他玩法/插件**：外观是否发放、怎么发放，由服务器已有玩法安排。

## 添加一个外观

```yml
angel_wings:
  display-name: "Angel Wings"
  geo: "geo/costume/angel_wings.geo.json"
  texture: "textures/costume/angel_wings.png"
  animation:
    library: "animations/costume/angel_wings.animation.json"
    clips:
      idle: "animation.angel_wings.idle"
      walk: "animation.angel_wings.walk"
  scale: 1.0
  offset:
    x: 0.0
    y: 0.0
    z: 0.0
  slot: "back"
  bone-sync: true
  bone-mapping:
    head: "head"
    body: "body"
    left_arm: "left_arm"
    right_arm: "right_arm"
    left_leg: "left_leg"
    right_leg: "right_leg"
```

最上面的 `angel_wings` 是外观名，给玩家安排外观时会用到它。

| 设置名 | 怎么填 |
|---|---|
| `display-name` | 外观显示名 |
| `geo` | 模型文件位置，从 `assets/lantern/` 后面开始写 |
| `texture` | 贴图位置；可以写资源包文件，也可以写图片网址。整替外观写 `skin`（或不写）表示用玩家自己的皮肤 |
| `animation` | 动画绑定，见下文 |
| `scale` | 外观整体大小 |
| `offset.x` | 左右移动 |
| `offset.y` | 上下移动 |
| `offset.z` | 前后移动 |
| `slot` | 外观放在哪个位置 |
| `bone-sync` | 是否跟随玩家身体动作，通常保持 `true` |
| `bone-mapping` | 模型里的部位名字；不需要特殊处理时保持默认 |
| `host-driven` | 整替外观专用：替换玩家模型，由动画图驱动（见下文） |

## 动画

```yml
animation:
  graph: lantern:humanoid      # 用哪张动画图，不写默认 lantern:humanoid
  library: "animations/player/knight.animation.json"
  clips:                       # 剪辑键 -> 动画文件里的剪辑名
    idle: 待机
    walk: 行走
    attack_right: 右砍
```

**整替外观**（`slot: full_body` + `host-driven: true`）替换整个玩家模型，由[动画图](../animation/graphs.md)驱动：走跑跳、拿弓举盾、头随视角、翻滚连招都在图里。用内置人形图时只要映射剪辑，可用的剪辑键见[内置人形图](../animation/humanoid.md)。要按武器换剪辑、加连招技能，写一张自己的图再把 `graph` 指向它。

**贴身部件**（翅膀、尾巴等）跟随玩家身体，只认 `idle`、`walk`、`attack_right`（或 `attack`）、`hurt`、`death` 这几个剪辑键：站着播 `idle`，移动播 `walk`，挥手、受击、死亡时播对应剪辑。

整替外观的贴图：写了 `texture` 就用配置的贴图（职业模型、角色模型这类自带贴图的）；写 `texture: skin` 或不写，就用每个玩家自己的皮肤（模型要按原版 64×64 皮肤的 UV 来做，比如默认的方块人）。

`player-default.costume` 指定的外观是所有玩家的默认整替外观，开箱就是 `lantern:humanoid` 加一套方块人动画，贴图用玩家皮肤。

### 按职业换模型

每个职业写一个整替外观，选职业时由职业插件或菜单以控制台执行：

```text
lantern costume equip <玩家> full_body <职业外观名>
```

分配会保存，重进服后仍然生效；没分配过整替外观的玩家才会套 `player-default`。职业锁定模型时，记得从 `gui/wardrobe.yml` 的 `slots` 里去掉 `full_body`，或不给玩家衣柜权限，否则玩家能在衣柜里换成别的职业的模型。

## 可用位置

`slot` 可以填写（和[衣柜](wardrobe.md)的槽位一一对应）：

| 写法 | 用途 |
|---|---|
| `full_body` | 全身外观 |
| `back` | 背部，例如翅膀、背饰 |
| `tail` | 尾巴 |
| `head` | 头部外观 |
| `effect` | 特效类外观 |

同一位置一般只显示一个外观。

## 资源文件放哪里

```text
assets/lantern/geo/costume/angel_wings.geo.json
assets/lantern/textures/costume/angel_wings.png
assets/lantern/animations/costume/angel_wings.animation.json
```

`geo`、`texture`、`animation.library` 都是从 `assets/lantern/` 后面开始写。模型文件必须放在 `geo/` 目录下、动画文件放在 `animations/` 目录下（GeckoLib 只读这两个目录，放在别处模型不会加载，玩家会一直显示原版样子）；贴图不限目录。

## 修改后生效

1. 保存 `costumes.yml`。
2. 执行 `/lantern reload`。
3. 如果玩家身上的外观没有变化，让玩家重新进入服务器，或让负责发放外观的玩法重新安排一次。

## 常见问题

| 现象 | 检查 |
|---|---|
| 外观不显示 | 外观名是否和服务器安排给玩家的名字一致 |
| 分配了整替外观但还是原版样子 | 客户端日志有没有 `Costume model not yet cached`：模型文件要放在 `assets/lantern/geo/` 下、路径与 `geo` 一致，放好后按 F3+T |
| 整替外观的贴图是玩家皮肤、花了 | `texture` 写了专用贴图没有；写 `skin` 或不写都会用玩家皮肤 |
| 外观位置不对 | 调整 `offset.x`、`offset.y`、`offset.z` |
| 外观动作不跟随玩家 | `bone-sync` 是否为 `true`，模型里的部位名字是否和 `bone-mapping` 一致 |
| 某个动作不播 | `animation.clips` 里有没有映射这个剪辑键，剪辑名和动画文件里的是否完全一致；`/lantern anim validate` 看有没有报错 |
| 控制台说还在用旧的 `animations.states` 写法 | 改成上面的 `animation: {graph, library, clips}`，旧写法已不再支持 |
| 外观太大或太小 | 调整 `scale` |
| 衣柜里看不到某件外观 | 条目是否写在了 `costumes.yml` 顶层，`/lantern reload` 是否执行过 |
