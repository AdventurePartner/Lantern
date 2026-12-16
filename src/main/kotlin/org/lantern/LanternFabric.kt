package org.lantern

import net.fabricmc.api.ClientModInitializer
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper
import net.fabricmc.fabric.api.client.model.loading.v1.ModelLoadingPlugin
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents
import net.fabricmc.fabric.api.client.rendering.v1.CoreShaderRegistrationCallback
import net.fabricmc.fabric.api.client.rendering.v1.LivingEntityFeatureRendererRegistrationCallback
import com.mojang.blaze3d.vertex.DefaultVertexFormat
import org.lantern.uix.backdrop.BackdropRenderer
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.fabricmc.fabric.api.resource.ResourceManagerHelper
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientEntityEvents
import net.minecraft.client.model.PlayerModel
import net.minecraft.client.player.AbstractClientPlayer
import net.minecraft.client.renderer.blockentity.BlockEntityRenderers
import net.minecraft.client.renderer.entity.RenderLayerParent
import net.minecraft.client.renderer.entity.player.PlayerRenderer
import net.fabricmc.fabric.api.resource.SimpleSynchronousResourceReloadListener
import org.lantern.costume.renderer.CostumeRenderLayer
import org.lantern.item.plugin.LanternModelPlugin
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.entity.EntityRendererProvider
import net.minecraft.client.renderer.MultiBufferSource
import net.minecraft.resources.ResourceLocation
import org.lantern.platform.IdentifierBridge
import net.minecraft.server.packs.PackType
import net.minecraft.server.packs.resources.ResourceManager
import org.lantern.internal.handler.CycleHandler
import org.lantern.internal.handler.LocalPackLoader
import org.lantern.internal.handler.ResourceHandler
import org.lantern.internal.handler.SessionCleanup
import org.lantern.internal.handler.TextureHandler
import org.lantern.internal.listen.FabricClientListener
import org.lantern.model.block.LanternBlockEntity
import org.lantern.model.block.LanternBlockRenderer
import org.lantern.model.handler.BlockRendererHandler
import org.lantern.model.handler.RenderReadinessReport
import org.lantern.internal.network.PacketNetwork
import org.lantern.model.util.EntityStateUtil
import org.lantern.uix.input.ScreenPointerInput
import org.lantern.uix.renderer.CanvasRenderer
import org.lantern.worldimage.WorldImageRenderer
import org.slf4j.LoggerFactory

class LanternFabric : ClientModInitializer {

    override fun onInitializeClient() {
        // 获取日志管道
        Lantern.logger = LoggerFactory.getLogger(Lantern.MOD_ID)
        Lantern.logger.info("Lantern Fabric initializing... [BUILD v20260405-barrel-renderer]")

        // GeckoLib 4.7+ 不再需要手动初始化
        Lantern.logger.info("Initialized GeckoLib successfully")
        // 首轮资源重载前预载本地包，启动时 GeckoLib 扫描烘焙即可命中模型文件
        LocalPackLoader.reload()

        // 注册自定义方块 BlockEntityType + 渲染器
        LanternBlockEntity.register()
        BlockEntityRenderers.register(LanternBlockEntity.TYPE) { LanternBlockRenderer() }
        // barrel (open=true) 的自定义方块渲染——通过标准 block entity 渲染阶段，Iris/Sodium 完全支持
        BlockEntityRenderers.register(net.minecraft.world.level.block.entity.BlockEntityType.BARREL) {
            org.lantern.model.block.TrackedBarrelRenderer(it)
        }
        Lantern.logger.info("Registered custom block entity renderers (LanternBlockEntity + BarrelBlockEntity)")

        // 注册客户端事件
        registerClientEvents()
        registerCostumeRenderLayer()
        FabricClientListener.register()

        // 实体卸载时清理位置缓存与外观渲染器，防止长期游玩内存无上限增长
        ClientEntityEvents.ENTITY_UNLOAD.register { entity, _ ->
            EntityStateUtil.cleanupEntityPosition(entity.id)
            SessionCleanup.onEntityLeave(entity)
        }

        ClientPlayConnectionEvents.DISCONNECT.register { _, _ ->
            PacketNetwork.clearPendingMainChunks()
            SessionCleanup.onDisconnect()
            org.lantern.feature.FeatureHooks.onDisconnect()
            FabricClientListener.clearInputState()
        }

        // 原版界面上的 overlay 与聊天栏里的 HUD：按下/松开/滚轮（拖动在渲染时按帧推进）
        ScreenEvents.BEFORE_INIT.register { _, screen, _, _ ->
            ScreenMouseEvents.allowMouseClick(screen).register { scr, mouseX, mouseY, button ->
                !ScreenPointerInput.press(scr, mouseX, mouseY, button)
            }
            ScreenMouseEvents.allowMouseRelease(screen).register { scr, mouseX, mouseY, button ->
                !ScreenPointerInput.release(scr, mouseX, mouseY, button)
            }
            ScreenMouseEvents.allowMouseScroll(screen).register { scr, mouseX, mouseY, scrollX, scrollY ->
                !ScreenPointerInput.scroll(scr, mouseX, mouseY, scrollX, scrollY)
            }
        }

        // 注册网络包
        PacketNetwork.registerPackets()
        org.lantern.feature.FeatureHooks.register(PacketNetwork::sendUiScriptFrame)
        Lantern.logger.info("Registered communication data packets")

        // 注册自定义物品模型插件（纯代码烘焙，不需要 JSON 文件）
        ModelLoadingPlugin.register(LanternModelPlugin)

        // 注册资源重载监听器
        registerResourceReloadListener()
        registerBackdropShaders()

        Lantern.logger.info("Lantern Fabric initialized successfully!")
    }

