package org.lantern.internal.mixin.renderer;

import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.network.chat.FormattedText;
import org.lantern.internal.handler.ResourceHandler;
import org.lantern.uix.widget.entity.EntityDollContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(EntityRenderer.class)
public abstract class EntityRendererMixin {

    /**
     * 名牌居中偏移通过 Font.width() 计算，但自定义图片字符的实际渲染宽度
     * (CharacterWrapper.wide) 大于标准字形宽度，导致名牌整体向右偏移。
     * 重定向宽度计算，把图片字符的额外宽度加进去。
     */
    @Redirect(
        method = "renderNameTag",
        at = @At(value = "INVOKE",
                  target = "Lnet/minecraft/client/gui/Font;width(Lnet/minecraft/network/chat/FormattedText;)I",
                  ordinal = 0)
    )
    private int lantern$adjustNameTagWidth(Font font, FormattedText text) {
        return ResourceHandler.INSTANCE.getAdjustedWidth(font, text);
    }

    /** 界面纸娃娃不画名牌（玩家的计分板行、实体模型的名牌最终都走这里） */
    @Inject(method = "renderNameTag", at = @At("HEAD"), cancellable = true)
    private void lantern$skipNameTagInDoll(CallbackInfo ci) {
        if (EntityDollContext.getDrawing()) {
            ci.cancel();
        }
    }
}
