# 动画图

动画图描述一个实体**持续**的姿态：站着、走、跑、跳、拉弓、头随视角……它由几层叠成，每层是一棵节点树，节点按条件挑剪辑、混合剪辑。一次性的演出（翻滚、连招、受击）不写在图里，写成[动作](actions.md)，图只留出动作播放的「槽」。

最常见的做法是继承内置的 `lantern:humanoid`，只改需要改的部分：

```yml
graphs:
  knight:
    extends: lantern:humanoid
    clipsets:
      default:
        library: animations/player/knight.animation.json
        clips: {idle: 待机, walk: 行走, sprint: 奔跑}
      greatsword:
        extends: default
        library: animations/player/heavy.animation.json
        clips: {idle: 重剑待机, walk: 重剑行走}
    clipset:
      - {when: "q.item_lore_has('重型')", use: greatsword}
      - {use: default}
    actions: [-lantern:attack, +knight_combo, +roll]
```

然后在外观里写 `animation: {graph: knight}`。

## 图的字段

| 字段 | 说明 |
|---|---|
| `extends` | 父图 id。继承规则见下文 |
| `rig` | 骨架 id，遮罩区域从骨架里取 |
| `clipsets` | 剪辑集：一套「剪辑键 → 剪辑名」的映射 |
| `clipset` | 当前用哪个剪辑集：写一个名字，或写规则列表 |
| `params` | 参数声明：派生参数（客户端算）与服务端参数 |
| `nodes` | 具名节点，层和其他节点里按名字引用 |
| `layers` | 层，从下往上合成 |
| `actions` | 这张图允许的动作 id 列表 |
| `override` | 改父图里某个具体位置（只在 `extends` 时有意义） |

## 剪辑集

剪辑集把图里的**剪辑键**映射到动画文件里的**剪辑名**。图里写 `"@idle"` 指的就是当前剪辑集里键 `idle` 对应的剪辑。

```yml
clipsets:
  default:
    library: animations/player/knight.animation.json   # 动画文件
    clips: {idle: 待机, walk: 行走}
  greatsword:
    extends: default          # 没写的键沿用 default
    library: animations/player/heavy.animation.json
    clips: {idle: 重剑待机}
```

`clipset` 决定当前用哪个：

```yml
clipset:
  - {when: "q.mainhand_type == 'bow'", use: archer}
  - {when: "q.item_lore_has('重型')", use: greatsword}
  - {use: default}
```

从上往下第一个满足的生效。条件在客户端本地求值，拿起物品的那一帧就切换。只有一套时直接写 `clipset: default`；没写 `clipset` 时用名为 `default` 的剪辑集，没有 `default` 就用第一个。

切换剪辑集不会打断状态机：走路时换武器，下一帧就用新剪辑集的走路剪辑接着走。

## 参数

图里的参数用 `v.名字` 读取。分两种：

**派生参数**：写 `expr`，客户端每帧算。可以加平滑：

```yml
params:
  exhausted: {expr: "q.health / q.max_health < 0.3", damp: 0.5}
  sprinting: {expr: "q.is_sprinting && q.is_moving", delay: {rise: 0.15, fall: 0}}
  tired: "q.health < 6"         # 简写：只有表达式
```

| 字段 | 说明 |
|---|---|
| `expr` | 表达式 |
| `damp` | 平滑秒数：值朝目标值逐渐靠拢。`damp: 0.2`，或分开写 `{rise: 上升秒数, fall: 下降秒数}` |
| `delay` | 滞回：表达式持续为真 `rise` 秒才变成 1，持续为假 `fall` 秒才变回 0 |

`damp` 和 `delay` 只能写一个。

**服务端参数**：不写 `expr`，由服务端设置（见下文「服务端参数」）。在图里声明的服务端参数只有这张图能用。

> YAML 会把键名 `on` / `off` / `yes` / `no` 读成布尔值，所以上升、下降写 `rise` / `fall`，状态转移的触发器写 `trigger:`。

## 节点

节点可以出现在 `nodes` 里、层的 `node` 里，以及其他节点的子位置。写法有三种：

- `"@键"`：播当前剪辑集里这个键的剪辑；
- `"名字"`：引用 `nodes` 里的具名节点；
- 一个段：下面六种之一。

### clip：播一段剪辑

```yml
{clip: "@walk", speed: "math.clamp(q.ground_speed / 4.3, 0.5, 1.5)", loop: loop, sync: gait}
```

| 字段 | 说明 |
|---|---|
| `clip` | `@键`，或直接写剪辑名 |
| `library` | 不用剪辑集、直接指定动画文件时写 |
| `speed` | 播放速度，可写表达式，默认 1 |
| `loop` | `loop` 循环 / `once` 播完淡出 / `hold` 停在末帧。不写时跟随动画文件里的 `loop` |
| `sync` | 同步组名。同组的剪辑互相切换时接着上一段的相位播（走 → 跑不会从迈左脚重新开始） |

