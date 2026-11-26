package org.lantern.anim

import net.minecraft.resources.ResourceLocation
import org.lantern.Lantern
import org.lantern.platform.IdentifierBridge

/**
 * 贴身部件（翅膀、尾巴这类非整替外观）仍走 GeckoLib 自带控制器，只认这几个剪辑：
 * 从绑定图的 default 剪辑集里按键取（idle / walk / attack_right / hurt / death）
 */
class PartClips(val idle: String, val walk: String, val attack: String?, val hurt: String?, val death: String?) {
    companion object {
        fun of(graph: String?): PartClips {
            val idle = AnimClient.clipName(graph, "idle") ?: "idle"
            return PartClips(
                idle = idle,
                walk = AnimClient.clipName(graph, "walk") ?: idle,
                attack = AnimClient.clipName(graph, "attack_right") ?: AnimClient.clipName(graph, "attack"),
                hurt = AnimClient.clipName(graph, "hurt"),
                death = AnimClient.clipName(graph, "death")
            )
        }
    }
}

/** 图默认剪辑集的动画库位置（GeckoLib 的 getAnimationResource 要一个）；没配动画时给一个占位 */
object AnimLibraries {
    private val FALLBACK: ResourceLocation = IdentifierBridge.of(Lantern.MOD_ID, "animations/none.animation.json")

    fun locationOf(graph: String?): ResourceLocation {
        val library = AnimClient.defaultLibrary(graph) ?: return FALLBACK
        return if (library.contains(':')) ResourceLocation.tryParse(library) ?: FALLBACK
        else IdentifierBridge.of(Lantern.MOD_ID, library)
    }
}
