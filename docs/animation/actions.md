# 动作

动作是一次性的演出：翻滚、连招、技能、受击、回血、出生、死亡。每个动作自带剪辑、时间线、玩法窗口、位移和打断规则，播放在[动画图](graphs.md)留出的动作槽里。

动作写在 `animation/` 下任意文件的 `actions` 段，再在图的 `actions` 列表里登记，这张图的实体才能做这个动作：

```yml
actions:
  roll:
    key: left_alt
    cooldown: 0.8
    when: "q.is_on_ground"
    slot: full
    priority: 50
    exclusive: true
    clip:
      by-direction: {forward: 前翻滚, backward: 后翻滚, left: 左翻滚, right: 右翻滚}
    blend: {in: 0.05, out: 0.15}
    motion: {distance: 4.0, duration: 0.5}
    windows:
      invulnerable: [0, 0.5]
      lock: {attack: [0, 0.6]}
    events:
      - {at: 0.1, sound: lantern:roll}

graphs:
  knight:
    extends: lantern:humanoid
    actions: [+roll]
```

## 时间写法

动作里所有时间都可以写成：

| 写法 | 意思 |
|---|---|
| `0.35` 或 `0.35s` | 秒 |
| `7t` | 刻（1 刻 = 0.05 秒） |
| `70%` | 剪辑进度 |

## 怎么触发

| 字段 | 说明 |
|---|---|
| `key` | 按键，写法同 `keys.yml`：`r`、`left_alt`、`ctrl+q`…… 只对玩家自己生效 |
| `trigger` | 触发器：`attack`、`use`、`hurt`、`heal`、`spawn`、`death`、`jump`、`land`，或服务端发的自定义触发器 |

两者只能写一个。都不写的动作只能由服务端发起（命令、MythicMobs、插件 API）。

`when` 是发起条件，在客户端求值，例如 `"q.is_on_ground"`、`"v.class == 'warrior'"`。

## 谁说了算：authority

| 值 | 流程 | 适合 |
|---|---|---|
| `predicted` | 发起者客户端立刻播，同时告诉服务端；服务端校验通过就转播给其他人并起时间线，不通过就让发起者撤回 | 翻滚、连招：手感要零延迟，又要服务端把关 |
| `confirmed` | 发起者只发请求，服务端放行后所有人（含发起者）一起播 | 消耗资源的技能、不能被预测的动作 |
| `server` | 只能由服务端发起 | 剧情演出、Boss 技能、死亡演出 |
| `local` | 每个客户端按自己看到的触发播放，服务端不参与 | 纯表现：挥手动画、受击抖动 |

不写时：有 `key` 或 `trigger: attack|use` 的是 `predicted`，其他触发器是 `local`，没有触发方式的是 `server`。

服务端校验 `predicted` 动作时检查：动作在玩家当前外观的图里、冷却已过、玩家没死、段号合法，再触发可取消的 `LanternActionRequestEvent`。`local` 动作没有服务端参与，`windows` 和 `server` 事件对它不生效（加载时会警告）。

## 剪辑与混合

| 字段 | 说明 |
|---|---|
| `clip` | 剪辑：`"@键"`（当前剪辑集里的）、剪辑名，或 `{by-direction: {...}}` |
| `library` | 不用图的剪辑集时，直接指定动画文件 |
| `blend` | `{in: 淡入秒数, out: 淡出秒数}`，默认 0.1 / 0.15。也可以写成 `blend-in` / `blend-out` |
| `speed` | 播放速度，默认 1 |
| `loop` | 循环播放，默认 `false` |

`by-direction` 按玩家按下的移动键选剪辑，方向有 `forward`、`backward`、`left`、`right`、`forward_left`、`forward_right`、`backward_left`、`backward_right`、`none`（没按方向键）。没写的斜向先退到 `forward` / `backward`，其余依次退到 `none`、`forward`、写了的第一个。

动作的淡出与剪辑尾段重叠：剪辑快播完时就开始交还给下层，不会播完定格一下再淡出。

## 槽与打断

| 字段 | 说明 |
|---|---|
| `slot` | 播在图的哪个动作槽里，默认 `full`。内置人形图有 `full`（全身）与 `upper`（上身，腿交给移动） |
| `priority` | 优先级，默认 0 |
| `interruptible` | 是否允许同优先级的动作顶替，默认 `true` |
| `exclusive` | 独占：播放期间其他槽里优先级不高于它的动作也不能开始，开始时把它们停掉 |

