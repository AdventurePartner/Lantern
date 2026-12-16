# Lantern MythicMobs 机制指南

> Lantern 向 MythicMobs 注册的自定义机制：`lanternaction`（播动作）、`lanternanim`（播剪辑）、`lanternparam`（动画参数）、`lanterntrigger`（动画触发器）、`lanterncam`（相机演出）、`lanternlock`（输入锁）、`lanternbind`（载体绑定）、`lanternimage`（挂世界图片）、`lanternimagevar`（实体变量）。
> 前置：服务端安装 MythicMobs 5.x（softdepend，未安装时插件正常加载、机制不可用）。启动日志出现
> `MythicMobs integration enabled (mechanics: lanternaction / laction, lanternanim / lanim, lanternparam / lparam, lanterntrigger / ltrigger, lanterncam, lanternlock / llock, lanternbind / lbind, lanternimage / limage, lanternimagevar / limagevar)` 即注册成功。

通用约定：

- 全部机制都是**目标实体机制**（ITargetedEntitySkill），目标由 MythicMobs targeter 决定——`@Self`、`@Trigger`、`@PlayersInRadius{r=10}`、`@NearestPlayer{r=20}` 等全部可用；
- 动画四个机制、`lanternbind` 与两个世界图片机制作用于**任意实体**（玩家看整替外观的动画图，生物按 entityModels.yml 的 `name` 匹配）；`lanterncam`/`lanternlock` 仅对**玩家**生效（非玩家目标自动跳过该目标）；
- 技能可能在异步线程执行，机制内部已调度回主线程；
- 参数写法 `参数=值`，别名见各表；未写的参数用默认值。

---

## 1. lanternaction（播动作，别名 laction）

让目标播一个[动作](../animation/actions.md)。动作的伤害帧、无敌窗口、锁输入、服务端事件都会按动作定义在服务端执行。

```yaml
skills:
  - lanternaction{id=boss_slam} @Self
  - lanternaction{id=roll;dir=backward} @Self
  - lanternaction{id=boss_slam;stop=true} @Self     # 停止
```

| 参数 | 别名 | 默认 | 说明 |
|---|---|---|---|
| `id` | `action`、`a` | （必填） | 动作 id |
| `step` | | 0 | 从第几段开始（连招） |
| `direction` | `dir` | none | 方向，影响 `by-direction` 剪辑与位移方向 |
| `stop` | `remove`、`r` | false | true = 停止这个动作 |

服务端可以让任何实体播任何动作，不要求动作在它的图的 `actions` 里。

---

## 2. lanternanim（播剪辑，别名 lanim）

不写动作定义、直接让目标播一段剪辑（临时动作），适合一次性的技能演出。

```yaml
skills:
  - lanternanim{clip=咆哮} @Self
  - lanternanim{clip=剑仙神剑极阵;file=animations/player/sword_immortal.animation.json;in=0.1} @Self
  - lanternanim{clip=蓄力;mode=loop} @Self
  - lanternanim{clip=蓄力;stop=true} @Self      # 停止这段
  - lanternanim{pause=true} @Self               # 暂停目标全部动作
  - lanternanim{seek=1.5} @Self                 # 跳转到 1.5 秒
```

| 参数 | 别名 | 默认 | 说明 |
|---|---|---|---|
| `clip` | `c`、`anim`、`a` | （必填，除非只做 seek / pause） | 剪辑名 |
| `file` | `lib` | 目标当前剪辑集的动画文件 | 剪辑所在的动画文件，相对客户端 `assets/lantern/`。**给玩家放技能动画建议写上**：不写就从玩家当前剪辑集里找，剪辑集随手持物品切换，换个物品就找不到了 |
| `slot` | `s` | 图里第一个动作槽 | 播在哪个动作槽 |
| `mode` | `m` | once | `once` 播一遍 / `loop` 循环到停止 |
| `priority` | `pr` | 100 | 优先级，低于正在播的动作时起不来 |
| `speed` | `sp` | 1.0 | 播放速度 |
| `in` / `out` | | 0.25 | 淡入 / 淡出秒数 |
| `stop` | `remove`、`r` | false | true = 停止这段剪辑；不写 clip 时停止全部动作 |
| `seek` | `sk` | | 跳转到第几秒 |
| `pause` | `p` | | true 暂停 / false 恢复 |

需要伤害帧、无敌、冷却时，写成动作再用 `lanternaction`。

---

## 2.1 lanternparam（动画参数，别名 lparam）