### select：按条件挑一个

```yml
select:
  - {when: "q.is_in_water", clip: "@swim"}
  - {when: "q.is_moving", clip: "@walk"}
  - {clip: "@idle"}
transition: 0.25
min-time: 0.15
```

每帧从上往下选第一个条件满足、而且剪辑存在的选项。**剪辑缺失的选项会被跳过**，所以可以放心写很多选项，没配剪辑的自动穿透到下一条。

| 字段 | 说明 |
|---|---|
| `select` | 选项列表；每项是一个节点，外加可选的 `when`（条件）、`transition`（切到这一项的过渡秒数）、`exit`（从这一项切走的过渡秒数） |
| `transition` | 默认过渡秒数，默认 0.25 |
| `min-time` | 选中后至少停留几秒才允许换（防抖） |

没写 `when` 的选项总会被选中，一般放在最后兜底。

### states：状态机

```yml
states:
  ground: ground
  jump: {clip: "@jump", loop: hold}
transitions:
  - {from: ground, to: jump, trigger: jump, duration: 0.1}
  - {from: jump, to: ground, trigger: land, duration: 0.05}
  - {from: jump, to: ground, after: "100%", when: "q.is_on_ground"}
entry: ground
```

`states` 里每个状态是一个节点，可以另加：

| 字段 | 说明 |
|---|---|
| `enter` / `exit` | 进入、离开时执行的表达式（可以给 `v.*`、`t.*` 赋值） |
| `tags` | 标签列表 |
| `min-time` | 进入后至少停留几秒 |

`entry` 是初始状态，不写就是第一个。

`transitions` 是转移列表：

| 字段 | 说明 |
|---|---|
| `from` | 来源状态，可以是一个名字或列表；不写或写 `any` 表示任意状态 |
| `to` | 目标状态 |
| `trigger` | 收到这个触发器时转移（见下文「触发器」） |
| `when` | 条件，满足时转移 |
| `after` | 当前状态播到这个时间之后才能转移：秒数、`12t`（刻）或 `70%`（进度） |
| `duration` | 过渡秒数，默认 0.25 |
| `priority` | 多条转移同时满足时，大的优先；同级按书写顺序 |
| `allow-self` | 允许转到自己（重播当前状态） |
| `force` | 无视来源状态的 `min-time` |

`trigger`、`when`、`after` 可以组合，全部满足才转移；三个都没写的转移每帧都会触发。

### blend1d：按一个值连续混合

```yml
blend1d:
  by: q.ground_speed
  points:
    0: "@idle"
    4.3: "@walk"
    5.6: "@sprint"
```

`by` 的值落在两个点之间时按距离混合两段。点也可以写成列表：`points: [{at: 0, node: "@idle"}, {at: 4.3, clip: "@walk", speed: 1.2}]`。

### blend2d：按两个值混合

```yml
blend2d:
  x: q.strafe_speed
  y: q.forward_speed
  points:
    - {at: [0, 0], node: "@idle"}
    - {at: [0, 4], node: "@walk_forward"}
    - {at: [0, -4], node: "@walk_backward"}
    - {at: [4, 0], node: "@walk_right"}
    - {at: [-4, 0], node: "@walk_left"}
```

八向移动、上下左右瞄准这类用它。

### slot：动作槽

```yml
{slot: upper, idle: "@guard"}
```

[动作](actions.md)播放在槽里，动作写 `slot: upper` 就在这里播。槽空时透出下层；写了 `idle` 时槽空就播 `idle`。层也可以直接写 `slot: 名字`（见下文）。

### ref / empty

`{ref: 名字}` 等同于直接写名字；`{empty: true}` 什么都不播（这一层透明）。

## 层

```yml
layers:
  - {name: base, node: locomotion}
  - {name: full, slot: full}
  - name: upper
    slot: upper
    mask:
      upper_body: 1
      lower_body: "1 - v.leg_yield"
  - {name: look, node: "@head", blend: additive, weight: "q.is_alive"}
```

层从上往下依次合成，后面的盖在前面上面。

| 字段 | 说明 |
|---|---|
| `name` | 层名（`q.layer_weight('名字')`、继承时按它合并） |
| `node` | 这一层的节点 |
| `slot` | 动作槽名；写了 `slot` 时 `node` 作为槽空时的姿态 |
| `blend` | `override`（默认）覆盖下层 / `additive` 叠加在下层上 |
| `mask` | 遮罩：只作用于骨架里的某些区域 |
| `weight` | 整层权重，可写表达式 |

`override` 层只覆盖剪辑里真正有关键帧的骨骼和通道：剪辑只动了手臂，下层的腿照常走。

### 遮罩

`mask` 写骨架里定义的区域名和权重：

