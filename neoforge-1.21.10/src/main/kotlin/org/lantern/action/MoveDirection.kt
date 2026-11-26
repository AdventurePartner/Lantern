package org.lantern.action

import net.minecraft.client.Minecraft

/**
 * 本地玩家当前移动按键组合 -> 八方向键名（共享 MoveDirection 的副本：1.21.2 起输入状态改成了 keyPresses）
 */
object MoveDirection {
    fun current(): String {
        val keys = Minecraft.getInstance().player?.input?.keyPresses ?: return "none"
        return of(keys.forward(), keys.backward(), keys.left(), keys.right())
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