设置目标的[服务端动画参数](../animation/graphs.md#服务端参数)，动画图里用 `v.名字` 读取。

```yaml
skills:
  - lanternparam{k=phase;v=2} @Self
  - lanternparam{k=enraged;v=true} @Self
  - lanternparam{k=phase;v=} @Self       # 空值 = 清除，回到规则或默认值
```

| 参数 | 别名 | 说明 |
|---|---|---|
| `k` | `key` | 参数名，必须在 `animation/` 的 `params` 段或图的 `params` 里声明过 |
| `v` | `value` | 值：数字参数写数字，布尔参数写 `true` / `false`，枚举参数写声明过的取值；空值清除 |

值不合法时控制台会给出原因。参数只发给能看到这个实体的玩家，进入视野时自动补发。

---

## 2.2 lanterntrigger（动画触发器，别名 ltrigger）

给目标发一个[触发器](../animation/graphs.md#触发器)：图里 `trigger:` 写了它的状态转移、`trigger:` 写了它的动作都会响应。

```yaml
skills:
  - lanterntrigger{t=enrage} @Self
```

| 参数 | 别名 | 说明 |
|---|---|---|
| `t` | `trigger` | 触发器名（小写字母、数字和 `_ . : -`） |

---

## 3. lanterncam（相机演出）

对目标玩家下发相机指令。**目标选择交给 MythicMobs targeter**，常用写法：

| 写法 | 目标 |
|---|---|
| `@Trigger` | 触发者本人（被打/进入范围的玩家） |
| `@PlayersInRadius{r=10}` | 施法者周围 10 格玩家 |
| `@PlayerTargetsInRadius{r=16}` | 每个目标周围的玩家（群怪分摊） |
| `@NearestPlayer{r=20}` / `@PlayersOnServer` | 就近玩家 / 全服 |

### 3.1 通用参数

| 参数 | 默认 | 说明 |
|---|---|---|
| `action` (`a`) | shake | 见下表 |
| `duration` (`d`) | 0 | lock/watch 的持续秒；0 = 直到 unlock/clear |
| `smooth` (`s`) | 0.3 | lock/watch 的平滑过渡秒 |
| `sync` | false | lock 时同时写回玩家真实朝向（他人可见转头） |
| `x`/`y`/`z` | 0 | 坐标；lock/watch 默认**相对目标实体**，`relative=false` 时为世界绝对坐标 |
| `amplitude` (`amp`) | 0.3 | shake 幅度（格，服务端钳 ≤0.5） |
| `frequency` (`freq`) | 8 | shake 频率（Hz，钳 0.1-30） |
| `shake-duration` (`sdur`) | 0.5 | shake 时长秒 |
| `decay` | true | shake 是否线性衰减 |
| `value` (`v`) | （无） | fov 度数；**不写 = 恢复玩家 FOV** |
| `transition` (`t`) | 1.0 | fov 过渡秒 |
| `pitch` (`p`) / `yaw` / `roll` (`r`) | 0 | offset 朝向偏移（度） |
| `id` | （必填） | path 引用的运镜存档（plugins/Lantern/cameraPaths/） |
| `speed` | 1.0 | path 播放倍速 |
| `lookentity` (`look`) | true | watch 时看向目标实体；false 时看向目标 + lookx/looky/lookz 偏移点 |

### 3.2 action 一览

```yaml
# 震屏（默认动作，可省 action=shake）
- lanterncam{amplitude=0.4;sdur=0.8} @PlayersInRadius{r=10}

# 锁定视角看向目标上方 2 格（相对坐标），3 秒后自动恢复，他人可见转头
- lanterncam{a=lock;y=2;sync=true;d=3} @Trigger

# 锁定到绝对坐标
- lanterncam{a=lock;relative=false;x=100;y=70;z=-200;d=5} @Trigger

# 视角跟随目标实体（审讯/对视演出）
- lanterncam{a=lockentity;s=0.5;d=4;sync=true} @Trigger

# 解除锁定
- lanterncam{a=unlock} @Trigger

# 临时广角 0.5 秒过渡（演出发力感）；不带 value 则恢复
- lanterncam{a=fov;v=110;t=0.5} @Trigger

# 朝向歪斜叠加
- lanterncam{a=offset;pitch=10;yaw=15;t=1} @Trigger

# 播放打点运镜（Boss 登场）
- lanterncam{a=path;id=boss_intro;speed=1} @PlayersInRadius{r=16}

# 相机飞到目标旁 (6,3,6) 观察目标 3 秒后自动回程
- lanterncam{a=watch;x=6;y=3;z=6;d=3} @Trigger

# 清空该玩家全部演出状态（不动越肩设置）
- lanterncam{a=clear} @Trigger
```

### 3.3 编排示例：Boss 技能链混排

```yaml
怒吼:
  cooldown: 12
  skills:
    - lanternaction{id=咆哮} @Self
    - lanterncam{a=fov;v=105;t=0.6} @PlayersInRadius{r=14}
    - lanterncam{a=lock;y=1.5;d=2.5;sync=true} @PlayersInRadius{r=14}
    - delay{t=10}
    - lanterncam{amp=0.35;freq=9;sdur=0.7} @PlayersInRadius{r=14}
```

（动作的事件负责音效/命中判定，lanterncam 负责玩家观感，两者按各自时间轴叠加。）

---

## 3.5 lanternlock（输入锁，别名 llock）

一段时间内压住目标玩家的输入。受击硬直、施法前摇、演出期间不许乱跑，都用它。

```yaml
skills:
  - lanternlock{actions=move,jump;time=2000} @Self
  - lanternlock{actions=move;time=3500} @PlayersInRadius{r=16}
```

| 参数 | 别名 | 默认 | 说明 |
|---|---|---|---|
| `actions` | `a` | move | 逗号组合：`move` / `jump` / `sneak` / `turn` / `attack` / `use` |
| `time` | `t` | 1000 | 毫秒。经验值 = 动画时长 + 一点余量 |

压制发生在客户端（输入本来就产生于客户端），不是服务端把人拽回来，所以没有橡皮筋。
多个来源按并集生效、各自到期——受击硬直不会被同时存在的施法前摇提前解掉。

典型的受击硬直是三层叠加：受击动画 + 输入锁 + 防重复施放条件。

```yaml
重击:
  skills:
    - lanternanim{clip=重击} @Self
    - lanternlock{actions=move,turn;time=1200} @Self
    - damage{a=20} @PlayersInRadius{r=4}
```

锁的时长要和动画对齐时，也可以把锁写进动作的 `windows.lock`，由动作时间线负责。

完整说明见[载体绑定与输入锁](../interaction/bind-and-input-lock.md)。

---

## 3.6 lanternbind（载体绑定，别名 lbind）

把一只实体渲染到另一只实体身上。绑定只改渲染，载体的服务端坐标、碰撞、AI 都不动。

```yaml
挂个杯子:
  Skills:
  - summon{type=杯子载体;amount=1;r=0;onsummonskill=杯子绑定} @Self

杯子绑定:
  Skills:
  - lanternbind{as=host;offset=0.4,1.3,0.2;rotate=true;duration=0}
```

| 参数 | 别名 | 默认 | 说明 |
|---|---|---|---|
| `as` | `role` | follower | `follower` = caster 是载体、target 是宿主；`host` = 反过来 |
| `offset` | `o` | 0,0,0 | `rotate=true` 时是宿主朝向的局部坐标（x=右 y=上 z=前） |
| `rotate` | `r` | true | 载体整体 yaw 跟随宿主 |
| `visible` | `v` | false | 宿主脱离视野时载体仍渲染 |
| `duration` | `d` | 0 | 毫秒，0 = 直到宿主或载体消失 |

用 `summon` 的 `onsummonskill` 回调而不是 `cmd` + `<target.uuid>`：回调把刚召唤出来的
实体直接设成技能目标，不经字符串替换，也不需要 `delay` 等实体落地。占位符那条路
在 targeter 落空时会把字面量原样发出去，绑定静默失效。

完整说明见[载体绑定与输入锁](../interaction/bind-and-input-lock.md)。

---

## 3.7 lanternimage（挂世界图片，别名 limage）

把 `worldImages.yml` 的图片模板挂在目标身上，做怪物头顶称号、血量文字。图片一直跟着
实体走，怪物死亡或消失后自动撤下。

```yaml
骷髅王:
  Type: WITHER_SKELETON
  Skills:
  - lanternimage{slot=title;template=boss_title;text="§c<caster.name> §f%hp%"} @Self ~onSpawn
  - lanternimagevar{key=hp;value="<caster.hp>"} @Self ~onSpawn
  - lanternimagevar{key=hp;value="<caster.hp>"} @Self ~onDamaged
```

| 参数 | 别名 | 默认 | 说明 |
|---|---|---|---|
| `slot` | `s` | title | 槽位名；同一槽位再挂一次就是替换 |
| `template` | `t` | — | `images` 里的模板名，`remove=true` 时不用写 |
| `text` | — | 模板的 text | 覆盖模板的文字，支持 MM 占位符；文字里的 `%键%` 取实体变量 |
| `remove` | — | false | `true` = 撤下这个槽位 |

## 3.8 lanternimagevar（实体变量，别名 limagevar）

设置目标身上的变量，挂在它身上的图片文字里的 `%键%` 会换成这个值。只改变量不重发图片，
配合 `~onDamaged`、`~onTimer` 等触发器就是动态刷新。

| 参数 | 别名 | 默认 | 说明 |
|---|---|---|---|
| `key` | `k` | — | 变量名，不能带空格和 `%` |
| `value` | `v` | 空 | 变量值，支持 MM 占位符；空值 = 删除该变量。目标是玩家时，值里的 PlaceholderAPI 变量也按该玩家解析 |

模板写法、变量规则与命令见[世界图片 · 挂在实体上](../world/world-images.md#挂在实体上头顶称号)。

---

## 4. 机制还是动作事件，怎么选

| 场景 | 推荐 |
|---|---|
| 动画播到固定时间必然发生（伤害、音效、震屏、命令） | 写在[动作](../animation/actions.md#事件)的 `events` 里，任何途径播这个动作都带效果 |
| 条件/时机由 MM 技能逻辑决定（冷却、血量、随机、targeter 圈定） | MM 技能里用 lanternaction / lanterncam / lanternparam 等机制 |
| 动作的伤害帧要放 MM 技能 | 动作事件写 `server: {mm-skill: 技能名}`，以该实体为施法者释放 |

### 玩家普攻连招

玩家普攻用 Lantern 动作管「什么时候」（左键出招、连招段数、接招间隔、伤害帧），MM 技能管「打中之后怎样」（伤害、范围、特效）：

```yaml
# plugins/Lantern/animation/warrior.yml
actions:
  warrior_combo:
    trigger: attack                # 左键
    slot: upper
    window: 0.7                    # 可接下一刀之后 0.7 秒没接上，回到第一刀
    suppress-vanilla-attack: true  # 原版近战伤害全部取消，伤害只来自 MM
    steps:
      - {clip: attack1, cancel: 70%, events: [{at: 0.30, server: {mm-skill: warrior_hit_1}}]}
      - {clip: attack2, cancel: 70%, events: [{at: 0.30, server: {mm-skill: warrior_hit_2}}]}
      - {clip: attack3, cancel: 90%, events: [{at: 0.45, server: {mm-skill: warrior_hit_3}}]}
graphs:
  warrior:
    extends: lantern:humanoid
    actions: [-lantern:attack, +warrior_combo]
```

```yaml
# plugins/MythicMobs/Skills/warrior.yml
warrior_hit_1:
  Skills:
  - damage{a=6} @EntitiesInCone{a=100;r=3.5}
  - sound{s=entity.player.attack.sweep;p=1.2} @Self
```

- `cancel` 是这一段播到哪里可以接下一段，决定出刀节奏；`window` 决定停手多久回到第一刀
- 伤害帧 `at` 按剪辑里挥砍到位的那一帧填；写秒数不需要 `length`
- `EntitiesInCone` 默认只选活体、不含施法者；`r` 一定要写（默认 16 格）
- 改完动作 `/lantern reload`，改完技能 `/mm reload`

为什么不在 MM 技能里用 `lanternaction` 驱动普攻：MM 收不到玩家的左键（`~onAttack` 这类触发器是给怪物用的），而且服务端发起的动作要等一个往返才回到攻击者自己的屏幕上；`trigger: attack` 的动作在客户端当帧就出招，伤害帧由服务端时间线准时触发。

## 5. 排查

- 启动日志无 `MythicMobs integration enabled` → MM 未装或加载顺序问题（装了 MM 后首次启动需再重启一次）；
- `lanternaction` / `lanternanim` 无反应 → 实体自定义名与 entityModels.yml `name` 不一致（去色后必须完全相同）；剪辑名在动画文件里找不到（看客户端日志）；动作 id 不存在（看服务端警告）；
- `lanternparam` 报参数没有声明 → 先在 `animation/` 的 `params` 段声明；
- `lanterncam{a=path}` 无反应 → 存档不存在或关键帧不足 2 个，看服务端日志 warning；
- `lanternlock` 无反应 → 目标不是玩家，或客户端 mod 版本过旧（老客户端会跳过未知包号）；
- `lantern bind` 报实体不存在 → summon 后没给 `delay`，召唤当帧实体还没落进实体表；
- 参数改了动画没变 → 图里用 `v.名字` 读；`/lantern anim debug` 打开调试叠层看参数值。
