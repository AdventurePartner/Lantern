# 命令与权限

所有功能都从 `/lantern` 一个入口进。游戏里执行 `/lantern help` 可以看到按板块分组、按权限过滤后的命令总览，每条都可以点击直接填入聊天框。

## 权限节点

除 `help` 外每个子命令都有独立权限节点，默认全部只对 OP 开放。给玩家开放某个功能时授对应节点即可：

| 权限 | 管哪些命令 |
|---|---|
| `lantern.reload` | `/lantern reload` |
| `lantern.open` | `/lantern open` |
| `lantern.uisend` | `/lantern uisend` |
| `lantern.give` | `/lantern give` |
| `lantern.anim` | `/lantern anim` |
| `lantern.skill` | `/lantern skill` |
| `lantern.camera` | `/lantern cam`、`/lantern campath` |
| `lantern.costume` | `/lantern costume` |
| `lantern.wardrobe` | `/lantern wardrobe` |
| `lantern.bind` | `/lantern bind`、`unbind`、`binds` |
| `lantern.lock` | `/lantern lock`、`unlock` |
| `lantern.image` | `/lantern image` |
| `lantern.*` | 以上全部（父节点） |

没权限的子命令不会出现在 Tab 补全和 `help` 列表里。

## 基础

| 命令 | 效果 |
|---|---|
| `/lantern reload` | 重新读取所有 Lantern 配置，并推送给在线玩家 |
| `/lantern open <界面名> [玩家]` | 给自己（或指定玩家）打开一个弹出界面 |
| `/lantern uisend <玩家> <界面名> <事件名> [JSON]` | 给玩家客户端的[界面脚本](../ui/scripting.md#与服务端通信)发一条消息，脚本里用 `server.on(事件名, ...)` 接收 |
| `/lantern give <方块名> [玩家] [数量]` | 给自己（或指定玩家）自定义方块物品，数量限制在 1 到 64 |
| `/lantern wardrobe [玩家]` | 打开衣柜界面，玩家在里面自己挑外观（见[衣柜](../player/wardrobe.md)） |

## 动画

`<目标>` 写 `self`（自己）、`near`（执行者 8 格内最近的已命名生物）或玩家名。控制台只能写玩家名。

| 命令 | 效果 |
|---|---|
| `/lantern anim action <目标> <动作> [段]` | 让目标播一个[动作](../animation/actions.md)（含伤害帧、无敌等窗口），可指定从第几段开始 |
| `/lantern anim clip <目标> <剪辑> [动画库] [loop\|once]` | 直接播一段剪辑；不写动画库时用目标当前剪辑集的库，默认播一遍 |
| `/lantern anim stop <目标> [动作]` | 停止某个动作，不写就停止全部 |
| `/lantern anim pause <目标>` | 暂停目标进行中的动作 |
| `/lantern anim resume <目标>` | 恢复 |
| `/lantern anim seek <目标> <秒数>` | 跳转动作时间轴 |
| `/lantern anim param <目标> <参数> <值\|clear>` | 设置[服务端动画参数](../animation/graphs.md#服务端参数)，`clear` 清除 |
| `/lantern anim trigger <目标> <触发器>` | 给目标发一个动画[触发器](../animation/graphs.md#触发器) |
| `/lantern anim info <目标>` | 查看目标用的图、进行中的动作、无敌与压制状态 |
| `/lantern anim validate` | 列出动画定义的全部错误与警告（带文件和行号） |
| `/lantern anim debug [on\|off] [玩家]` | 开关该玩家客户端的动画调试叠层 |
| `/lantern skill <玩家> <技能名>` | 对玩家施放 MythicMobs 技能（需装 MythicMobs） |

## 相机

| 命令 | 效果 |
|---|---|
| `/lantern cam ...` | 越肩管理与演出指令（锁定、震屏、FOV、运镜等） |
| `/lantern campath ...` | 打点运镜的录制与预演 |

完整参数见[相机系统](../camera/camera.md)。

## 装扮

| 命令 | 效果 |
|---|---|
| `/lantern costume equip <玩家> <槽位> <装扮ID>` | 给玩家装备外观；槽位 `full_body` / `back` / `tail` / `head` / `effect` |
| `/lantern costume unequip <玩家> [槽位]` | 卸下外观，不带槽位 = 全部 |

玩家自己挑选外观用[衣柜](../player/wardrobe.md)更方便。

## 载体与输入

| 命令 | 效果 |
|---|---|
| `/lantern bind <宿主UUID> <载体UUID> [x y z] [rotate] [visible] [毫秒]` | 把载体渲染到宿主身上（宿主在前） |
| `/lantern unbind <载体UUID>` | 解除绑定 |
| `/lantern binds` | 列出当前全部绑定 |
| `/lantern lock <玩家> <动作,动作> <毫秒>` | 压住玩家输入（`move`/`jump`/`sneak`/`turn`/`attack`/`use`） |
| `/lantern unlock <玩家>` | 解除玩家的全部输入锁 |

这两组主要用来手工排查；技能里请用对应的 MythicMobs 机制，见[载体绑定与输入锁](../interaction/bind-and-input-lock.md)。

## 世界图片

| 命令 | 效果 |
|---|---|
| `/lantern image text <内容> [缩放]` | 在自己头顶 1 格生成文字图片，3 秒后消失 |
| `/lantern image texture <贴图路径> [边长]` | 在自己头顶生成贴图图片，3 秒后消失 |
| `/lantern image spawn <模板名>` | 按 `worldImages.yml` 的模板生成，3 秒后消失 |
| `/lantern image damage [样式] [数值]` | 在视线前方预览伤害数字样式（`damage.styles`） |
| `/lantern image clear` | 清空自己客户端上的全部世界图片 |
| `/lantern image attach <玩家\|UUID> <槽位> <模板> [文字]` | 把模板图片挂在实体身上（头顶称号），周围玩家都看得到 |
| `/lantern image detach <玩家\|UUID> [槽位]` | 撤下一个槽位，不写槽位撤下全部 |
| `/lantern image var <玩家\|UUID> <键> [值]` | 设置实体变量（文字里的 `%键%`），不写值删除 |
| `/lantern image info <玩家\|UUID>` | 查看实体身上的挂载与变量 |

`text` / `texture` / `spawn` / `damage` / `clear` 只发给执行者本人，不影响其他玩家；
`attach` 等挂载命令是给所有人看的。详见[世界图片](../world/world-images.md)。
