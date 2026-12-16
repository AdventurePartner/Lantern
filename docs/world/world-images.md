# 世界图片

世界图片写在 `plugins/Lantern/worldImages.yml`。

世界图片是在游戏世界里画的贴图面片或文字：可以跟随某个玩家、跟随某个实体，
也可以钉在固定坐标；支持始终面向观察者或固定朝向（yaw/pitch）、缩放、
第一人称是否可见、穿墙显示，以及关键帧动画。内置的三个动画开箱即用，
服主也可以在同一个文件里写自己的动画。

修改配置后在游戏里执行 `/lantern reload`，会推送给所有在线玩家。

## 伤害数值

`damage` 段不用做任何事就有效果：所有对生物的最终伤害会在受害者头顶
弹出文字数字（弹出放大、上浮、淡出）。装了属性插件、想按暴击、回血分别显示时，
由属性插件调用 Lantern 的接口，见下面「属性插件接入」。

```yml
damage:
  enabled: true
  format: "%.0f"
  digits: ""
  color: "#FF5555"
  shadow: true
  min-damage: 0.5
  merge-ms: 250
  radius: 48
  first-person: false
  scale: 1.0
  size: 0.4
  animation: damage_pop
  styles:
    crit:
      format: "%.0f!"
      color: "#FFAA00"
      scale: 1.5
    heal:
      format: "+%.0f"
      color: "#55FF55"
      animation: float_up
```

`styles` 以外的设置是默认样式 `normal`，Lantern 自己弹的数字都用它。

| 设置名 | 怎么填 |
|---|---|
| `enabled` | Lantern 自己监听伤害、弹 `normal` 数字的开关。关掉后经接口显示的数字照常工作 |
| `format` | 数值格式，Java 格式串。`"%.0f"` 是整数，`"%.1f"` 保留一位小数 |
| `digits` | 用图片当数字，见下面「用图片当伤害数字」。空着就是原版字体 |
| `color` | 文字颜色，`#RRGGBB` 或 `#AARRGGBB`。图片数字也会乘上这个颜色 |
| `shadow` | 文字投影，默认 `true`。图片数字一般填 `false` |
| `min-damage` | 低于这个值的伤害不显示，用来滤掉火焰余烬之类的碎数 |
| `merge-ms` | 同一实体的累计窗口（毫秒）。窗口内的多段伤害累加成一个数字并即时刷新（数字滚动增长、动画重播）；跨过窗口的下一跳重开累计。多段技能不丢跳；调大可以让数字并得更狠 |
| `radius` | 数字下发给受害者周围多少格内的玩家，格外的玩家看不到 |
| `first-person` | 自己受伤的数字在自己第一人称视角下是否显示。`false` 是不挡自己视线 |
| `scale` | 附加缩放 |
| `size` | 字符行高，单位格。0.4 大约是名牌文字的一半高 |
| `animation` | 用的动画名，填内置三个之一，或 `animations` 段里自定义的名字 |
| `styles` | 其他样式，见下面「样式」 |

文字用的是客户端的原版字体。服务器资源包如果替换了字体，伤害数字会跟着变。

### 样式（styles）

`styles` 下每一项是一种数字的样子，名字自己起（`crit`、`heal`、`fire`……），
供属性插件按名字取用。每个样式只写想改的设置，没写的沿用 `damage` 顶层的值；
上表除 `enabled` 以外的设置都能写。样式里某一项写错（格式串不合法、`digits`
字数不对）时，这一项沿用顶层的值，并在后台留一条警告。

```yml
  styles:
    crit:                  # 暴击：更大、橙色、自己的数字图片
      format: "%.0f!"
      digits: "\uE110\uE111\uE112\uE113\uE114\uE115\uE116\uE117\uE118\uE119"
      color: "#FFFFFF"
      shadow: false
      scale: 1.5
      animation: crit_pop  # 写在 animations 段里的自定义动画
    heal:                  # 回血：绿色、上浮、不合并
      format: "+%.0f"
      color: "#55FF55"
      animation: float_up
      merge-ms: 0
    miss:                  # 闪避：配合 showText 显示文字
      color: "#AAAAAA"
```

改完 `/lantern reload`，再用 `/lantern image damage <样式> [数值]` 在自己视线前方预览，
不用真的去打怪。

### 属性插件接入

Lantern 只能看到 Bukkit 的伤害事件，知道最终扣了多少血，但不知道是不是暴击、
什么元素，也看不到回血。这些由属性插件告诉 Lantern：在属性插件算出结果的地方
调用 `org.lantern.api.LanternDamageNumbers`。

