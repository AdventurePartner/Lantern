package org.lantern.platform

import com.mojang.authlib.GameProfile
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.RemotePlayer
import net.minecraft.core.ClientAsset
import net.minecraft.resources.ResourceLocation
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.player.PlayerModelType
import net.minecraft.world.entity.player.PlayerSkin

/** uix 纸娃娃用到的版本差异 API */
object GuiEntityBridge {

    private val STEVE = PlayerSkin(
        ClientAsset.ResourceTexture(ResourceLocation.withDefaultNamespace("entity/player/wide/steve")), null, null, PlayerModelType.WIDE, true
    )
    private val ALEX = PlayerSkin(
        ClientAsset.ResourceTexture(ResourceLocation.withDefaultNamespace("entity/player/slim/alex")), null, null, PlayerModelType.SLIM, true
    )

    /** 不在视野里的在线玩家的替身：不进世界，皮肤固定 Steve / Alex */
    @JvmStatic
    fun fakePlayer(level: ClientLevel, profile: GameProfile, slim: Boolean): Player {
        val skin = if (slim) ALEX else STEVE
        return object : RemotePlayer(level, profile) {
            override fun getSkin(): PlayerSkin = skin
        }
    }
}