同一个槽里，新动作优先级比正在播的**低**就起不来；同级时默认顶替（旧的交叉淡出），写了 `interruptible: false` 的不让同级顶。

## 连招

`steps` 写多段，顶层字段是每段的默认值：

```yml
knight_combo:
  trigger: attack
  slot: upper
  window: 0.7
  suppress-vanilla-attack: true
  length: 0.75
  steps:
    - clip: 左砍
      cancel: 70%
      events: [{at: 0.35, server: {mm-skill: SwordDamage}}]
    - clip: 右砍
      cancel: 70%
      events: [{at: 0.35, server: {mm-skill: SwordDamage}}]
    - clip: 蓄力砍
      cancel: 90%
      branch: {use: heavy_finisher}
      events: [{at: 0.6, server: {mm-skill: HeavyDamage}}]
```

| 字段 | 说明 |
|---|---|
| `cancel` | 这一段播到哪里之后可以接下一段。`attack` / `use` 触发的默认 `70%`，其他动作默认播完 |
| `window` | 到了可接点之后多少秒内没接上，回到第一段。默认 0.6，写 0 表示永不重置 |
| `branch` | `{触发器或动作 id: 目标动作}`：在可接窗口内收到这个触发器（或按下这个动作键），转去另一个动作 |

还没到可接点时的输入会排队，到点就接，每一刀不会被下一刀腰斩。最后一段之后回到第一段。

## 位移

```yml
motion: {distance: 4.0, duration: 0.5, curve: ease_out, vertical: 0}
```

| 字段 | 说明 |
|---|---|
| `distance` | 水平位移格数，方向取按下的移动键（没按就朝正前） |
| `duration` | 位移持续秒数；不写时跟剪辑一样长 |
| `curve` | 速度曲线：`ease_out`（默认，起手最快）、`linear`、`ease_in`、`ease_in_out` |
| `vertical` | 起手时附加的竖直速度，格/秒，向上为正 |

位移只对玩家自己的角色生效，在客户端本地施加，走原版碰撞（撞墙自然停下）。动作被打断、被输入锁锁住移动、死亡或骑乘时位移立刻停止。

## 玩法窗口

```yml
windows:
  invulnerable: [0, 0.5]              # 免疫伤害
  suppress-attack: [[0, 0.2], [0.4, 0.6]]   # 取消原版近战伤害（可以写多段）
  lock: {attack: [0, 0.6], move: [0, 70%]}  # 锁输入
```

窗口只在服务端执行：服务端按自己的时间线判定，客户端改不了。`lock` 可以锁 `move`、`jump`、`sneak`、`turn`、`attack`、`use`，效果同[输入锁](../interaction/bind-and-input-lock.md)。

`suppress-vanilla-attack: true` 写在动作顶层时，整个动作期间都取消原版近战伤害，伤害交给你自己的伤害帧。

