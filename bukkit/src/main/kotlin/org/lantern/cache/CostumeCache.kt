package org.lantern.cache

import com.google.gson.JsonObject
import org.bukkit.configuration.ConfigurationSection
import org.lantern.animation.AnimationRegistry

class CostumeCache(section: ConfigurationSection) {
    val displayName: String = section.getString("display-name") ?: ""
    val geo: String = section.getString("geo") ?: ""
    val texture: String = section.getString("texture") ?: ""

    /**
     * 动画绑定：`animation: {graph, rig, library, clips}`。由 AnimationRegistry 打包成图，
     * 下发时只带图 id。没配则外观不播动画
     */
    val animation: JsonObject? = section.getConfigurationSection("animation")?.let { AnimationRegistry.sectionToJson(it) }

    /** 还在用旧的 animations.states 写法（加载时报错提示改写） */
    val legacyAnimations: Boolean = section.contains("animations")

    val scale: Double = section.getDouble("scale", 1.0)
    val offsetX: Double = section.getDouble("offset.x", 0.0)
    val offsetY: Double = section.getDouble("offset.y", 0.0)
    val offsetZ: Double = section.getDouble("offset.z", 0.0)
    val slot: String = section.getString("slot") ?: "full_body"
    val boneSync: Boolean = section.getBoolean("bone-sync", true)

    /** 玩家整替外观：客户端由动画图驱动、替换原版玩家模型 */
    val hostDriven: Boolean = section.getBoolean("host-driven", false)
    val boneMappingHead: String = section.getString("bone-mapping.head") ?: "head"
    val boneMappingBody: String = section.getString("bone-mapping.body") ?: "body"
    val boneMappingLeftArm: String = section.getString("bone-mapping.left_arm") ?: "left_arm"
    val boneMappingRightArm: String = section.getString("bone-mapping.right_arm") ?: "right_arm"
    val boneMappingLeftLeg: String = section.getString("bone-mapping.left_leg") ?: "left_leg"
    val boneMappingRightLeg: String = section.getString("bone-mapping.right_leg") ?: "right_leg"
}
