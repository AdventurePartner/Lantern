package org.lantern.model.wrapper

import net.minecraft.resources.ResourceLocation
import org.lantern.anim.AnimClient
import org.lantern.anim.AnimLibraries

class CustomModelWrapper(
    val modelLocation: ResourceLocation,
    val textureLocation: ResourceLocation,
    /** 动画图 id（服务端由模型的 animation 绑定打包而来）；没配动画为 null */
    val graph: String?,
    val scale: Float = 1.0F,
    val height: Double = 1.0,
    val width: Double = 1.0,
    val hiddenName: Boolean = false,
    val nameTagOffsetY: Float = 0.0F,
    val textureUrl: String? = null
) {
    /** 图默认剪辑集的动画库（GeckoLib 的 getAnimationResource 用）；定义可能晚于模型到达，所以每次现取 */
    val animationLocation: ResourceLocation get() = AnimLibraries.locationOf(graph)

    /** 配了死亡剪辑：原版的死亡侧倒要关掉，交给动画 */
    val hasDeathClip: Boolean get() = AnimClient.clipName(graph, "death") != null
}