    private fun registerClientEvents() {
        // 注册客户端 tick 事件，用于初始化 EntityRendererProvider.Context
        ClientTickEvents.END_CLIENT_TICK.register { client ->
            if (CycleHandler.context == null && client.level != null) {
                CycleHandler.context = EntityRendererProvider.Context(
                    client.entityRenderDispatcher,
                    client.itemRenderer,
                    client.blockRenderer,
                    client.entityRenderDispatcher.itemInHandRenderer,
                    client.resourceManager,
                    client.entityModels,
                    client.font
                )
            }
            TextureHandler.tick()
            RenderReadinessReport.tick()
        }

        // 全链路诊断：首次 AFTER_ENTITIES 时检查每个 tracked 位置的实际状态
        var diagDone = false
        WorldRenderEvents.AFTER_ENTITIES.register { _ ->
            if (diagDone) return@register
            val level = Minecraft.getInstance().level ?: return@register
            val positions = BlockRendererHandler.getAllTrackedPositions()
            if (positions.isEmpty()) return@register
            diagDone = true
            Lantern.logger.info("[Lantern] ====== RENDER PIPELINE DIAGNOSTIC ({} tracked positions) ======", positions.size)
            var idx = 0
            for ((pos, variation) in positions) {
                if (idx >= 5) {
                    Lantern.logger.info("[Lantern]   ... and {} more", positions.size - 5)
                    break
                }
                val state = level.getBlockState(pos)
                val be = level.getBlockEntity(pos)
                val beType = be?.type?.let { net.minecraft.core.registries.BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(it) }
                val renderShape = state.renderShape
                val isBarrel = state.`is`(net.minecraft.world.level.block.Blocks.BARREL)
                val isOpen = if (isBarrel) state.getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.OPEN) else false
                val hasWrapper = BlockRendererHandler.getWrapperByPos(pos) != null
                val blockId = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.block)
                Lantern.logger.info(
                    "[Lantern]   pos={} blockId={} isBarrel={} open={} renderShape={} beType={} hasWrapper={} variation={}",
                    pos, blockId, isBarrel, isOpen, renderShape, beType, hasWrapper, variation
                )
                idx++
            }
            // 检查 TrackedBarrelRenderer 是否注册
            val ctx = Minecraft.getInstance()
            val rendererDispatcher = ctx.blockEntityRenderDispatcher
            val testBE = level.getBlockEntity(positions.first().first)
            if (testBE != null) {
                val renderer = rendererDispatcher.getRenderer(testBE)
                Lantern.logger.info("[Lantern]   BlockEntityRenderer for first pos: {}", renderer?.javaClass?.name ?: "NULL")
            } else {
                Lantern.logger.info("[Lantern]   No BlockEntity at first tracked position!")
            }
            Lantern.logger.info("[Lantern] ====== END DIAGNOSTIC ======")
        }

        // 世界图片：实体阶段之后画世界空间面片/文字。顶点写进实体批处理缓冲，
        // 随实体阶段收尾的统一 endBatch 一起提交，这里不单独 flush
        WorldRenderEvents.AFTER_ENTITIES.register { context ->
            val consumers = context.consumers() as? MultiBufferSource.BufferSource ?: return@register
            val matrixStack = context.matrixStack() ?: return@register
            WorldImageRenderer.render(
                matrixStack, consumers, context.camera(),
                context.tickCounter().getGameTimeDeltaPartialTick(false)
            )
        }
    }

    private fun registerCostumeRenderLayer() {
        LivingEntityFeatureRendererRegistrationCallback.EVENT.register { _, entityRenderer, registrationHelper, _ ->
            if (entityRenderer is PlayerRenderer) {
                @Suppress("UNCHECKED_CAST")
                val parent = entityRenderer as RenderLayerParent<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>>
                registrationHelper.register(CostumeRenderLayer(parent))
            }
        }
    }

    /** 毛玻璃模糊与液态玻璃用的核心着色器（assets/lantern/shaders/core/），资源重载后回调给新实例 */
    private fun registerBackdropShaders() {
        CoreShaderRegistrationCallback.EVENT.register { context ->
            context.register(IdentifierBridge.of(Lantern.MOD_ID, "lantern_backdrop_down"), DefaultVertexFormat.POSITION) {
                BackdropRenderer.downShader = it
            }
            context.register(IdentifierBridge.of(Lantern.MOD_ID, "lantern_backdrop_up"), DefaultVertexFormat.POSITION) {
                BackdropRenderer.upShader = it
            }
            context.register(IdentifierBridge.of(Lantern.MOD_ID, "lantern_backdrop_liquid"), DefaultVertexFormat.POSITION) {
                BackdropRenderer.liquidShader = it
            }
        }
    }

    private fun registerResourceReloadListener() {
        ResourceManagerHelper.get(PackType.CLIENT_RESOURCES).registerReloadListener(
            object : SimpleSynchronousResourceReloadListener {
                override fun getFabricId(): ResourceLocation {
                    return IdentifierBridge.of(Lantern.MOD_ID, "reload_listener")
                }

                override fun onResourceManagerReload(manager: ResourceManager) {
                    ResourceHandler.reload()
                }
            }
        )
    }
}
