package org.lantern.core.animgraph.runtime

/**
 * 一帧的实体状态（平台每帧采集一次填进来，同一实体复用同一个对象）。
 *
 * [living] 为 false（非 LivingEntity，如展示实体）时死亡、边沿、姿态判定全部跳过，
 * living 相关字段填默认值即可
 */
class Actor {
    // 位置（运动按实际位移测，远端实体的 deltaMovement 不同步）
    @JvmField var x = 0.0
    @JvmField var y = 0.0
    @JvmField var z = 0.0

    /** 物理 onGround：本地每 tick 更新、远程由移动包同步，作为「退出空中」的信号 */
    @JvmField var physicallyGrounded = true
    @JvmField var climbing = false
    @JvmField var flying = false
    @JvmField var gliding = false

    @JvmField var living = true
    @JvmField var dead = false
    @JvmField var inWater = false
    @JvmField var passenger = false
    @JvmField var sneaking = false
    @JvmField var sprinting = false

    // 挥手（攻击边沿：swinging 上升沿 + attackAnim 锯齿回落）
    @JvmField var swinging = false
    @JvmField var attackAnim = 0f

    // 使用物品
    @JvmField var usingItem = false
    @JvmField var usingMainHand = true

    /** 'bow' 'crossbow' 'shield' 'eat' 'drink' 'spear' 'other' 'none' */
    @JvmField var useAction = "none"
    @JvmField var useTicks = 0

    // 手持（类别见 MolangQueries.MAINHAND_TYPE）
    @JvmField var mainHandType = "none"
    @JvmField var mainHandId = "minecraft:air"

    /** 显示名，已去颜色代码 */
    @JvmField var mainHandName = ""
    @JvmField var mainHandLore: List<String> = emptyList()
    @JvmField var offHandType = "none"
    @JvmField var offHandId = "minecraft:air"
    @JvmField var offHandName = ""
    @JvmField var offHandLore: List<String> = emptyList()

    @JvmField var tickCount = 0
    @JvmField var gameTime = 0L
    @JvmField var dayTime = 0L
    @JvmField var health = 20f
    @JvmField var maxHealth = 20f
    @JvmField var hurtTime = 0
    @JvmField var baby = false
    @JvmField var scale = 1f

    /** 视角俯仰（度，低头为正） */
    @JvmField var pitch = 0f

    /** 头相对身体的偏航（度） */
    @JvmField var yaw = 0f
    @JvmField var bodyYaw = 0f

    /** 本帧 yaw 与上一帧之差（度） */
    @JvmField var yawSpeed = 0f
}