属性插件的 `plugin.yml` 写 `softdepend: [Lantern]`，编译时把 `LanternPlugin-*.jar`
加成 `compileOnly` 依赖：

```java
import org.lantern.api.LanternDamageNumbers;

// 在属性插件处理伤害的监听器里（优先级低于 MONITOR）
if (crit) {
    LanternDamageNumbers.show(victim, damage, "crit");
} else {
    LanternDamageNumbers.show(victim, damage);            // 不写样式 = normal
}

// 吸血：回复量显示在攻击者头上
LanternDamageNumbers.show(attacker, lifesteal, "heal");

// 闪避：文字，不套 format / digits
LanternDamageNumbers.showText(victim, "闪避", "miss");

// 只给攻击者看
LanternDamageNumbers.show(victim, damage, "crit", Collections.singletonList(attackerPlayer));

// 启动时自检样式是否已登记
if (!LanternDamageNumbers.hasStyle("crit")) getLogger().warning("worldImages.yml 缺少 crit 样式");
```

| 方法 | 作用 |
|---|---|
| `show(目标, 数值[, 样式[, 观看者]])` | 按样式把数值变成文字显示。同一目标、同一样式在 `merge-ms` 内的多次调用累加成一个数字 |
| `showText(目标, 文字[, 样式[, 观看者]])` | 直接显示一段文字，只用样式的颜色、大小、投影和动画，不累加 |
| `hasStyle(样式)` | 样式是否在 `damage.styles` 里登记过（`normal` 总是有） |

- 不传观看者时发给目标周围 `radius` 格内的玩家；传了就只发给这些人，每人各自累计
- 样式名没登记时按 `normal` 显示，后台警告一次
- 可以在任意线程调用，不在主线程时会转到主线程执行
- 低于样式 `min-damage` 的数值不显示；回血想显示小数值，就在样式里把 `min-damage` 调低

**和 Lantern 自己弹的数字怎么不重复**：在伤害事件里对某个目标调用过 `show` /
`showText` 后，Lantern 自己这次就不再为这个目标弹 `normal` 数字；摔落、着火这些
属性插件不管的伤害照常由 Lantern 显示。条件是调用发生在伤害事件的 `MONITOR`
优先级之前（属性插件改伤害本来就在这之前）。如果属性插件取消原伤害事件、
改用自己的方式扣血，Lantern 本来就收不到这次伤害，也不会重复。
想完全交给属性插件，把 `enabled` 改成 `false`。

### 用图片当伤害数字

想用自己画的数字图片，分两步：先在 `characters.yml` 里把十个平时用不到的字符
（推荐私用区 `\uE100` 到 `\uE109`）登记成 0 到 9 的图片，再把这十个字符按顺序
填进 `damage.digits`。伤害数字格式化以后，里面的 `0`–`9` 会被依次换成这些字符，
客户端画的就是图片。

第一步，`characters.yml`（每个数字一条，下面只写了 0 和 1）：

```yml
伤害数字0:
  character: "\uE100"
  texture: "textures/damage/0.png"
  width: 7
  height: 9
  wide: 8
伤害数字1:
  character: "\uE101"
  texture: "textures/damage/1.png"
  width: 7
  height: 9
  wide: 8
# ……一直到 伤害数字9 / \uE109
```

