package org.lantern.internal.mixin.input;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.lantern.animation.AnimationHost;
import org.lantern.core.input.InputLockStore;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 输入锁：攻击键与使用键；以及把左键交给连招。Fabric 1.21.1、NeoForge 1.21.1、Forge 1.20.1 共用。
 *
 * 在 startAttack 头部拦下而不是只跳过结算：原版在它内部挥手，挥手照发的话
 * swinging 上升沿一到，连招照样起。持续挖掘（continueAttack）改成“松开”分支，
 * 由原版自己 stopDestroyBlock，不会留下卡住的挖掘进度
 */
@Mixin(Minecraft.class)
public abstract class MinecraftInputLockMixin {

    @Inject(method = "startAttack", at = @At("HEAD"), cancellable = true)
    private void lantern$lockAttack(CallbackInfoReturnable<Boolean> cir) {
        if (InputLockStore.isLocked("attack")) {
            cir.setReturnValue(false);
        }
    }

    /**
     * 压制原版攻击的连招接管这一下时不发原版攻击，挥手照发（连招靠挥手上升沿起）。
     * 原版攻击包比连招起播上报早一帧到服务端，不在这里拦，每轮第一下会漏出原版伤害
     */
    @Redirect(
        method = "startAttack",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;attack(Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/entity/Entity;)V"
        )
    )
    private void lantern$attackUnlessCombo(MultiPlayerGameMode gameMode, Player player, Entity target) {
        if (AnimationHost.ownerTakesMeleeClick()) {
            // 原版 attack 里会重置蓄力，照做，准星下的攻击冷却指示与出刀一致
            player.resetAttackStrengthTicker();
            return;
        }
        gameMode.attack(player, target);
    }

    @ModifyVariable(method = "continueAttack", at = @At("HEAD"), argsOnly = true)
    private boolean lantern$lockContinueAttack(boolean leftClick) {
        return leftClick && !InputLockStore.isLocked("attack");
    }

    @Inject(method = "startUseItem", at = @At("HEAD"), cancellable = true)
    private void lantern$lockUse(CallbackInfo ci) {
        if (InputLockStore.isLocked("use")) {
            ci.cancel();
        }
    }
}
