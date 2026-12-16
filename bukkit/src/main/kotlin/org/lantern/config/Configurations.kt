package org.lantern.config

import org.bukkit.configuration.file.FileConfiguration
import org.bukkit.configuration.file.YamlConfiguration
import org.lantern.LanternPlugin
import org.lantern.cache.BlockModelCache
import org.lantern.cache.CostumeCache
import org.lantern.cache.ItemIconCache
import org.lantern.cache.KeyCache
import org.lantern.handler.CacheHandler

object Configurations {
    val plugin: LanternPlugin by lazy { LanternPlugin.instance }

    lateinit var characters: FileConfiguration
    lateinit var models: FileConfiguration
    lateinit var costumes: FileConfiguration

    fun load() {
        plugin.saveDefaultConfig()
        plugin.reloadConfig()

        LanternPlugin.instance.saveResource("characters.yml", "characters.yml", false) {
            characters = YamlConfiguration.loadConfiguration(it)
        }
        LanternPlugin.instance.saveResource("entityModels.yml", "entityModels.yml", false) {
            models = YamlConfiguration.loadConfiguration(it)
        }
        LanternPlugin.instance.saveResource("keys.yml", "keys.yml", false) {
            CacheHandler.keys.clear()
            val data = YamlConfiguration.loadConfiguration(it)
            data.getKeys(false).forEach { key ->
                val section = data.getConfigurationSection(key) ?: return@forEach
                CacheHandler.keys[key.lowercase()] = KeyCache(section)
            }
        }
        // 相机配置依赖 keys.yml 先加载（键位冲突检测）
        LanternPlugin.instance.saveResource("camera.yml", "camera.yml", false) {
            org.lantern.camera.ShoulderCameraService.load(YamlConfiguration.loadConfiguration(it))
        }
        LanternPlugin.instance.saveResource("itemIcons.yml", "itemIcons.yml", false) {
            CacheHandler.itemIcons.clear()
            val data = YamlConfiguration.loadConfiguration(it)
            data.getKeys(false).forEach { i ->
                val section = data.getConfigurationSection(i) ?: return@forEach
                CacheHandler.itemIcons[i.toInt()] = ItemIconCache(section)
            }
        }
        LanternPlugin.instance.saveResource("costumes.yml", "costumes.yml", false) {
            CacheHandler.costumes.clear()
            val data = YamlConfiguration.loadConfiguration(it)
            CacheHandler.defaultPlayerCostume = data.getString("player-default.costume")
                ?.takeIf { costume -> costume.isNotEmpty() && data.getConfigurationSection(costume) != null }
            data.getKeys(false).forEach { key ->
                // player-default 是配置节不是外观条目，跳过（否则空 geo 条目会下发客户端）
                if (key == "player-default") return@forEach
                val section = data.getConfigurationSection(key) ?: return@forEach
                CacheHandler.costumes[key] = CostumeCache(section)
            }
        }
        LanternPlugin.instance.saveResource("blockModels.yml", "blockModels.yml", false) {
            CacheHandler.blockModels.clear()
            val data = YamlConfiguration.loadConfiguration(it)
            data.getKeys(false).forEach { key ->
                val section = data.getConfigurationSection(key) ?: return@forEach
                CacheHandler.blockModels[key] = BlockModelCache(section)
            }
            CacheHandler.rebuildBlockModelIndices()
        }
        LanternPlugin.instance.saveResource("worldImages.yml", "worldImages.yml", false) {
            CacheHandler.worldImages = org.lantern.cache.WorldImageCache(YamlConfiguration.loadConfiguration(it))
        }
        // 挂着的称号引用的模板被删了就撤下（客户端按新模板表重新解析时也会丢掉它）
        org.lantern.worldimage.AttachedImages.onTemplatesReloaded()
        UiConfigurations.load()
        WardrobeConfig.load()
        // 动画定义要读外观与模型的 animation 绑定，必须在它们之后
        org.lantern.animation.AnimationRegistry.load(plugin)
    }
}