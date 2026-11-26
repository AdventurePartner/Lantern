package org.lantern.anim

import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphics
import org.lantern.animation.AnimationHost

/**
 * 动画调试叠层（/lantern anim debug 打开）：准星对准的实体（或服务端指定的实体、没有就看自己）
 * 的各层当前状态、权重、参数、触发器、进行中的动作与最近的状态转移。
 *
 * 只用 fill / drawString，五端共用这一份
 */
object AnimDebugOverlay {

    fun render(graphics: GuiGraphics) {
        if (!AnimClient.debugEnabled) return
        val client = Minecraft.getInstance()
        val level = client.level ?: return
        val target = AnimClient.debugTarget?.let { id -> level.entitiesForRendering().firstOrNull { it.uuid == id } }
            ?: client.crosshairPickEntity
            ?: client.player
            ?: return
        val instance = AnimationHost.instance(target.uuid)
        val lines = ArrayList<String>()
        lines += "[动画调试] ${target.name.string}"
        if (instance == null) {
            lines += "没有动画图实例（没配动画、模型没渲染过，或定义还没到）"
        } else {
            lines += instance.describe()
        }
        val font = client.font
        val x = 4
        var y = 4
        val width = lines.maxOf { font.width(it) } + 6
        graphics.fill(x - 2, y - 2, x + width, y + lines.size * (font.lineHeight + 1) + 1, 0xA0000000.toInt())
        for (line in lines) {
            val color = when {
                line.startsWith("[动画调试]") -> 0xFFFFD866.toInt()
                line.startsWith("缺剪辑") -> 0xFFFF6666.toInt()
                else -> 0xFFFFFFFF.toInt()
            }
            graphics.drawString(font, line, x, y, color, false)
            y += font.lineHeight + 1
        }
    }
}
