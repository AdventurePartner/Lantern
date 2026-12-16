package org.lantern.animation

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
import net.minecraft.world.item.PickaxeItem
import net.minecraft.world.item.ShieldItem
import net.minecraft.world.item.ShovelItem
import net.minecraft.world.item.SwordItem
import net.minecraft.world.item.TridentItem
import net.minecraft.world.item.UseAnim
import org.lantern.core.animgraph.runtime.Actor
import org.lantern.platform.ItemTextBridge
import org.lantern.uix.widget.entity.EntityDollContext

/**
 * 动画图每帧读的实体状态采集（1.21.1 / 1.20.1）。实体 API 的读取集中在这里，
 * common-core 的动画内核不接触 Minecraft 类型。1.21.10 / 1.21.11 有同名副本：
 * 那边物品使用动画改成了 ItemUseAnimation、剑和镐改成了数据组件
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
        // 界面纸娃娃画到一半时朝向是临时改写的：本帧若由它先驱动，要采改写前的值，否则转身速度会跳
        val real = EntityDollContext.realRotations(entity)
        a.pitch = real?.pitch ?: living?.xRot ?: entity.xRot
        // 头相对身体的偏航：头部叠加层用它转头
        a.yaw = real?.let { net.minecraft.util.Mth.wrapDegrees(it.headYaw - it.bodyYaw) }
            ?: living?.let { net.minecraft.util.Mth.wrapDegrees(it.yHeadRot - it.yBodyRot) } ?: 0f
        a.bodyYaw = real?.bodyYaw ?: living?.yBodyRot ?: entity.yRot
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
            UseAnim.BOW -> "bow"
            UseAnim.CROSSBOW -> "crossbow"
            UseAnim.BLOCK -> "shield"
            UseAnim.EAT -> "eat"
            UseAnim.DRINK -> "drink"
            UseAnim.SPEAR -> "spear"
            else -> "other"
        }
    }
}

/**
 * 物品类别（q.mainhand_type）：专属武器在前；重锤（1.21 起）按注册名判断，
 * 1.20.1 没有这个物品也不会误判。没归类的非空物品是 item
 */
private object HoldItems {
    private val classes: List<Pair<String, Class<out Item>>> = listOf(
        "trident" to TridentItem::class.java,
        "sword" to SwordItem::class.java,
        "axe" to AxeItem::class.java,
        "pickaxe" to PickaxeItem::class.java,
        "shovel" to ShovelItem::class.java,
        "hoe" to HoeItem::class.java,
        "bow" to BowItem::class.java,
        "crossbow" to CrossbowItem::class.java,
        "shield" to ShieldItem::class.java
    )

    fun typeOf(stack: ItemStack): String {
        if (stack.isEmpty) return "none"
        val item = stack.item
        val key = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(item)
        if (key.namespace == "minecraft" && key.path == "mace") return "mace"
        for ((name, cls) in classes) if (cls.isInstance(item)) return name
        return "item"
    }
}
