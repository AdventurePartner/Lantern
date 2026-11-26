package org.lantern.core.animgraph.molang

/**
 * 内置 query 表。值 query 由运行时每帧写进 [MolangEnv.queries]；
 * 带参数 query 经 [MolangFunctions] 回调宿主。
 *
 * 名字以这里为准，编译期查不到的 query 在严格模式下报错，宽松模式（剪辑关键帧，
 * 常是第三方资产）编成常量 0 并记一条警告
 */
object MolangQueries {

    class Query internal constructor(val id: Int, val name: String, val type: MolangType, val doc: String)

    class Function internal constructor(
        val id: Int,
        val name: String,
        val returns: MolangType,
        val params: List<MolangType>,
        val doc: String
    )

    private val values = LinkedHashMap<String, Query>()
    private val functions = LinkedHashMap<String, Function>()
    private var nextId = 0

    private fun value(name: String, doc: String, type: MolangType = MolangType.NUMBER, vararg aliases: String): Query {
        val q = Query(nextId++, name, type, doc)
        values[name] = q
        for (alias in aliases) values[alias] = q
        return q
    }

    private fun function(name: String, returns: MolangType, doc: String, vararg params: MolangType): Function {
        val f = Function(functions.size, name, returns, params.toList(), doc)
        functions[name] = f
        return f
    }

    private val S = MolangType.STRING

    // --- 时间 ---
    @JvmField val ANIM_TIME = value("anim_time", "当前剪辑已播放秒数（按所在层/节点各自的时间轴）")
    @JvmField val DELTA_TIME = value("delta_time", "本帧经过的秒数")
    @JvmField val LIFE_TIME = value("life_time", "实体存在秒数")
    @JvmField val TIME_STAMP = value("time_stamp", "世界游戏刻")
    @JvmField val TIME_OF_DAY = value("time_of_day", "一天中的时刻 0~1")
    @JvmField val DAY = value("day", "世界天数")

    // --- 运动（按实际位移测得，远端实体同样可靠） ---
    @JvmField val IS_MOVING = value("is_moving", "是否在水平移动")
    @JvmField val GROUND_SPEED = value("ground_speed", "水平速度，格/秒")
    @JvmField val VERTICAL_SPEED = value("vertical_speed", "垂直速度，格/秒，向上为正")
    @JvmField val FORWARD_SPEED = value("forward_speed", "沿身体朝向的速度，格/秒，后退为负")
    @JvmField val STRAFE_SPEED = value("strafe_speed", "横向速度，格/秒，向右为正")
    @JvmField val IS_ON_GROUND = value("is_on_ground", "是否在地面")
    @JvmField val AIR_TIME = value("air_time", "离地秒数，在地面为 0")
    @JvmField val DISTANCE_MOVED = value("distance_moved", "累计水平移动距离", MolangType.NUMBER, "modified_distance_moved")
    @JvmField val MODIFIED_MOVE_SPEED = value("modified_move_speed", "步行速度归一化 0~1（基岩版同名 query）")

    // --- 姿态 ---
    @JvmField val IS_SNEAKING = value("is_sneaking", "是否潜行")
    @JvmField val IS_SPRINTING = value("is_sprinting", "是否疾跑")
    @JvmField val IS_IN_WATER = value("is_in_water", "是否在水中")
    @JvmField val IS_RIDING = value("is_riding", "是否骑乘")
    @JvmField val IS_FLYING = value("is_flying", "是否在飞行（创造/鞘翅之外的能力飞行）")
    @JvmField val IS_CLIMBING = value("is_climbing", "是否在梯子/藤蔓上")
    @JvmField val IS_GLIDING = value("is_gliding", "是否在鞘翅滑翔")

    // --- 生命 ---
    @JvmField val IS_ALIVE = value("is_alive", "是否存活")
    @JvmField val HEALTH = value("health", "当前生命值")
    @JvmField val MAX_HEALTH = value("max_health", "最大生命值")
    @JvmField val HURT_TIME = value("hurt_time", "受击红闪剩余刻数")
    @JvmField val DEATH_TICKS = value("death_ticks", "死亡后经过的刻数")
    @JvmField val IS_BABY = value("is_baby", "是否幼年")
    @JvmField val SCALE = value("scale", "实体缩放")

