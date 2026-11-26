# 内置人形图

`lantern:humanoid` 是 Lantern 自带的人形动画图，玩家默认外观就用它。它把原版玩家的动作逻辑全部写成了数据：外观只要映射剪辑就能用，要改哪里就继承它改哪里。

## 剪辑键

外观或模型的 `animation.clips` 里，把下面的键映射到动画文件里的剪辑名。没映射的键对应的状态会被跳过，自动落到下一个合适的状态。

| 分类 | 剪辑键 |
|---|---|
| 移动 | `idle` `walk` `sprint` `sneak` `sneak_walk` `falling` `climb` `swim` `swim_move` `fly_static` `fly_move` `ride` `ride_move` |
| 跳跃 | `jump` `sprint_jump` `landing` |
| 姿态 | `use_bow_main` `use_bow_off` `use_shield_main` `use_shield_off` `use_eat` |
| 持物 | `hold_sword` `hold_axe` `hold_pickaxe` `hold_shovel` `hold_hoe` `hold_bow` `hold_crossbow` `hold_shield` `hold_trident` `hold_mace` |
| 动作 | `attack_right` `attack_left` `hurt` `heal` `spawn` `death` |
| 头部 | `head` |

```yml
animation:
  graph: lantern:humanoid
  library: "animations/player/player_default.animation.json"
  clips:
    idle: 待机
    walk: 行走
    sprint: 奔跑
    jump: 跳跃
    attack_right: 右砍
    attack_left: 左砍
    head: 头颅
```

`head` 是叠加层：剪辑里只动头部骨骼，用视角查询转头，例如

```json
"head": {"rotation": ["query.pitch", "query.yaw", 0]}
```

它叠加在走路、出招的姿态之上，走路时头部原本的摆动不会被抹掉。

## 它做了什么

**层**，从下往上：

| 层 | 内容 |
|---|---|
| `base` | 移动状态机：地面移动 / 起跳 / 疾跑起跳 |
| `full` | 全身动作槽（落地、出生、受击、回血，以及你加的翻滚等） |
| `posture` | 上身姿态：拉弓、举盾、进食，没在用物品时按主手物品播持物姿态 |
| `upper` | 上身动作槽（挥手攻击、连招）；移动中腿交给 `base` |
| `look` | 头随视角（叠加） |
| `death` | 原版死亡时停在死亡剪辑末帧 |

**地面移动**按优先级挑第一个满足的：攀爬 → 游泳移动 → 游泳 → 飞行移动 → 飞行 → 骑乘移动 → 骑乘 → 潜行移动 → 潜行 → 跌落（离地超过 0.6 秒）→ 疾跑 → 走路 → 待机。走、跑、潜行移动的播放速度随实际速度变化，同属 `gait` 同步组，互相切换时脚步接得上。

**手感细节**：

- 疾跑要持续 0.15 秒才算进入（`v.sprinting`），避免走/跑边界来回换片；
- 每个选择停留至少 0.15 秒防抖；
- 跳跃停在末帧直到落地；疾跑中起跳优先 `sprint_jump`，没有就用 `jump`；
- 原地出招时整个身体跟着动作走，边走边出招时腿交给走路（`v.leg_yield`，0.15 秒平滑）；
- 跌落离开时直接切换，不会露出收腿的过渡。

**动作**：

| 动作 | 触发 | 槽 | 说明 |
|---|---|---|---|
| `lantern:attack` | `attack` | `upper` | 挥手时 `attack_right` / `attack_left` 交替，纯表现（`local`） |
| `lantern:landing` | `land` | `full` | 落地 |
| `lantern:spawn` | `spawn` | `full` | 出生 |
| `lantern:hurt` | `hurt` | `full` | 受击（死亡那一击不播） |
| `lantern:heal` | `heal` | `full` | 回血 |

## 常见改法

### 换一套剪辑

不写图，直接在外观的 `animation.clips` 里映射即可。

### 拿不同武器换不同剪辑

```yml
graphs:
  warrior:
    extends: lantern:humanoid
    clipsets:
      default:
        library: animations/player/warrior.animation.json
        clips: {idle: 待机, walk: 行走, attack_right: 右砍, attack_left: 左砍}
      spear:
        extends: default
        clips: {idle: 持矛待机, walk: 持矛行走, attack_right: 刺, attack_left: 扫}
    clipset:
      - {when: "q.mainhand_type == 'trident' || q.item_name_has('矛')", use: spear}
      - {use: default}
```

外观写 `animation: {graph: warrior}`。

### 用自己的连招替换左右交替

```yml
graphs:
  warrior:
    extends: lantern:humanoid
    actions: [-lantern:attack, +warrior_combo]
```

连招的写法见[动作](actions.md#连招)。

### 低血量换待机

```yml
graphs:
  warrior:
    extends: lantern:humanoid
    params:
      exhausted: {expr: "q.health / q.max_health < 0.3", damp: 0.5}
    override:
      ground.select.12:
        select:
          - {when: "v.exhausted > 0.5", clip: "@idle_tired"}
          - {clip: "@idle", sync: gait}
```

`ground.select.12` 是地面移动列表的第 13 项（从 0 数），也就是最后的待机。

### 不要头随视角

```yml
override:
  layers.look.weight: 0
```

### 给怪物用

`entityModels.yml` 的条目同样写 `animation: {graph: lantern:humanoid, library: ..., clips: {...}}`。四足怪、飞行怪这类和人形差别大的，建议自己写一张不继承的图：一层 `select` 就够了。

```yml
graphs:
  wolf:
    clipsets:
      default: {library: animations/entity/wolf.animation.json, clips: {idle: idle, run: run, attack: bite}}
    nodes:
      move:
        select:
          - {when: "q.is_moving", clip: "@run", speed: "math.clamp(q.ground_speed / 6, 0.5, 2)"}
          - {clip: "@idle"}
    layers:
      - {name: base, node: move}
      - {name: full, slot: full}
    actions: [wolf_bite]

actions:
  wolf_bite:
    trigger: attack
    authority: local
    clip: "@attack"
```
