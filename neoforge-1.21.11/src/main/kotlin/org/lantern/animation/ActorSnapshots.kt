package org.lantern.animation

import net.minecraft.core.component.DataComponents
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.AxeItem
import net.minecraft.world.item.BowItem
import net.minecraft.world.item.CrossbowItem
import net.minecraft.world.item.HoeItem
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.ItemUseAnimation
import net.minecraft.world.item.MaceItem
import net.minecraft.world.item.ShieldItem
import net.minecraft.world.item.ShovelItem
import net.minecraft.world.item.TridentItem
import org.lantern.core.animgraph.runtime.Actor
import org.lantern.platform.ItemTextBridge

/**
 * 动画图每帧读的实体状态采集（共享 ActorSnapshots 的副本）：物品使用动画改成了 ItemUseAnimation、
 * 剑和镐改成了数据组件
 */
object ActorSnapshots {

    /** 物品文本按 ItemStack 实例缓存：lore 每帧重新取一遍要分配一堆字符串 */
    private class ItemText(val stack: ItemStack, val id: String, val name: String, val lore: List<String>)

    private val mainCache = java.util.WeakHashMap<Actor, ItemText>()
    private val offCache = java.util.WeakHashMap<Actor, ItemText>()

    fun capture(entity: Entity, a: Actor) {
        val living = entity as? LivingEntity
        val player = entity as? Player
        val level = entity.level()
        a.x = entity.x
        a.y = entity.y
        a.z = entity.z
        a.physicallyGrounded = entity.onGround()
        a.living = living != null
        a.climbing = living?.onClimbable() == true
        a.flying = player?.abilities?.flying == true
        a.gliding = living?.isFallFlying == true
        a.dead = living?.isDeadOrDying == true
        a.inWater = living?.isInWater == true
        a.passenger = living?.isPassenger == true
        a.sneaking = living?.isShiftKeyDown == true
        a.sprinting = living?.isSprinting == true
        a.swinging = living?.swinging == true
        a.attackAnim = living?.attackAnim ?: 0f
        a.usingItem = living?.isUsingItem == true
        a.usingMainHand = living?.usedItemHand != InteractionHand.OFF_HAND
        a.useAction = useActionOf(living)
        a.useTicks = living?.takeIf { it.isUsingItem }?.ticksUsingItem ?: 0
        a.tickCount = entity.tickCount
        a.gameTime = level.gameTime
        a.dayTime = level.dayTime
        a.health = living?.health ?: 0f
        a.maxHealth = living?.maxHealth ?: 0f
        a.hurtTime = living?.hurtTime ?: 0
        a.baby = living?.isBaby == true
        a.scale = living?.scale ?: 1f
        a.pitch = living?.xRot ?: entity.xRot
        // 头相对身体的偏航：头部叠加层用它转头
        a.yaw = living?.let { net.minecraft.util.Mth.wrapDegrees(it.yHeadRot - it.yBodyRot) } ?: 0f
        a.bodyYaw = living?.yBodyRot ?: entity.yRot
        a.yawSpeed = living?.let { it.yRot - it.yRotO } ?: 0f

        val main = living?.mainHandItem ?: ItemStack.EMPTY
        val off = living?.offhandItem ?: ItemStack.EMPTY
        a.mainHandType = HoldItems.typeOf(main)
        a.offHandType = HoldItems.typeOf(off)
        textOf(main, mainCache, a).let {
            a.mainHandId = it.id
            a.mainHandName = it.name
            a.mainHandLore = it.lore
        }
        textOf(off, offCache, a).let {
            a.offHandId = it.id
            a.offHandName = it.name
            a.offHandLore = it.lore
        }
    }

    private fun textOf(stack: ItemStack, cache: java.util.WeakHashMap<Actor, ItemText>, a: Actor): ItemText {
        cache[a]?.let { if (it.stack === stack) return it }
        val text = if (stack.isEmpty) {
            ItemText(stack, "minecraft:air", "", emptyList())
        } else {
            ItemText(stack, ItemTextBridge.id(stack), ItemTextBridge.name(stack), ItemTextBridge.lore(stack))
        }
        cache[a] = text
        return text
    }

    private fun useActionOf(living: LivingEntity?): String {
        if (living == null || !living.isUsingItem) return "none"
        return when (living.useItem.useAnimation) {
            ItemUseAnimation.BOW -> "bow"
            ItemUseAnimation.CROSSBOW -> "crossbow"
            ItemUseAnimation.BLOCK -> "shield"
            ItemUseAnimation.EAT -> "eat"
            ItemUseAnimation.DRINK -> "drink"
            ItemUseAnimation.TRIDENT, ItemUseAnimation.SPEAR -> "spear"
            else -> "other"
        }
    }
}

/**
 * 物品类别（q.mainhand_type）：剑和镐没有专属 Item 类（工具数据组件化），判定分两层：
 * 先匹配有专属类的类型（专属武器在前），再按数据组件兜底（WEAPON -> sword，TOOL -> pickaxe）
 */
private object HoldItems {
    private val classes: List<Pair<String, Class<out Item>>> = listOf(
        "mace" to MaceItem::class.java,
        "trident" to TridentItem::class.java,
        "axe" to AxeItem::class.java,
        "shovel" to ShovelItem::class.java,
        "hoe" to HoeItem::class.java,
        "bow" to BowItem::class.java,
        "crossbow" to CrossbowItem::class.java,
        "shield" to ShieldItem::class.java
    )

    fun typeOf(stack: ItemStack): String {
        if (stack.isEmpty) return "none"
        val item = stack.item
        for ((name, cls) in classes) if (cls.isInstance(item)) return name
        if (stack.has(DataComponents.WEAPON)) return "sword"
        if (stack.has(DataComponents.TOOL)) return "pickaxe"
        return "item"
    }
}
