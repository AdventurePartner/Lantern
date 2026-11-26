package org.lantern.costume.wrapper

import net.minecraft.resources.ResourceLocation
import org.lantern.anim.AnimLibraries
import org.lantern.anim.PartClips
import org.lantern.costume.slot.CostumeSlot
import org.lantern.core.bone.BoneMapping

class CostumeModelWrapper(
    val id: String,
    val displayName: String,
    val modelLocation: ResourceLocation,
    val textureLocation: ResourceLocation,
    /** 动画图 id（服务端由外观的 animation 绑定打包而来）；没配动画为 null */
    val graph: String?,
    val scale: Float = 1.0F,
    val offsetX: Float = 0.0F,
    val offsetY: Float = 0.0F,
    val offsetZ: Float = 0.0F,
    val textureUrl: String? = null,
    val slot: CostumeSlot = CostumeSlot.FULL_BODY,
    val boneSyncEnabled: Boolean = true,
    val boneMapping: BoneMapping = BoneMapping(),
    /**
     * 玩家整替外观：由动画图驱动（姿态直写骨骼），不走六部件快照与 GeckoLib 控制器。
     * 普通装饰外观保持 false 走快照路径
     */
    val hostDriven: Boolean = false,
    /** 整替外观用玩家自己的皮肤当贴图（配置 `texture: skin` 或不写贴图） */
    val playerSkin: Boolean = false
) {
    /** 图默认剪辑集的动画库（GeckoLib 的 getAnimationResource 用）；定义可能晚于外观到达，所以每次现取 */
    val animationLocation: ResourceLocation get() = AnimLibraries.locationOf(graph)

    /** 贴身部件的 GeckoLib 控制器用到的剪辑名 */
    val partClips: PartClips get() = PartClips.of(graph)
}
