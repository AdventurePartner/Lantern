package org.lantern.internal.mixin.accessor;

import net.minecraft.client.gui.font.FontManager;
import net.minecraft.client.gui.font.FontSet;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.Map;

/** 已加载的字体表：没加载的字体原版会画成缺字方框，uix 改用默认字体 */
@Mixin(FontManager.class)
public interface FontManagerAccessor {
    @Accessor("fontSets")
    Map<ResourceLocation, FontSet> lantern$getFontSets();
}
