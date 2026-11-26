package org.lantern.action

import net.minecraft.client.Minecraft

/**
 * 本地玩家当前移动按键组合 -> 八方向键名（动作的 by-direction 剪辑与位移方向用）。
 * 八方向靠前后与左右键的叠加区分，比用速度矢量更准：斜向移动的速度分量会被墙面、冰面、
 * 被动位移污染，按键位不会。NeoForge 1.21.10 / 1.21.11 有同名副本（输入改成了 keyPresses）
 */
object MoveDirection {
    fun current(): String {
        val keys = Minecraft.getInstance().player?.input ?: return "none"
        return of(keys.up, keys.down, keys.left, keys.right)
    }

    fun of(f: Boolean, b: Boolean, l: Boolean, r: Boolean): String = when {
        f && l && !b && !r -> "forward_left"
        f && r && !b && !l -> "forward_right"
        b && l && !f && !r -> "backward_left"
        b && r && !f && !l -> "backward_right"
        f && !b -> "forward"
        b && !f -> "backward"
        l && !r -> "left"
        r && !l -> "right"
        else -> "none"
    }
}
