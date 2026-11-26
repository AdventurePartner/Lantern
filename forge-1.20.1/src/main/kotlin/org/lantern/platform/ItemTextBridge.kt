package org.lantern.platform

import net.minecraft.ChatFormatting
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.chat.Component
import net.minecraft.world.item.ItemStack

/** 物品显示名、lore 与 id（动画图的 q.item_name_has / q.item_lore_has / q.mainhand_id 用）；1.20.1 的 lore 在 NBT display.Lore */
object ItemTextBridge {
    fun id(stack: ItemStack): String = BuiltInRegistries.ITEM.getKey(stack.item).toString()

    fun name(stack: ItemStack): String = ChatFormatting.stripFormatting(stack.hoverName.string) ?: ""

    fun lore(stack: ItemStack): List<String> {
        val display = stack.getTagElement("display") ?: return emptyList()
        if (!display.contains("Lore", 9)) return emptyList()
        val list = display.getList("Lore", 8)
        return (0 until list.size).map { i ->
            val raw = list.getString(i)
            val text = runCatching { Component.Serializer.fromJson(raw)?.string }.getOrNull() ?: raw
            ChatFormatting.stripFormatting(text) ?: ""
        }
    }
}
