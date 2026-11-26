# 动画系统概览

Lantern 的玩家外观、生物模型都由同一套动画系统驱动。动画逻辑全部写在配置里：内置一张复刻原版手感的人形图，大多数情况下只要告诉它「哪段剪辑对应哪个动作」就能用；要改判定、加状态、加技能，再自己写图和动作。

## 四样东西

| 名字 | 管什么 | 写在哪 |
|---|---|---|
| 骨架（rig） | 骨骼别名、遮罩区域（上半身、下半身……） | `animation/` 下任意 yml 的 `rigs` 段 |
| 动画图（graph） | 持续的姿态：什么时候走、跑、跳、拿弓，几层怎么叠 | `graphs` 段 |
| 动作（action） | 一次性的演出：翻滚、连招、技能、受击、死亡；含伤害帧、无敌、位移、冷却 | `actions` 段 |
| 服务端参数（param） | 客户端自己算不出的值：职业、buff、技能状态 | `params` 段 |

`plugins/Lantern/animation/` 目录下的所有 `.yml`（含子目录）都会被读取，文件名随意，一个文件里可以同时写几段。首次启动会生成一份全部注释掉的 `animation/example.yml`，可以照着改。

同一类条目的 id 在所有文件里不能重复。内置定义的 id 都以 `lantern:` 开头（`lantern:humanoid`、`lantern:attack`……），自己的条目不要用这个前缀。

## 谁在什么地方算

- **客户端**：每个客户端对它看得见的每个实体本地求值动画图——移动、视角、手持物品、物品名字和 lore 都是客户端本来就知道的，所以换武器换动作零延迟，别人看你也准。
- **服务端**：下发定义和参数，决定**玩法时机**——伤害帧、无敌窗口、压制原版攻击、锁输入、冷却校验，都只在服务端的时间线上执行。客户端改了也没用。

## 给外观或模型绑定动画

`costumes.yml` 和 `entityModels.yml` 的条目里写 `animation`：

```yml
animation:
  graph: lantern:humanoid          # 用哪张图；不写默认 lantern:humanoid
  library: "animations/player/knight.animation.json"   # 剪辑所在的动画文件
  clips:                           # 图里的剪辑键 -> 动画文件里的剪辑名
    idle: 待机
    walk: 行走
    sprint: 奔跑
    jump: 跳跃
    attack_right: 右砍
    attack_left: 左砍
  rig: lantern:humanoid            # 骨架（可选）
```

- 只写 `graph` 时直接用那张图。
- 写了 `library` / `clips` / `rig` 时，Lantern 会派生一张继承该图的图，把 `clips` 填进它的默认剪辑集。不同外观共用一张图、各自给剪辑，就是这样做的。
- 没映射的剪辑键对应的状态会被跳过。例如没配 `sprint`，疾跑时就继续播走路。

`lantern:humanoid` 能用的剪辑键见[内置人形图](humanoid.md)。

## 资源文件

动画文件放在客户端资源包里，路径从 `assets/lantern/` 后面开始写：

```text
LanternPackLocal/assets/lantern/animations/player/knight.animation.json
```

- **文件名只能用英文小写、数字和 `_ . - /`**，中文文件名会被游戏拒绝。
- **剪辑名可以用中文**，那是文件内部的名字。
- 动画文件就是 Blockbench 导出的基岩版 `.animation.json`。关键帧可以写 molang 表达式（见[表达式与查询](expressions.md)）；剪辑里的 `sound_effects`、`particle_effects`、`timeline` 打点会在每个客户端本地播放。

## 改完怎么生效

1. 保存配置。
2. 执行 `/lantern reload`。定义整份推给在线玩家，客户端立即重建动画，不用重进。
3. 有问题时控制台会打出 `文件:行` 和修改建议；之后也可以用 `/lantern anim validate` 再看一遍。

写错的条目会带默认值继续用，不会因为一处笔误让整个动画系统停摆，但请把报错都处理掉。

## 调试

| 命令 | 作用 |
|---|---|
| `/lantern anim validate` | 列出动画定义的全部错误与警告（带文件和行号） |
| `/lantern anim info <目标>` | 目标用的哪张图、进行中的动作、服务端参数 |
| `/lantern anim debug [on\|off] [玩家]` | 在该玩家屏幕上打开调试叠层 |

调试叠层显示准星对准的实体（没对准时显示自己）：当前剪辑集、每层的权重与所在状态/节点、进行中的动作、参数值、还有效的触发器、测得的移动速度与离地时间、缺失的剪辑，以及最近几次状态转移。剪辑在动画文件里找不到时，客户端日志也会记一条「动画库 … 里没有剪辑 …」。

`config.yml` 里写 `animation-debug: true` 时，服务端会在控制台记录拒绝动作的原因（冷却中、不在图里……）。

`<目标>` 可以写 `self`（自己）、`near`（8 格内最近的命名生物）或玩家名。完整命令见[命令与权限](../getting-started/commands.md#动画)。

## 接下来

- [动画图](graphs.md)：剪辑集、参数、节点、层、继承
- [动作](actions.md)：按键动作、连招、伤害帧、无敌、位移、死亡演出
- [表达式与查询](expressions.md)：`q.*` 查询、`v.*` 参数、`math.*` 函数
- [内置人形图](humanoid.md)：剪辑键清单与常见改法