```yml
mask: upper_body                      # 只作用于上半身，权重 1
mask: {upper_body: 1, lower_body: 0.3}
mask:
  upper_body: {rot: 1, pos: "1 - v.leg_yield", scale: "1 - v.leg_yield"}   # 旋转、位移、缩放分开给
```

权重可以写表达式，每帧求值。内置图里「原地出招腿跟着动作走、边走边出招腿交给走路」就是靠这一行实现的。

## 骨架

```yml
rigs:
  my_rig:
    aliases: {right_arm: rightArm}            # 图里写的骨骼名 -> 模型里的骨骼名
    masks:
      upper_body: [body, head, rightarm, leftarm]
      lower_body: {rest-of: upper_body}       # 除 upper_body 以外的全部骨骼
      spine_soft: {body: 0.5, head: 1}        # 逐骨权重
```

骨骼名不区分大小写。内置骨架 `lantern:humanoid` 定义了 `upper_body` 与 `lower_body` 两个区域。

## 触发器

触发器是一瞬间的事件，状态转移用 `trigger:` 接，动作用 `trigger:` 接。内置的有：

| 触发器 | 什么时候 |
|---|---|
| `jump` | 离地起跳 |
| `land` | 落地 |
| `attack` | 挥手 |
| `use` | 开始使用物品 |
| `hurt` | 受伤 |
| `heal` | 回血 |
| `spawn` | 实体第一次出现在视野里 |
| `death` | 死亡 |

服务端也可以发自定义触发器：`/lantern anim trigger`、MythicMobs 的 `lanterntrigger`、插件 API。触发器名只能用小写字母、数字和 `_ . : -`。

没被消费的触发器保留 0.1 秒，相当于输入缓冲：跳跃前一瞬间按下的攻击不会丢。

## 服务端参数

客户端自己算不出来的值（职业、buff、技能状态）写成服务端参数，在 `animation/` 下任意文件的 `params` 段声明（习惯上单独放一个 `animation/params.yml`）：

```yml
params:
  class:
    type: enum
    values: [none, warrior, mage]
    default: none
    rules:
      - {value: mage, permission: rpg.class.mage}
      - {value: warrior, permission: rpg.class.warrior}
  rage: {type: number, default: 0}
  shielded: {type: bool}
```

| 字段 | 说明 |
|---|---|
| `type` | `number`（默认）/ `bool` / `enum` |
| `values` | 枚举的可选值 |
| `default` | 默认值 |
| `rules` | 自动设置规则（只对玩家）：从上往下第一条满足的生效；条件可写 `permission`、`world`、`gamemode`，同一条里全部满足才算。每秒重算一次 |

图里用 `v.class == 'mage'`、`v.rage > 50` 读取。枚举参数是字符串，只能和字符串比较。

设置途径：`/lantern anim param <目标> <参数> <值|clear>`、MythicMobs 的 `lanternparam`、插件 API。显式设置的值优先于规则；`clear` 后回到规则或默认值。参数只发给能看到这个实体的玩家，实体进入视野时自动补发。

## 继承：extends 与 override

`extends: 父图` 时，子图在父图基础上合并：

| 字段 | 合并方式 |
|---|---|
| `rig`、`clipset` | 子图写了就整体替换 |
| `clipsets` | 按名字合并；同名剪辑集里 `clips` 按键合并，`library` 覆盖 |
| `params`、`nodes` | 按名字合并，同名整体替换 |
| `layers` | 按 `name` 合并：同名就地替换，新名字追加在最后 |
| `actions` | 父图列表在前、子图在后；`-名字` 移除，`+名字` 添加 |

要改父图里某个具体节点而不重写整棵树，用 `override`：

```yml
override:
  # 首段不是图的顶层字段时，当作 nodes 下的节点名
  ground.select.12:
    select:
      - {when: "v.exhausted > 0.5", clip: "@idle_tired"}
      - {clip: "@idle", sync: gait}
  # 列表元素可以用下标，也可以用元素的 name
  layers.look.weight: "q.is_alive && !v.stunned"
```

路径按点分段，最后一段就地替换为新值；原本不存在的键按新增处理并给一条警告。

## 常见问题

| 现象 | 检查 |
|---|---|
| 某个状态一直不播 | 剪辑键有没有映射到剪辑；剪辑名和动画文件里的是否完全一致（看客户端日志「没有剪辑」） |
| 状态来回闪 | 给 `select` 或状态加 `min-time`；条件里用带滞回的参数（`delay`） |
| 走跑切换时脚步跳 | 给移动剪辑写同一个 `sync` 组 |
| 上身动作把腿也带走了 | 层加 `mask`，或检查骨架的区域划分 |
| 写了 `on:` 的转移不生效 | 改成 `trigger:`（`on` 会被 YAML 读成 `true`） |
