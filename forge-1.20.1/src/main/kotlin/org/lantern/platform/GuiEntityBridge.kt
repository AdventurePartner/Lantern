package org.lantern.platform

import com.mojang.authlib.GameProfile
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.RemotePlayer
import net.minecraft.resources.ResourceLocation
import net.minecraft.world.entity.player.Player
import org.joml.Quaternionf

/** uix 纸娃娃用到的版本差异 API */
object GuiEntityBridge {

    private val STEVE = ResourceLocation("textures/entity/player/wide/steve.png")
    private val ALEX = ResourceLocation("textures/entity/player/slim/alex.png")

    /** 不在视野里的在线玩家的替身：不进世界，皮肤固定 Steve / Alex */
    @JvmStatic
    fun fakePlayer(level: ClientLevel, profile: GameProfile, slim: Boolean): Player =
        object : RemotePlayer(level, profile) {
            override fun getSkinTextureLocation(): ResourceLocation = if (slim) ALEX else STEVE
            override fun getModelName(): String = if (slim) "slim" else "default"
        }

    /** 画纸娃娃时覆盖的相机朝向（名牌这类朝相机的东西按它摆），[tilt] 是整体俯仰；1.20.1 的相机四元数没有多转的半圈 */
    @JvmStatic
    fun cameraOrientation(tilt: Quaternionf): Quaternionf = Quaternionf(tilt).conjugate()
}
