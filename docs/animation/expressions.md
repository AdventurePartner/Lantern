# 表达式与查询

图的条件、速度、权重，动作的 `when`，参数的 `expr`，动画文件里的关键帧，都可以写表达式。语法是基岩版 molang 的子集，所有客户端用同一个解析器，行为一致；服务端加载配置时也用它检查，写错了会在 `/lantern reload` 时报出具体位置。

## 语法

| 写法 | 说明 |
|---|---|
| `1`、`2.5`、`.5`、`1e3` | 数字 |
| `'sword'` | 字符串，单引号 |
| `+ - * /` | 四则运算 |
| `< <= > >= == !=` | 比较，结果是 1 或 0 |
| `&& \|\| !` | 逻辑与、或、非 |
| `条件 ? 甲 : 乙` | 三元 |
| `v.甲 ?? 乙` | 参数甲还没有值（服务端没设置过）时取乙；左边不是 `v.*` 时总是取左边 |
| `( )` | 括号 |
| `t.x = 1; t.y = t.x + 1; return t.y;` | 多语句：`;` 分隔，`return` 返回 |

- 名字不区分大小写，`query.` / `q.`、`variable.` / `v.`、`temp.` / `t.` 等价。
- 不支持循环（`loop`、`for_each`、`break`、`continue`）。
- 条件里 0 是假，非 0 是真。
- 字符串只能比较是否相等，不能参与运算，也不能和数字比较。

## 三种名字

| 前缀 | 是什么 |
|---|---|
| `q.名字` | 引擎内置查询，只读（下表） |
| `v.名字` | 参数：图里声明的派生参数、服务端参数 |
| `t.名字` | 临时变量，只在这一条表达式里有效 |

图和动作里用到的 `v.*` 必须先声明（图的 `params`，或 `animation/` 下的 `params` 段），拼错会在加载时报「未声明的参数」并给出最接近的名字。查不到的 `q.*` 和 `math.*` 在配置里直接报错；在动画文件的关键帧里只记警告、按 0 处理（第三方资产常引用 Lantern 没有的基岩版查询）。

只有状态的 `enter` / `exit` 和动作的 `script` 事件可以给 `v.*` 赋值，条件、速度、权重里不行。

## 查询

### 移动

按实际位移测量，远处的实体和其他玩家同样准确。

| 查询 | 说明 |
|---|---|
| `q.is_moving` | 是否在水平移动 |
| `q.ground_speed` | 水平速度，格/秒（走路约 4.3，疾跑约 5.6） |
| `q.vertical_speed` | 垂直速度，格/秒，向上为正 |
| `q.forward_speed` | 沿身体朝向的速度，后退为负 |
| `q.strafe_speed` | 横向速度，向右为正 |
| `q.is_on_ground` | 是否在地面 |
| `q.air_time` | 离地秒数，在地面为 0 |
| `q.distance_moved` | 累计水平移动距离（别名 `q.modified_distance_moved`） |
| `q.modified_move_speed` | 步行速度归一化 0~1 |

### 姿态

| 查询 | 说明 |
|---|---|
| `q.is_sneaking` | 潜行 |
| `q.is_sprinting` | 疾跑 |
| `q.is_in_water` | 在水中 |
| `q.is_riding` | 骑乘 |
| `q.is_flying` | 能力飞行（创造模式飞行等） |
| `q.is_climbing` | 在梯子、藤蔓上 |
| `q.is_gliding` | 鞘翅滑翔 |

### 生命

| 查询 | 说明 |
|---|---|
| `q.is_alive` | 是否存活 |
| `q.health` / `q.max_health` | 生命值 / 最大生命值 |
| `q.hurt_time` | 受击红闪剩余刻数 |
| `q.death_ticks` | 死亡后经过的刻数 |
| `q.is_baby` | 幼年 |
| `q.scale` | 实体缩放 |

### 视角

| 查询 | 说明 |
|---|---|
| `q.pitch` | 视角俯仰，度，低头为正（别名 `q.head_x_rotation`） |
| `q.yaw` | 头相对身体的偏航，度（别名 `q.head_y_rotation`） |
| `q.body_y_rotation` | 身体朝向，度 |
| `q.yaw_speed` | 本帧偏航变化，度 |

### 手持与使用

