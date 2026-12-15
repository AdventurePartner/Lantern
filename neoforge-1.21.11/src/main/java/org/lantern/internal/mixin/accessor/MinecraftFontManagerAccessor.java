package org.lantern.internal.mixin.accessor;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.font.FontManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** uix 的 `font-family`：查字体是否已加载、单独重载字体（FontBridge） */
@Mixin(Minecraft.class)
public interface MinecraftFontManagerAccessor {
    @Accessor("fontManager")
    FontManager lantern$getFontManager();
}