图片放在加密资源包或 `resourcepacks/LanternPackLocal/` 的
`assets/lantern/textures/damage/` 下。`width` / `height` / `wide` 的单位是文字
像素：一行文字高 9，所以 `height: 9` 的图片正好占满 `size` 设定的行高；`wide`
是每个数字占的宽度，比 `width` 大一点就有字间距。其余写法见
[图片文字](../assets/assets-and-icons.md#图片文字)。

第二步，`worldImages.yml`（写在顶层就是默认数字，写在某个样式里就只有这种数字用图片）：

```yml
damage:
  format: "%.0f"
  digits: "\uE100\uE101\uE102\uE103\uE104\uE105\uE106\uE107\uE108\uE109"
  color: "#FFFFFF"
  shadow: false
```

- `digits` 里的字符依次对应 `0123456789`；再写第十一个字符就把小数点也换掉，
  只写十个时小数点仍用原版字体。字数不对整项不生效，后台会有一条警告
- 字符要写在双引号里，`\uE100` 这种写法只在双引号里生效
- 图片会乘上 `color`。想保持图片原色就填 `"#FFFFFF"`；反过来，画一套白色数字、
  换 `color` 就能得到不同颜色
- `shadow: false` 关掉字体投影，图片自己的描边不会被压暗
- 格式串里的其他字（例如 `"-%.0f"` 里的 `-`）照常用原版字体；想让它也是图片，
  就在格式串里直接写登记过的字符，例如 `"\uE10A%.0f"`

改完两个文件执行 `/lantern reload`。数字图片和其他图片文字一样由 Lantern 后台读取，
不需要 `client-full-reload`；读取完成前数字只占位不显示，图片路径写错会显示紫黑方块。
直接在资源包里换字体文件也能换数字样子，但会连带改掉全游戏的数字，而且放进加密包的
字体要完整重新加载资源包才生效，不推荐。

显示层次说明：图片和原版名牌一样参与深度测试，淡出或边缘半透明的区域会
遮住之后才绘制的水面、粒子和半透明方块（视觉上像开个小洞），这是名牌
共有的行为，`see-through: true` 的条目不受影响。

## 图片模板（images）

`images` 段登记模板，供 `/lantern image spawn` 调试命令，以及下面「挂在实体上」的
命令、MythicMobs 机制和插件接口按名字引用。条目写法：

```yml
images:
  soul_ring:
    texture: "image/soul_ring.png"
    size: 1.0
    scale: 1.0
    offset: [0, 2.0, 0]
    facing: billboard
    rot: [0, 0]
    first-person: true
    see-through: false
```

最上面的 `soul_ring` 是模板名。模板名和动画名不能带 `.`（YAML 会把它当
路径分隔符拆成嵌套节，条目就丢了）。也可以写 `type: text` 加 `text: "内容"`
做纯文字模板。

| 设置名 | 怎么填 |
|---|---|
| `type` | `texture`（贴图面片，默认）或 `text`（原版字体文字） |
| `texture` | `texture` 型必填，贴图位置，从 `assets/lantern/` 后面开始写，或填 `http(s)://` 直链 |
| `text` | `text` 型必填，文字内容 |
| `color` | `text` 型的文字颜色，`#RRGGBB` 或 `#AARRGGBB`，默认白色 |
| `shadow` | `text` 型是否画字体投影，默认 `true` |
| `size` | 尺寸，单位格。`texture` 型是面片边长（默认 1.0），`text` 型是字符行高（默认 0.4） |
| `scale` | 附加缩放，最终尺寸 = size 乘 scale 再乘动画 scale，默认 1.0 |
| `offset` | 相对绑定点的基础偏移 `[x, y, z]` |
| `rot` | 固定朝向 `[yaw, pitch]`（度），只对 `facing: fixed` 生效，语义与实体 yaw/pitch 相同 |
| `facing` | `billboard`（每帧面向观察者，默认）或 `fixed`（固定朝向，配 `rot`） |
| `anchor` | 跟着实体时 `offset` 从哪儿算起：`feet`（脚底，默认）、`head`（头顶）、`eyes`（眼睛高度）。`head` / `eyes` 每帧按实体当前的高度取，蹲下、游泳、体型缩放、自定义模型改过的碰撞箱都会跟着变 |
| `follow-yaw` | `true` 时跟着实体转身：`offset` 的 x/z 按实体身体朝向算（x 往右、z 往前），`facing: fixed` 的朝向也叠加实体的 yaw。默认 `false` |
| `view-distance` | 离镜头超过多少格就不画，`0`（默认）不限。头顶称号建议填 `64`，和原版名字一样 |
| `first-person` | 绑定目标是自己时，第一人称视角下是否显示，默认 `true` |
| `see-through` | `true` 时穿墙可见（与名牌穿墙同一渲染方式），默认 `false`。跟着的实体蹲下时不穿墙，和原版名字一样 |

跟着实体的图片按原版名字的规则隐藏：实体对你隐身时不画，按 F1 隐藏界面时不画。

贴图资产的到达方式与外观、方块模型一致：放进客户端加密资源包或
`resourcepacks/LanternPackLocal/` 本地包的 `assets/lantern/` 下；
`http(s)://` 直链由客户端异步下载（下载完成前短暂显示缺失贴图，之后自动换上）。
资源包里文件名以 `.gif` 结尾的贴图和 http(s) 直链的 GIF 都会逐帧播放。

## 挂在实体上（头顶称号）

把一个模板挂到玩家或怪物身上，它就一直跟着走，直到撤下：适合做头顶称号、
公会名、怪物的血量文字。一只实体可以挂好几个，每个占一个「槽位」（名字自己起，
比如 `title`、`guild`），同一个槽位再挂一次就是替换。

先在 `images` 里写一个模板：

```yml
images:
  vip_title:
    type: text
    text: "§6[VIP] §fLv.%player_level%"
    size: 0.25
    anchor: head
    offset: [0, 0.75, 0]
    view-distance: 64
    first-person: false
```

`anchor: head` 加 `offset` 往上 0.75 格，正好落在原版名字上方；不显示原版名字的
实体可以把 `offset` 调小。想用图片当称号，可以写 `type: texture` 的贴图模板，
也可以把 `characters.yml` 登记的图标字符写进文字里。

### 变量：静态与动态

文字里的 `%键%` 会换成这只实体身上名叫「键」的变量。变量单独下发，改变量
不需要重新挂图片，称号自带的循环动画也不会因此重播：

- **静态**：挂上之后设一次值就不再管。目标是玩家、服务器装了 PlaceholderAPI 时，
  挂上那一刻文字里还没有值的 `%键%` 会按 PlaceholderAPI 解析一次，所以
  `%player_level%` 这类 PAPI 变量不用另外设置
- **动态**：数值变了就再设一次（插件里调用接口、定时执行命令、MythicMobs 的触发器），
  只有真变了的变量才会下发

还没设过的 `%键%` 原样显示，方便看出漏设了哪个变量；`50%` 这种带空格或
单个 `%` 的正文不会被当成变量。变量名不能带空格和 `%`。

### 命令

| 命令 | 作用 |
|---|---|
| `/lantern image attach <玩家\|UUID> <槽位> <模板> [文字]` | 挂上（或替换）一个槽位；写了文字就覆盖模板的 `text` |
| `/lantern image detach <玩家\|UUID> [槽位]` | 撤下一个槽位，不写槽位撤下全部；离线玩家可以用 UUID |
| `/lantern image var <玩家\|UUID> <键> [值]` | 设置变量，不写值就删除。目标是玩家时，值里的 PAPI 变量会按这名玩家解析 |
| `/lantern image info <玩家\|UUID>` | 查看实体身上挂了什么、有哪些变量、同步给了几名玩家 |

怪物要写 UUID。权限同 `/lantern image`（`lantern.image`，默认 OP）。比如由别的插件
每 10 秒执行一次 `lantern image var Steve level %player_level%`，等级称号就会自动刷新。

### MythicMobs

```yml
Skills:
- lanternimage{slot=title;template=boss_title} @Self ~onSpawn
- lanternimagevar{key=hp;value="<caster.hp>"} @Self ~onDamaged
```

参数见 [MythicMobs 机制](../integrations/mythic-mechanics.md)。

### 插件接口

称号、公会插件可以直接调用 `org.lantern.api.LanternWorldImages`（依赖写法同上面的
「属性插件接入」，在任何线程调用都可以）：

```java
import org.lantern.api.LanternWorldImages;

// 挂上：模板不存在时返回 false
LanternWorldImages.attach(player, "title", "vip_title");
// 覆盖模板的字段：text、color、texture、scale、offset（列表）、animation……
LanternWorldImages.attach(player, "guild", "guild_tag", Map.of("text", "[晨星] %guild_rank%"));

// 更新变量：调一次是静态，变了再调就是动态
LanternWorldImages.setVariable(player, "guild_rank", "会长");
LanternWorldImages.setVariables(boss, Map.of("hp", "1520", "phase", "二阶段"));
String rank = LanternWorldImages.getVariable(player, "guild_rank");
LanternWorldImages.setVariable(player, "guild_rank", null);   // null = 删除

LanternWorldImages.detach(player, "guild");
LanternWorldImages.detachAll(boss);
```

| 方法 | 作用 |
|---|---|
| `attach(实体, 槽位, 模板[, 覆盖项])` | 挂上或替换一个槽位，模板不存在返回 `false` |
| `detach(实体, 槽位)` / `detachAll(实体)` | 撤下一个 / 全部槽位（变量保留，再挂上照样生效） |
| `slots(实体)` | 已挂的槽位名 |
| `setVariable(实体, 键, 值)` / `setVariables(实体, 键值表)` | 更新变量，值为 `null` 删除 |
| `getVariable(实体, 键)` / `getVariables(实体)` | 取变量当前值 |
| `hasTemplate(模板)` | 模板有没有登记，启动时自检用 |

写操作在非主线程调用时会转到主线程执行，所以刚调完 `setVariable` 立刻在别的线程
`getVariable` 可能还是旧值。

### 谁能看见、什么时候撤下

- 挂上时发给实体周围的玩家（范围同 `config.yml` 的 `animation-broadcast-radius`，
  默认 96 格），之后走进范围的玩家和新进服的玩家会自动补发
- 怪物等非玩家实体死亡或消失后自动撤下
- 玩家身上的挂载在死亡、换世界、退出服务器后都还在；服务器重启后全部清空，
  长期称号请由称号插件在玩家进服时挂上
- `/lantern reload` 后，挂着的图片立刻换成新模板的样子；模板被删掉的挂载会被撤下

## 自定义动画（animations）

`animations` 段写服主自己的动画，名字与内置同名时会覆盖内置版本。
一条动画是一个关键帧时间轴，由若干条轨道组成：

```yml
animations:
  my_float:
    duration: 40
    loop: false
    tracks:
      offset-y:
        - {t: 0, v: 0, ease: out}
        - {t: 40, v: 1.5}
      alpha:
        - {t: 30, v: 1.0}
        - {t: 40, v: 0.0, ease: in}
      scale:
        - {t: 0, v: 0.5}
        - {t: 5, v: 1.2, ease: out}
        - {t: 8, v: 1.0}
```

| 设置名 | 怎么填 |
|---|---|
| `duration` | 时长，单位 tick（1 秒 = 20 tick），最小 1 |
| `loop` | `true` 时循环播放：钉在固定坐标的实例必须带 `age` 定寿命（缺 age 会被客户端拒收），挂在实体上的会一直播到撤下；默认 `false`，播完实例即消失 |
| `tracks` | 轨道表，每条是一个关键帧列表 |

| 轨道名 | 控制什么 |
|---|---|
| `offset-x` / `offset-y` / `offset-z` | 附加偏移，叠在实例 offset 上，单位格 |
| `scale` | 尺寸倍率，乘在实例 scale 上 |
| `alpha` | 透明度，1.0 不透明、0.0 全透明 |
| `rot-yaw` / `rot-pitch` | 附加旋转（度）。billboard 朝向下就是"面向观察者的同时自旋" |

关键帧 `{t: 0, v: 0, ease: out}`：`t` 是时间（tick），`v` 是数值，`ease` 写在
目标帧上、描述以什么方式到达这一帧。缓动有 `linear`（匀速，默认）、`in`
（起步慢）、`out`（收尾慢）、`in_out`（两端慢，写成 `inout` 也认）。
首帧之前取首帧值（注意：首帧的 `v` 就是出生瞬间的呈现值，想让图片"从小
长大"就把首帧 `t` 设 0）；末帧之后取末帧值。轨道里至少要有一条帧，
`t` 相同的帧取后写的。轨道名拼错或帧缺 `t`/`v` 会让整条动画被拒收并在
客户端日志留一条 warn；`ease` 拼错会静默按 `linear` 处理。

内置动画有三个，名字可以直接填进 `damage.animation` 或引用覆盖：

| 名字 | 时长 | 效果 |
|---|---|---|
| `damage_pop` | 20t | 先放大过冲再回稳，整体上浮，最后 5t 淡出（伤害数字默认） |
| `float_up` | 40t | 上浮 1.5 格，尾段淡出 |
| `drop_spin` | 30t | 从头顶 1.8 格降到绑定点并自旋两圈（魂环式入场） |

## 调试命令

`/lantern image` 需要 `lantern.image` 权限（默认 OP），生成类子命令只发给
执行者本人，不影响其他玩家：

| 命令 | 作用 |
|---|---|
| `/lantern image text <内容> [缩放]` | 在自己头顶 1 格生成文字图片，3 秒后消失 |
| `/lantern image texture <贴图路径> [边长]` | 在自己头顶生成贴图图片，3 秒后消失 |
| `/lantern image spawn <模板名>` | 按 `images` 段的模板生成，3 秒后消失 |
| `/lantern image damage [样式] [数值]` | 在视线前方 2.5 格预览伤害数字样式，样式默认 `normal`，数值默认 123 |
| `/lantern image clear` | 清空自己客户端上的全部世界图片 |

挂到实体上的 `attach` / `detach` / `var` / `info` 见上面「挂在实体上」。

验收新配置的推荐顺序：先 `/lantern image text 测试 1.0` 确认渲染与朝向，
再放开 `animations` 里的示例动画用 `damage.animation` 引用，
`/lantern reload` 后打怪看效果。