| 查询 | 说明 |
|---|---|
| `q.mainhand_type` | 主手物品类别：`'sword'` `'axe'` `'pickaxe'` `'shovel'` `'hoe'` `'bow'` `'crossbow'` `'shield'` `'trident'` `'mace'` `'item'` `'none'` |
| `q.offhand_type` | 副手物品类别，取值同上 |
| `q.mainhand_id` / `q.offhand_id` | 物品 id，如 `'minecraft:diamond_sword'` |
| `q.item_name_has('文本')` | 主手物品显示名（去掉颜色）包含该文本 |
| `q.item_lore_has('文本')` | 主手物品任意一行 lore（去掉颜色）包含该文本 |
| `q.offhand_name_has('文本')` / `q.offhand_lore_has('文本')` | 副手同上 |
| `q.is_using_item` | 是否正在使用物品（拉弓、举盾、进食） |
| `q.using` | 使用动作：`'bow'` `'crossbow'` `'shield'` `'eat'` `'drink'` `'spear'` `'other'` `'none'` |
| `q.using_main_hand` | 正在使用的是否为主手 |
| `q.use_time` | 本次使用已持续秒数 |
| `q.swing_progress` | 挥手进度 0~1 |

物品名字和 lore 在客户端读取，按物品变化缓存，可以放心在每帧求值的条件里用。

### 图状态

| 查询 | 说明 |
|---|---|
| `q.state_time` | 所在状态已持续秒数（状态机转移条件里用） |
| `q.state_progress` | 所在状态主剪辑的播放进度 0~1 |
| `q.in_state('层', '状态')` | 某层的状态机是否处于某状态 |
| `q.layer_state_time('层')` | 某层状态机当前状态已持续秒数 |
| `q.layer_weight('层')` | 某层当前合成权重 0~1 |
| `q.is_acting` | 是否有动作在播 |
| `q.action_active('动作')` | 某动作是否在播 |
| `q.action_time('动作')` | 某动作已播放秒数，没在播为 -1 |

### 时间

| 查询 | 说明 |
|---|---|
| `q.anim_time` | 当前剪辑已播放秒数（关键帧里用） |
| `q.delta_time` | 本帧经过的秒数 |
| `q.life_time` | 实体存在秒数 |
| `q.time_stamp` | 世界游戏刻 |
| `q.time_of_day` | 一天中的时刻 0~1 |
| `q.day` | 世界天数 |

## math 函数

三角函数的输入输出都是**角度**（与基岩版一致）。

| 函数 | 说明 |
|---|---|
| `math.abs(x)` `math.sign(x)` `math.copy_sign(a, b)` | 绝对值、符号、取 b 的符号 |
| `math.floor(x)` `math.ceil(x)` `math.round(x)` `math.trunc(x)` | 取整 |
| `math.min(a, b)` `math.max(a, b)` `math.clamp(x, 下限, 上限)` | 大小 |
| `math.mod(a, b)` `math.pow(a, b)` `math.sqrt(x)` `math.exp(x)` `math.ln(x)` | 运算 |
| `math.sin(度)` `math.cos(度)` `math.asin(x)` `math.acos(x)` `math.atan(x)` `math.atan2(y, x)` | 三角 |
| `math.lerp(a, b, t)` `math.inverse_lerp(a, b, x)` `math.lerprotate(a, b, t)` | 插值（`lerprotate` 走最短角度） |
| `math.min_angle(度)` | 规整到 -180~180 |
| `math.hermite_blend(t)` | 3t² − 2t³ |
| `math.pi` | 圆周率 |
| `math.random(a, b)` `math.random_integer(a, b)` | 随机数 |
| `math.die_roll(次数, a, b)` `math.die_roll_integer(次数, a, b)` | 掷骰求和 |
| `math.ease_in_quad(起, 止, t)` 等 | 缓动：`ease_in_` / `ease_out_` / `ease_in_out_` 加 `quad` `cubic` `quart` `quint` `sine` `expo` `circ` `back` |

## 报错长什么样

```text
错误 animation/knight.yml:23（graphs.knight.nodes.ground.select[2].when）：未知的 q.ground_sped（第 1 个字符）：▶q.ground_sped > 1
```

`文件:行` 定位到配置，括号里是条目路径，最后的 `▶` 标出出错的位置。
