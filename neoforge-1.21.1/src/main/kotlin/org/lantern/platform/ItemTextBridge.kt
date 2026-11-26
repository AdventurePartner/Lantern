package org.lantern.platform

import net.minecraft.ChatFormatting
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.world.item.ItemStack

/** 物品显示名、lore 与 id（动画图的 q.item_name_has / q.item_lore_has / q.mainhand_id 用）；1.21.1 读数据组件 */
object ItemTextBridge {
    fun id(stack: ItemStack): String = BuiltInRegistries.ITEM.getKey(stack.item).toString()

    fun name(stack: ItemStack): String = ChatFormatting.stripFormatting(stack.hoverName.string) ?: ""

    fun lore(stack: ItemStack): List<String> =
        stack.get(DataComponents.LORE)?.lines()?.map { ChatFormatting.stripFormatting(it.string) ?: "" } ?: emptyList()
}