压制只针对原版左键近战：动作事件里放的 MythicMobs 技能（`mm-skill`）和命令造成的伤害照常生效，不会被一起取消。`trigger: attack` 的动作带了 `suppress-vanilla-attack` 时，玩家左键点到生物的那一下客户端就不发原版攻击、只挥手出招，每轮连招的第一下也不会漏出原版伤害。完整的普攻配方见 [MythicMobs 机制](../integrations/mythic-mechanics.md#玩家普攻连招)。

## 事件

```yml
events:
  - {at: 0.1, sound: lantern:roll, volume: 1, pitch: 1.2}
  - {at: 0.2, particle: minecraft:cloud, count: 8, spread: 0.3, speed: 0.05, locator: head}
  - {at: 0.3, camera: {action: shake, amplitude: 0.2, frequency: 10, duration: 0.2}}
  - {at: 0.3, script: "v.charged = 1"}
  - {at: 0.35, server: {mm-skill: SwordDamage}}
  - {at: 50%, command: "say %player% 出手了"}
```

**表现事件**（`sound`、`particle`、`camera`、`script`）由每个看得到这个实体的客户端各自本地执行，不经服务端：

| 类型 | 字段 |
|---|---|
| `sound` | 音效 id，`volume`、`pitch` |
| `particle` | 粒子 id（只支持无参数粒子），`count`、`spread`（散布格数）、`speed`、`locator`（写 `head` 从眼睛高度出，其他从身体中部出） |
| `camera` | 相机参数段，写法同[相机系统](../camera/camera.md)的指令；只作用于做动作的玩家本人，写了 `radius` 时范围内的玩家也跟着动 |
| `script` | 一段表达式，可以给 `v.*`、`t.*` 赋值 |

**服务端事件**（`server`，或直接写 `mm-skill` / `command`）在服务端时间线上执行：

| 字段 | 说明 |
|---|---|
| `mm-skill` | 以该实体为施法者放 MythicMobs 技能（需要装 MythicMobs） |
| `command` | 控制台执行命令；可用 `%player%`（玩家名，非玩家为 UUID）、`%entity%`（UUID）、`%x%` `%y%` `%z%`、`%world%` |
| `sound` | 在实体位置播放给附近所有人 |
| `camera` | 对附近玩家广播相机指令（`radius` 默认 16） |

**按百分比写的服务端事件需要知道剪辑长度**。服务端没有动画文件：给动作写 `length: 秒数`，或者等客户端第一次播完回报长度（之后会记住）。在那之前百分比事件不会触发，控制台会提示一次。

剪辑本身在 Blockbench 里打的 `sound_effects`、`particle_effects`、`timeline` 也会在每个客户端本地播放，不用在这里重复写。

## 冷却与收尾

| 字段 | 说明 |
|---|---|
| `cooldown` | 冷却秒数。客户端和服务端各记一份，服务端那份说了算 |
| `length` | 剪辑长度提示（秒），供服务端时间线使用 |
| `on-finish` | 播完之后接另一个动作的 id；写 `kill` 表示播完处死（死亡演出用） |

## 受击、回血、死亡

这些也是动作，玩家和生物都能用：

```yml
boss_hurt:
  trigger: hurt
  when: "q.is_alive"
  slot: full
  priority: -10
  clip: "@hurt"

boss_death:
  trigger: death
  authority: server
  slot: full
  priority: 1000
  clip: "@death"
  on-finish: kill
```

**死亡演出**：图里有 `trigger: death`、`authority: server`、`on-finish: kill` 的动作时，受到致命伤害的实体不会立刻死——服务端取消这次伤害，让它无敌、停掉 AI，播完死亡动作再真正处死（最多等 15 秒）。原版尸体 20 刻就消失，长死亡动画靠这个才播得完。

## 服务端怎么发起

| 途径 | 写法 |
|---|---|
| 命令 | `/lantern anim action <目标> <动作> [段]`、`/lantern anim clip <目标> <剪辑> [动画库] [loop\|once]` |
| MythicMobs | `lanternaction{id=动作}`、`lanternanim{clip=剪辑}`，见 [MythicMobs 机制](../integrations/mythic-mechanics.md) |
| 插件 API | `ActionAuthority.play(entity, "动作")`、`playClip`、`stop`、`pause`、`resume`、`seek`、`setSpeed`、`trigger` |

服务端可以让任何实体播任何动作，不受图的 `actions` 列表限制。`/lantern anim stop|pause|resume|seek` 控制进行中的动作。

临时剪辑（`anim clip`、`lanternanim`）播在图里的第一个动作槽里，优先级 100。

## 给插件开发者

Bukkit 事件（包 `org.lantern.animation`）：

| 事件 | 时机 |
|---|---|
| `LanternActionRequestEvent` | 玩家发起 `predicted` / `confirmed` 动作，可取消（取消后发起者撤回） |
| `LanternActionStartEvent` | 动作在服务端开始 |
| `LanternActionFinishEvent` | 正常播完 |
| `LanternActionInterruptEvent` | 被顶替、被停止 |

`ActionAuthority.isInvulnerable(uuid)`、`isAttackSuppressed(uuid)` 查询当前窗口；`ParamService.set(entity, 参数, 值)` 设置服务端参数。

## 常见问题

| 现象 | 检查 |
|---|---|
| 按键没反应 | 动作有没有登记在玩家当前外观的图的 `actions` 里；`when` 条件；冷却；输入锁有没有锁住 `move` |
| 自己能播、别人看不到 | 动作是不是 `local`；服务端是否拒绝了（`config.yml` 写 `animation-debug: true` 看原因） |
| 伤害帧不触发 | 事件要写在 `server` 里；`local` 动作没有服务端事件；百分比时间要给 `length` |
| 翻滚期间还是会受伤 | `invulnerable` 窗口的时间；动作是否被服务端拒绝 |
| 连招总回到第一刀 | `window` 太短；`cancel` 太晚 |
| 加载时报「图里没有动作槽」 | 动作的 `slot` 要在图的层里有对应的 `slot:` |
