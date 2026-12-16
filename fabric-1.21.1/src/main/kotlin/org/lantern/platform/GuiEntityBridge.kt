package org.lantern.platform

import com.mojang.authlib.GameProfile
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.RemotePlayer
import net.minecraft.client.resources.PlayerSkin
import net.minecraft.resources.ResourceLocation
import net.minecraft.world.entity.player.Player
import org.joml.Quaternionf

/** uix 纸娃娃用到的版本差异 API */
object GuiEntityBridge {

    private val STEVE = PlayerSkin(
        ResourceLocation.withDefaultNamespace("textures/entity/player/wide/steve.png"), null, null, null, PlayerSkin.Model.WIDE, true
    )
    private val ALEX = PlayerSkin(
        ResourceLocation.withDefaultNamespace("textures/entity/player/slim/alex.png"), null, null, null, PlayerSkin.Model.SLIM, true
    )

    /** 不在视野里的在线玩家的替身：不进世界，皮肤固定 Steve / Alex */
    @JvmStatic
    fun fakePlayer(level: ClientLevel, profile: GameProfile, slim: Boolean): Player {
        val skin = if (slim) ALEX else STEVE
        return object : RemotePlayer(level, profile) {
            override fun getSkin(): PlayerSkin = skin
        }
    }

    /** 画纸娃娃时覆盖的相机朝向（名牌这类朝相机的东西按它摆），[tilt] 是整体俯仰 */
    @JvmStatic
    fun cameraOrientation(tilt: Quaternionf): Quaternionf = tilt.conjugate(Quaternionf()).rotateY(Math.PI.toFloat())
}
