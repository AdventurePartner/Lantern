package org.lantern.platform

import net.minecraft.Util
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.font.FontManager
import net.minecraft.network.chat.FontDescription
import net.minecraft.network.chat.Style
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.packs.resources.PreparableReloadListener
import net.minecraft.server.packs.resources.ResourceManager
import org.lantern.internal.mixin.accessor.FontManagerAccessor
import org.lantern.internal.mixin.accessor.MinecraftFontManagerAccessor
import java.util.concurrent.CompletableFuture

/** uix `font-family` 用到的字体 API（1.21.9 起 Style 的字体是 FontDescription）。 */
object FontBridge {

    @JvmStatic
    fun withFont(style: Style, font: ResourceLocation): Style = style.withFont(FontDescription.Resource(font))

    @JvmStatic
    fun isLoaded(font: ResourceLocation): Boolean =
        (fontManager() as FontManagerAccessor).`lantern$getFontSets`().containsKey(font)

    /** 单独跑一遍原版字体的 reload listener：后台读字体文件，主线程换表，不触发整包重载 */
    @JvmStatic
    fun reload(manager: ResourceManager): CompletableFuture<Void> = fontManager().reload(
        PreparableReloadListener.SharedState(manager), Util.backgroundExecutor(), ImmediateBarrier, Minecraft.getInstance()
    )

    /** 原版默认字体当前的 FontSet：每次字体重载（整包或单独）都会换成新实例，用来察觉字体换过 */
    @JvmStatic
    fun defaultFontSet(): Any? =
        (fontManager() as FontManagerAccessor).`lantern$getFontSets`()[Minecraft.DEFAULT_FONT]

    private fun fontManager(): FontManager =
        (Minecraft.getInstance() as MinecraftFontManagerAccessor).`lantern$getFontManager`()

    private object ImmediateBarrier : PreparableReloadListener.PreparationBarrier {
        override fun <T> wait(value: T): CompletableFuture<T> = CompletableFuture.completedFuture(value)
    }
}
