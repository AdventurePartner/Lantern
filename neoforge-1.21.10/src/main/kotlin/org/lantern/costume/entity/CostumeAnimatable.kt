package org.lantern.costume.entity

import org.lantern.costume.renderstate.CostumeRenderData
import org.lantern.model.enums.EntityAnimationState
import org.lantern.anim.PartClips
import software.bernie.geckolib.animatable.GeoAnimatable
import software.bernie.geckolib.animatable.instance.AnimatableInstanceCache
import software.bernie.geckolib.animatable.manager.AnimatableManager
import software.bernie.geckolib.animatable.processing.AnimationController
import software.bernie.geckolib.animation.PlayState
import software.bernie.geckolib.animation.RawAnimation
import software.bernie.geckolib.util.ClientUtil
import software.bernie.geckolib.util.GeckoLibUtil
import java.util.concurrent.ConcurrentHashMap

/**
 * @param clips 贴身部件控制器用的剪辑名；现取而不是构造时定死——动画定义可能晚于外观到达
 * @param hostDriven 玩家整替外观：骨骼由 Lantern 动画图写入，不注册 GeckoLib 控制器
 */
class CostumeAnimatable(
    private val clips: () -> PartClips,
    private val hostDriven: Boolean = false
) : GeoAnimatable {
    private val cache = GeckoLibUtil.createInstanceCache(this)
    private val loopAnimations = ConcurrentHashMap<String, RawAnimation>()
    private val playAnimations = ConcurrentHashMap<String, RawAnimation>()

    override fun registerControllers(controllers: AnimatableManager.ControllerRegistrar) {
        // hostDriven：AnimationHost 是骨骼唯一写入方，不注册任何谓词控制器
        if (hostDriven) return
        controllers.add(
            AnimationController<CostumeAnimatable>("costume", 5) { test ->
                val animations = clips()
                when (requireNotNull(test.getData(CostumeRenderData.ANIMATION_STATE))) {
                    EntityAnimationState.DEATH -> animations.death?.let { test.setAndContinue(play(it)) }
                    EntityAnimationState.HURT -> animations.hurt?.let { test.setAndContinue(play(it)) }
                    EntityAnimationState.ATTACK -> animations.attack?.let { test.setAndContinue(loop(it)) }
                    EntityAnimationState.WALK -> test.setAndContinue(loop(animations.walk))
                    EntityAnimationState.IDLE -> test.setAndContinue(loop(animations.idle))
                } ?: test.setAndContinue(loop(animations.idle))
            }
        )
    }

    override fun getAnimatableInstanceCache(): AnimatableInstanceCache = cache

    override fun getTick(obj: Any?): Double = ClientUtil.getCurrentTick()

    private fun loop(name: String): RawAnimation =
        loopAnimations.computeIfAbsent(name) { RawAnimation.begin().thenLoop(it) }

    private fun play(name: String): RawAnimation =
        playAnimations.computeIfAbsent(name) { RawAnimation.begin().thenPlay(it) }
}
