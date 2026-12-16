package org.lantern

import com.aystudio.core.bukkit.plugin.AyPlugin
import org.bukkit.Bukkit
import org.lantern.channel.LanternChannelMessageListener
import org.lantern.command.LanternCommand
import org.lantern.config.Configurations
import org.lantern.handler.CustomBlockTracker
import org.lantern.handler.CostumeAssignmentHandler
import org.lantern.listen.BlockListener
import org.lantern.listen.PlayerListener
import org.lantern.listen.WardrobeListener
import org.lantern.config.UiConfigurations
import org.lantern.placeholder.PlaceholderService

class LanternPlugin : AyPlugin() {

    companion object {
        lateinit var instance: LanternPlugin
    }

    lateinit var channelListener: LanternChannelMessageListener
        private set

    override fun onEnable() {
        instance = this
        Configurations.load()
        // 动作时间线每刻推进；服务端参数每半秒做一轮规则重算与视野补发
        org.lantern.animation.ActionAuthority.start(this)
        org.lantern.animation.ParamService.start(this)
        // 载体绑定：每秒一轮回收到期/失效条目，并对进入宿主视野的玩家补发
        org.lantern.bind.BindRegistry.start(this)
        // 挂在实体上的世界图片：每秒一轮对走进范围的玩家补发、回收确认消失的实体
        org.lantern.worldimage.AttachedImages.start(this)
        CustomBlockTracker.load()
        CustomBlockTracker.startAutoSave(this)
        CostumeAssignmentHandler.load()
        CostumeAssignmentHandler.startAutoSave(this)
        // 注册监听器
        Bukkit.getPluginManager().registerEvents(PlayerListener(), this)
        Bukkit.getPluginManager().registerEvents(BlockListener(), this)
        Bukkit.getPluginManager().registerEvents(WardrobeListener(), this)
        Bukkit.getPluginManager().registerEvents(org.lantern.animation.ActionListener(), this)
        // 伤害数值弹出（世界图片系统的首个应用）
        Bukkit.getPluginManager().registerEvents(org.lantern.listen.DamageNumberListener(), this)
        Bukkit.getPluginManager().registerEvents(org.lantern.worldimage.AttachedImageListener(), this)
        // 注册消息通道
        Bukkit.getMessenger().registerOutgoingPluginChannel(this, "lantern:main")
        channelListener = LanternChannelMessageListener()
        Bukkit.getMessenger().registerIncomingPluginChannel(this, "lantern:main", channelListener)
        // 注册命令
        getCommand("lantern")?.let {
            val cmd = LanternCommand()
            it.setExecutor(cmd)
            it.tabCompleter = cmd
        }
        // 启动 PlaceholderAPI 变量推送（依赖 UiConfigurations 已加载）
        PlaceholderService.load(UiConfigurations.getPlaceholderConfigs())
        // MythicMobs 集成（softdepend，未安装时跳过；加载失败不影响主功能）
        if (Bukkit.getPluginManager().getPlugin("MythicMobs") != null) {
            runCatching { org.lantern.mythic.MythicIntegration.register(this) }
                .onFailure { logger.warning("MythicMobs integration failed to load: ${it.message}") }
        }
    }

    override fun onDisable() {
        PlaceholderService.stopAll()
        org.lantern.animation.ActionAuthority.shutdown()
        org.lantern.animation.ParamService.stop()
        org.lantern.bind.BindRegistry.reset()
        org.lantern.worldimage.AttachedImages.reset()
        org.lantern.input.InputLockManager.reset()
        CustomBlockTracker.stopAutoSave()
        CustomBlockTracker.save()
        CostumeAssignmentHandler.stopAutoSave()
        CostumeAssignmentHandler.save()
    }
}