    // --- 视角 ---
    @JvmField val PITCH = value("pitch", "视角俯仰，度，低头为正", MolangType.NUMBER, "head_x_rotation")
    @JvmField val YAW = value("yaw", "头相对身体的偏航，度", MolangType.NUMBER, "head_y_rotation")
    @JvmField val BODY_Y_ROTATION = value("body_y_rotation", "身体朝向，度")
    @JvmField val YAW_SPEED = value("yaw_speed", "本帧偏航变化，度")

    // --- 手持与使用 ---
    @JvmField val IS_USING_ITEM = value("is_using_item", "是否正在使用物品（拉弓/举盾/进食）")
    @JvmField val USING = value("using", "使用动作：'bow' 'crossbow' 'shield' 'eat' 'drink' 'spear' 'other' 'none'", S)
    @JvmField val USING_MAIN_HAND = value("using_main_hand", "正在使用的是否为主手")
    @JvmField val USE_TIME = value("use_time", "本次使用已持续秒数")
    @JvmField val MAINHAND_TYPE = value("mainhand_type", "主手物品类别：'sword' 'axe' 'pickaxe' 'shovel' 'hoe' 'bow' 'crossbow' 'shield' 'trident' 'mace' 'item' 'none'", S)
    @JvmField val MAINHAND_ID = value("mainhand_id", "主手物品 id，如 'minecraft:diamond_sword'", S)
    @JvmField val OFFHAND_TYPE = value("offhand_type", "副手物品类别，取值同 mainhand_type", S)
    @JvmField val OFFHAND_ID = value("offhand_id", "副手物品 id", S)
    @JvmField val SWING_PROGRESS = value("swing_progress", "挥手进度 0~1")

    // --- 图状态（运行时按求值位置填写） ---
    @JvmField val STATE_TIME = value("state_time", "所在状态已持续秒数（状态机转移条件里可用）")
    @JvmField val STATE_PROGRESS = value("state_progress", "所在状态主剪辑的播放进度 0~1")
    @JvmField val IS_ACTING = value("is_acting", "是否有动作在播")

    // --- 带参数 ---
    @JvmField val ITEM_NAME_HAS = function("item_name_has", MolangType.NUMBER, "主手物品显示名（去颜色）包含该文本", S)
    @JvmField val ITEM_LORE_HAS = function("item_lore_has", MolangType.NUMBER, "主手物品任意一行 lore（去颜色）包含该文本", S)
    @JvmField val OFFHAND_NAME_HAS = function("offhand_name_has", MolangType.NUMBER, "副手物品显示名包含该文本", S)
    @JvmField val OFFHAND_LORE_HAS = function("offhand_lore_has", MolangType.NUMBER, "副手物品任意一行 lore 包含该文本", S)
    @JvmField val IN_STATE = function("in_state", MolangType.NUMBER, "某层状态机是否处于某状态：q.in_state('base', 'jump')", S, S)
    @JvmField val LAYER_STATE_TIME = function("layer_state_time", MolangType.NUMBER, "某层状态机当前状态已持续秒数", S)
    @JvmField val LAYER_WEIGHT = function("layer_weight", MolangType.NUMBER, "某层当前合成权重 0~1", S)
    @JvmField val ACTION_ACTIVE = function("action_active", MolangType.NUMBER, "某动作是否在播", S)
    @JvmField val ACTION_TIME = function("action_time", MolangType.NUMBER, "某动作已播放秒数，没在播为 -1", S)

    /** 值 query 的数量（[MolangEnv.queries] 数组长度） */
    val valueCount: Int get() = nextId

    fun value(name: String): Query? = values[name]

    fun function(name: String): Function? = functions[name]

    /** 文档/补全用：全部 query 名（含别名） */
    fun valueNames(): Set<String> = values.keys

    fun functionNames(): Set<String> = functions.keys
}
