package org.lantern.network

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import org.bukkit.Bukkit
import org.bukkit.configuration.file.FileConfiguration
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.bukkit.World
import org.lantern.handler.CustomBlockTracker
import org.lantern.LanternPlugin
import org.lantern.cache.BlockModelCache
import org.lantern.cache.CostumeCache
import org.lantern.cache.ItemIconCache
import org.lantern.cache.KeyCache
import org.lantern.config.ChatStyleJson
import org.lantern.config.Configurations
import org.lantern.config.UiConfigurations
import org.lantern.handler.CacheHandler
import org.lantern.handler.CostumeAssignmentHandler
import org.lantern.core.protocol.LanternProtocol
import org.lantern.util.TextUtil.colorify
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger


object NetworkHandler {

    // Cached serialized bytes for static (non-per-player) packets
    private var cachedCharactersBytes: ByteArray? = null
    private var cachedModelsBytes: ByteArray? = null
    private var cachedKeysBytes: ByteArray? = null
    private var cachedItemIconsBytes: ByteArray? = null
    private var cachedScreensBytes: ByteArray? = null
    private var cachedCostumesBytes: ByteArray? = null
    private var cachedBlockModelsBytes: ByteArray? = null
    private var cachedResourcePackKeyBytes: ByteArray? = null
    private var cachedChatChannelsBytes: ByteArray? = null
    private var cachedWorldImagesBytes: ByteArray? = null
    private val protocolInfoBytes = LanternProtocol.encodeProtocolInfo()
    private const val MAIN_CHANNEL = LanternProtocol.CHANNEL_MAIN
    /** lantern:main 的 opcode：22 世界图片配置 / 23 世界图片实例指令（与客户端分发表对齐） */
    private const val WORLD_IMAGES_PACKET_ID = 22
    private const val WORLD_IMAGE_COMMAND_PACKET_ID = 23
    /** 24 界面脚本消息（服务端 → 脚本 server.on） */
    private const val UI_SCRIPT_MESSAGE_PACKET_ID = 24
    private val chunkMessageIds = AtomicInteger()
    private val reportedSchemaMisses = ConcurrentHashMap.newKeySet<String>()


    fun invalidateCache() {
        cachedCharactersBytes = null
        cachedModelsBytes = null
        cachedKeysBytes = null
        cachedItemIconsBytes = null
        cachedScreensBytes = null
        cachedCostumesBytes = null
        cachedBlockModelsBytes = null
        cachedResourcePackKeyBytes = null
        cachedChatChannelsBytes = null
        cachedWorldImagesBytes = null
    }

    private fun serializePacket(internalPacketId: Int, obj: JsonObject): ByteArray =
        LanternProtocol.encodeS2C(internalPacketId, obj) { path -> reportSchemaMiss(internalPacketId, path) }

    /** 字段落进附加字段区：数据照样送达，只是带着键名多花字节，提示开发者补字段表 */
    private fun reportSchemaMiss(packetId: Int, path: String) {
        if (!reportedSchemaMisses.add("$packetId:$path")) return
        LanternPlugin.instance.logger.warning(
            "lantern:main packet $packetId 的字段 $path 不在 common-core PacketSchemas 里（或类型不符），" +
                "已带键名下发；补进字段表时记得把 PROTOCOL_VERSION 加一"
        )
    }

    private fun sendSerializedPacket(player: Player, bytes: ByteArray) {
        if (bytes.size <= LanternProtocol.MAX_FRAME_BYTES) {
            sendPluginMessage(player, bytes)
            return
        }

        LanternProtocol.splitIntoChunks(bytes, chunkMessageIds.incrementAndGet()).forEach {
            sendPluginMessage(player, it)
        }
    }

    private fun sendPluginMessage(player: Player, bytes: ByteArray) {
        try {
            player.sendPluginMessage(LanternPlugin.instance, MAIN_CHANNEL, bytes)
        } catch (e: IOException) {
            LanternPlugin.instance.logger.warning("Failed to send message to Forge client: " + e.message)
        }
    }

    fun sendPackets(player: Player) {
        // 版本包单独先发，其余数据下一 tick 再发：代理链路会打乱同一 tick 内插件消息的先后，
        // 旧版客户端在版本包之前收到的数据会直接丢掉
        sendPluginMessage(player, protocolInfoBytes)
        Bukkit.getScheduler().runTaskLater(LanternPlugin.instance, Runnable {
            if (player.isOnline) sendSyncData(player)
        }, 1L)
    }

    private fun sendSyncData(player: Player) {
        sendResourcePackKey(player)
        sendCharactersPacket(player, Configurations.characters)
        sendEntityModelsPacket(player, Configurations.models)
        sendKeyboards(player, CacheHandler.keys)
        org.lantern.camera.ShoulderCameraService.pushState(player)
        sendChatChannels(player, LanternPlugin.instance.config)
        sendItemIcons(player, CacheHandler.itemIcons)
        sendUiScreens(player, UiConfigurations.getScreens())
        sendCostumesPacket(player, CacheHandler.costumes)
        sendCostumeAssignment(player, CostumeAssignmentHandler.getAll())
        sendBlockModels(player, CacheHandler.blockModels)
        sendPlayerActions(player, CacheHandler.playerActions)
        sendWorldImages(player, CacheHandler.worldImages)
        sendBlockPositions(player)
        // 登录补发：绑定按宿主位置做半径广播，中途进服的玩家没收到过任何一条
        org.lantern.bind.BindRegistry.syncTo(player)

        // 延迟一秒发送同步结束包：新客户端据此后台刷新资源，旧客户端据此整包重载
        val reloadRunnable = Runnable { sendReloadResourceManagerPacket(player) }
        Bukkit.getScheduler().runTaskLater(LanternPlugin.instance, reloadRunnable, 20L)
    }

    /** packetId 22：世界图片模板与自定义动画（登录同步与 /lantern reload 都走这里，可缓存）。 */
    fun sendWorldImages(player: Player, cache: org.lantern.cache.WorldImageCache) {
        val bytes = cachedWorldImagesBytes ?: run {
            val images = com.google.gson.JsonObject()
            cache.images.forEach { (name, template) -> images.add(name, template) }
            val packet = com.google.gson.JsonObject()
            packet.add("images", images)
            packet.add("animations", cache.animations)
            serializePacket(WORLD_IMAGES_PACKET_ID, packet).also { cachedWorldImagesBytes = it }
        }
        sendSerializedPacket(player, bytes)
    }

    /** packetId 23：世界图片实例指令（spawn/remove/clear），瞬时态不缓存。 */
    fun sendWorldImageCommand(players: Collection<Player>, action: com.google.gson.JsonObject) {
        if (players.isEmpty()) return
        val bytes = serializePacket(WORLD_IMAGE_COMMAND_PACKET_ID, action)
        players.forEach { sendSerializedPacket(it, bytes) }
    }

    fun sendUiScreens(player: Player, screens: List<JsonObject>) {
        val bytes = cachedScreensBytes ?: run {
            val array = JsonArray()
            screens.forEach { array.add(it) }
            val packet = JsonObject()
            packet.add("screens", array)
            serializePacket(5, packet).also { cachedScreensBytes = it }
        }
        sendSerializedPacket(player, bytes)
    }

    fun sendOpenGui(player: Player, screenId: String) {
        val packet = JsonObject()
        packet.addProperty("screen-id", screenId)
        sendPacket(player, 6, packet)
    }

    /**
     * packetId 24：推给客户端界面脚本的消息，脚本里 `server.on(event, fn)` 接收；[data] 为 null 时脚本收到 null。
     * 玩家没打开那个界面时脚本照样收到（HUD 与提前准备数据都要用），没写脚本的界面直接忽略
     */
    fun sendUiScriptMessage(player: Player, screenId: String, event: String, data: com.google.gson.JsonElement? = null) {
        val packet = JsonObject()
        packet.addProperty("screen-id", screenId)
        packet.addProperty("event", event)
        if (data != null && !data.isJsonNull) packet.add("data", data)
        sendPacket(player, UI_SCRIPT_MESSAGE_PACKET_ID, packet)
    }

    fun sendCharactersPacket(player: Player, config: FileConfiguration) {
        val bytes = cachedCharactersBytes ?: run {
            val array = JsonArray()
            config.getKeys(false).forEach {
                val section = config.getConfigurationSection(it) ?: return@forEach
                val obj = JsonObject()
                obj.addProperty("character", section.getString("character"))
                obj.addProperty("texture", section.getString("texture"))
                obj.addProperty("width", section.getDouble("width"))
                obj.addProperty("height", section.getDouble("height"))
                obj.addProperty("wide", section.getDouble("wide"))
                obj.addProperty("offset-x", section.getDouble("offset-x", 0.0))
                obj.addProperty("offset-y", section.getDouble("offset-y", 0.0))
                array.add(obj)
            }
            val packet = JsonObject()
            packet.add("characters", array)
            serializePacket(1, packet).also { cachedCharactersBytes = it }
        }
        sendSerializedPacket(player, bytes)
    }

    fun sendEntityModelsPacket(player: Player, config: FileConfiguration) {
        val bytes = cachedModelsBytes ?: run {
            val array = JsonArray()
            config.getKeys(false).forEach {
                val section = config.getConfigurationSection(it) ?: return@forEach
                val name = section.getString("name")
                val geo = section.getString("geo")
                val texture = section.getString("texture")
                // 必填字段缺失会让客户端解析崩溃或模型静默不渲染，服务端提前拦截并告警
                if (name.isNullOrBlank() || geo.isNullOrBlank() || texture.isNullOrBlank()) {
                    LanternPlugin.instance.logger.warning(
                        "entityModels.yml 的 $it 缺少必填字段（name=$name, geo=$geo, texture=$texture），已跳过下发"
                    )
                    return@forEach
                }
                if (!geo.startsWith("geo/")) {
                    LanternPlugin.instance.logger.warning(
                        "entityModels.yml 的 $it.geo = \"$geo\" 不以 geo/ 开头：GeckoLib 只扫描客户端 assets/lantern/geo/，该模型大概率不会渲染"
                    )
                }
                val animationFile = section.getConfigurationSection("animations")?.getString("file")
                    ?: section.getString("animation")
                if (!animationFile.isNullOrBlank() && !animationFile.startsWith("animations/")) {
                    LanternPlugin.instance.logger.warning(
                        "entityModels.yml 的 $it 动画文件 = \"$animationFile\" 不以 animations/ 开头：GeckoLib 只扫描客户端 assets/lantern/animations/"
                    )
                }
                val obj = JsonObject()
                obj.addProperty("name", name.colorify())
                obj.addProperty("geo", geo)
                obj.addProperty("texture", texture)

                // 支持新格式 animations 和旧格式 animation
                if (section.contains("animations")) {
                    val animationsSection = section.getConfigurationSection("animations")
                    if (animationsSection != null) {
                        val animationsObj = JsonObject()
                        animationsObj.addProperty("file", animationsSection.getString("file"))

                        // 解析 states：任意状态 key，值支持动画名简写或展开（animation/mode/transition 三字段）
                        if (animationsSection.contains("states")) {
                            val statesSection = animationsSection.getConfigurationSection("states")
                            if (statesSection != null) {
                                animationsObj.add("states", buildStatesJson(statesSection))
                            }
                        }
                        obj.add("animations", animationsObj)
                    }
                } else {
                    // 旧格式
                    obj.addProperty("animation", section.getString("animation"))
                }

                obj.addProperty("scale", section.getDouble("scale"))
                obj.addProperty("height", section.getDouble("height"))
                obj.addProperty("width", section.getDouble("width"))
                obj.addProperty("hidden", section.getBoolean("hidden"))
                obj.addProperty("offset-y", section.getDouble("offset-y"))
                array.add(obj)
            }
            val packet = JsonObject()
            packet.add("models", array)
            serializePacket(2, packet).also { cachedModelsBytes = it }
        }
        sendSerializedPacket(player, bytes)
    }

    fun sendKeyboards(player: Player, keys: Map<String, KeyCache>) {
        val bytes = cachedKeysBytes ?: run {
            val array = JsonArray()
            keys.forEach { (k, v) ->
                val obj = JsonObject()
                obj.addProperty("key", k)
                obj.addProperty("press", v.press)
                array.add(obj)
            }
            // 相机微调键并入客户端轮询集（客户端只轮询 packet 3 下发的键）；
            // 与 keys.yml 冲突的 spec 保留原绑定，服务端处理时相机优先
            org.lantern.camera.ShoulderCameraService.pollKeySpecs().forEach { spec ->
                if (keys.containsKey(spec)) return@forEach
                val obj = JsonObject()
                obj.addProperty("key", spec)
                obj.addProperty("press", true)
                array.add(obj)
            }
            val packet = JsonObject()
            packet.add("keys", array)
            serializePacket(3, packet).also { cachedKeysBytes = it }
        }
        sendSerializedPacket(player, bytes)
    }

    /**
     * 越肩相机状态推送（packet 18 action=shoulder，per-player 不缓存）。
     * 进服同步、/lantern reload、按键微调与 /lantern cam 命令后调用。
     */
    fun sendCameraState(player: Player, enabled: Boolean, offsetX: Double, offsetY: Double, distance: Double) {
        val packet = JsonObject()
        packet.addProperty("action", "shoulder")
        packet.addProperty("enabled", enabled)
        packet.addProperty("offset-x", offsetX)
        packet.addProperty("offset-y", offsetY)
        packet.addProperty("distance", distance)
        sendPacket(player, 18, packet)
    }

    // ============ 相机演出指令（packet 18，阶段二） ============

    /** 强制玩家视角看向世界坐标（渲染层平滑转向；sync=true 同时写回真实朝向）。duration<=0 永久直到 unlock。 */
    fun cameraLock(
        player: Player,
        x: Double, y: Double, z: Double,
        smooth: Double = 0.3,
        duration: Double = 0.0,
        sync: Boolean = false
    ) {
        val packet = JsonObject()
        packet.addProperty("action", "lock")
        val target = JsonObject()
        target.addProperty("x", x)
        target.addProperty("y", y)
        target.addProperty("z", z)
        packet.add("target", target)
        packet.addProperty("smooth", smooth.coerceAtLeast(0.0))
        packet.addProperty("duration", duration.coerceAtLeast(0.0))
        packet.addProperty("sync", sync)
        sendPacket(player, 18, packet)
    }

    /** 强制玩家视角跟随实体（每帧取实体眼睛位置）。 */
    fun cameraLockEntity(
        player: Player,
        entityUuid: UUID,
        smooth: Double = 0.3,
        duration: Double = 0.0,
        sync: Boolean = false
    ) {
        val packet = JsonObject()
        packet.addProperty("action", "lock")
        packet.addProperty("entity", entityUuid.toString())
        packet.addProperty("smooth", smooth.coerceAtLeast(0.0))
        packet.addProperty("duration", duration.coerceAtLeast(0.0))
        packet.addProperty("sync", sync)
        sendPacket(player, 18, packet)
    }

    /** 解除 lock（无痕恢复玩家自身朝向）。 */
    fun cameraUnlock(player: Player) {
        sendPacket(player, 18, JsonObject().also { it.addProperty("action", "unlock") })
    }

    /** 相机震动：正弦 × 随机相位，默认线性衰减；幅度单位=格。 */
    fun cameraShake(
        player: Player,
        amplitude: Double = 0.3,
        frequency: Double = 8.0,
        duration: Double = 0.5,
        decay: Boolean = true
    ) {
        val packet = JsonObject()
        packet.addProperty("action", "shake")
        packet.addProperty("amplitude", amplitude.coerceIn(0.0, 0.5))
        packet.addProperty("frequency", frequency.coerceIn(0.1, 30.0))
        packet.addProperty("duration", duration.coerceAtLeast(0.05))
        packet.addProperty("decay", decay)
        sendPacket(player, 18, packet)
    }

    /** 临时 FOV（度）；value=null 表示恢复玩家设置值。 */
    fun cameraFov(player: Player, fov: Double?, transition: Double = 1.0) {
        val packet = JsonObject()
        packet.addProperty("action", "fov")
        fov?.let { packet.addProperty("value", it.coerceIn(1.0, 170.0)) }
        packet.addProperty("transition", transition.coerceAtLeast(0.0))
        sendPacket(player, 18, packet)
    }

    /** 朝向偏移叠加（pitch/yaw/roll，度）。 */
    fun cameraOffset(
        player: Player,
        pitch: Double = 0.0,
        yaw: Double = 0.0,
        roll: Double = 0.0,
        transition: Double = 2.0
    ) {
        val packet = JsonObject()
        packet.addProperty("action", "offset")
        packet.addProperty("pitch", pitch)
        packet.addProperty("yaw", yaw)
        packet.addProperty("roll", roll)
        packet.addProperty("transition", transition.coerceAtLeast(0.0))
        sendPacket(player, 18, packet)
    }

    /** 演出状态清空（lock/shake/fov/offset；不影响越肩模式）。 */
    fun cameraClear(player: Player) {
        sendPacket(player, 18, JsonObject().also { it.addProperty("action", "clear") })
    }

    /** path 包构造（cameraPath 与 cameraPathBroadcast 共用）。 */
    private fun cameraPathPacket(
        frames: List<org.lantern.camera.CameraPathService.Frame>,
        speed: Double,
        loop: Boolean
    ): JsonObject {
        val packet = JsonObject()
        packet.addProperty("action", "path")
        packet.addProperty("speed", speed.coerceIn(0.05, 10.0))
        packet.addProperty("loop", loop)
        val array = JsonArray()
        frames.forEach { frame ->
            val obj = JsonObject()
            obj.addProperty("t", frame.t)
            obj.addProperty("x", frame.x)
            obj.addProperty("y", frame.y)
            obj.addProperty("z", frame.z)
            obj.addProperty("yaw", frame.yaw)
            obj.addProperty("pitch", frame.pitch)
            frame.fov?.let { obj.addProperty("fov", it) }
            obj.addProperty("interp", frame.interp)
            array.add(obj)
        }
        packet.add("keyframes", array)
        return packet
    }

    /**
     * 关键帧运镜（packet 18 path）：全量关键帧下发，客户端插值播放。
     * 每帧 interp = 上一帧到本帧的运动方式：linear | smooth(catmullrom) | hold（帧动画跳切）。
     */
    fun cameraPath(
        player: Player,
        frames: List<org.lantern.camera.CameraPathService.Frame>,
        speed: Double = 1.0,
        loop: Boolean = false
    ) {
        sendPacket(player, 18, cameraPathPacket(frames, speed, loop))
    }

    /**
     * 固定点观察（packet 18 watch）：相机平移到 pos 观察看向点/跟随实体，
     * 到期回程。lookEntity 的角度每帧动态计算（实体可移动）。
     */
    fun cameraWatch(
        player: Player,
        x: Double, y: Double, z: Double,
        lookX: Double?, lookY: Double?, lookZ: Double?,
        lookEntity: UUID?,
        duration: Double = 0.0,
        smooth: Double = 1.0
    ) {
        val packet = JsonObject()
        packet.addProperty("action", "watch")
        val pos = JsonObject()
        pos.addProperty("x", x)
        pos.addProperty("y", y)
        pos.addProperty("z", z)
        packet.add("pos", pos)
        if (lookEntity != null) {
            packet.addProperty("entity", lookEntity.toString())
        } else if (lookX != null && lookY != null && lookZ != null) {
            val look = JsonObject()
            look.addProperty("x", lookX)
            look.addProperty("y", lookY)
            look.addProperty("z", lookZ)
            packet.add("look", look)
        } else {
            return
        }
        packet.addProperty("duration", duration.coerceAtLeast(0.0))
        packet.addProperty("smooth", smooth.coerceAtLeast(0.0))
        sendPacket(player, 18, packet)
    }

    /** Map 参数转 packet 18 JSON：支持 Number/Boolean/String 与 List<Map>（path keyframes）。 */
    private fun cameraPacket(params: Map<String, Any?>): JsonObject {
        val packet = JsonObject()
        params.forEach { (key, value) ->
            when (value) {
                is Number -> packet.addProperty(key, value)
                is Boolean -> packet.addProperty(key, value)
                is String -> packet.addProperty(key, value)
                is Map<*, *> -> {
                    val obj = JsonObject()
                    value.forEach { (k, v) ->
                        when (v) {
                            is Number -> obj.addProperty(k.toString(), v)
                            is Boolean -> obj.addProperty(k.toString(), v)
                            is String -> obj.addProperty(k.toString(), v)
                        }
                    }
                    packet.add(key, obj)
                }
                is List<*> -> {
                    val array = JsonArray()
                    value.filterIsInstance<Map<*, *>>().forEach { raw ->
                        val obj = JsonObject()
                        raw.forEach { (k, v) ->
                            when (v) {
                                is Number -> obj.addProperty(k.toString(), v)
                                is Boolean -> obj.addProperty(k.toString(), v)
                                is String -> obj.addProperty(k.toString(), v)
                            }
                        }
                        array.add(obj)
                    }
                    packet.add(key, array)
                }
            }
        }
        return packet
    }

    /**
     * 相机参数半径广播（阶段四动作轨道）：packet 18 只序列化一次，
     * 对半径内玩家复用同一份字节——同一个包逐玩家重复编码的浪费消除。
     */
    fun cameraBroadcast(origin: org.bukkit.Location, radius: Double, params: Map<String, Any?>) {
        val bytes = serializePacket(18, cameraPacket(params))
        val radiusSq = radius * radius
        origin.world?.players?.forEach { player ->
            if (player.location.distanceSquared(origin) <= radiusSq) {
                sendSerializedPacket(player, bytes)
            }
        }
    }

    /** 打点运镜半径广播：从 cameraPaths 存档载入关键帧，一次编码发给半径内玩家。 */
    fun cameraPathBroadcast(
        origin: org.bukkit.Location,
        radius: Double,
        frames: List<org.lantern.camera.CameraPathService.Frame>,
        speed: Double,
        loop: Boolean
    ) {
        val bytes = serializePacket(18, cameraPathPacket(frames, speed, loop))
        val radiusSq = radius * radius
        origin.world?.players?.forEach { player ->
            if (player.location.distanceSquared(origin) <= radiusSq) {
                sendSerializedPacket(player, bytes)
            }
        }
    }

    private data class ChatChannelConfig(
        val id: String,
        val displayName: String,
        val prefixes: List<String>,
        val filter: List<String>,
        val style: JsonObject?
    )

    private fun readChatChannels(config: FileConfiguration): List<ChatChannelConfig> {
        val channels = ArrayList<ChatChannelConfig>()
        val seenIds = HashSet<String>()

        config.getMapList("chat-channels").forEach { section ->
            val id = section["id"]?.toString()?.trim().orEmpty()
            if (id.isEmpty() || !seenIds.add(id)) {
                return@forEach
            }

            val displayName = section["display-name"]?.toString()?.trim().takeUnless { it.isNullOrEmpty() }?.colorify() ?: id
            val prefixes = (section["prefixes"] as? Iterable<*>)
                ?.asSequence()
                ?.mapNotNull { it?.toString()?.trim() }
                ?.filter { it.isNotEmpty() }
                ?.distinct()
                ?.toList()
                ?: emptyList()
            val filter = (section["filter"] as? Iterable<*>)
                ?.asSequence()
                ?.mapNotNull { it?.toString()?.trim() }
                ?.filter { it.isNotEmpty() }
                ?.distinct()
                ?.toList()
                ?: emptyList()

            channels.add(ChatChannelConfig(id, displayName, prefixes, filter, ChatStyleJson.channelStyle(section["style"])))
        }

        return channels
    }

    private fun sendChatChannels(player: Player, config: FileConfiguration) {
        val bytes = cachedChatChannelsBytes ?: run {
            val array = JsonArray()
            readChatChannels(config).forEach { channel ->
                val obj = JsonObject()
                obj.addProperty("id", channel.id)
                obj.addProperty("display-name", channel.displayName)
                val prefixes = JsonArray()
                channel.prefixes.forEach { prefixes.add(it) }
                obj.add("prefixes", prefixes)
                val filter = JsonArray()
                channel.filter.forEach { filter.add(it) }
                obj.add("filter", filter)
                channel.style?.let { obj.add("style", it) }
                array.add(obj)
            }

            val packet = JsonObject()
            packet.add("channels", array)
            ChatStyleJson.read(config)?.let { packet.add("style", it) }
            serializePacket(14, packet).also { cachedChatChannelsBytes = it }
        }
        sendSerializedPacket(player, bytes)
    }

    fun sendItemIcons(player: Player, itemIcons: Map<Int, ItemIconCache>) {
        val bytes = cachedItemIconsBytes ?: run {
            val array = JsonArray()
            itemIcons.forEach { (k, v) ->
                val obj = JsonObject()
                obj.addProperty("data", k)
                obj.addProperty("identifier", v.identifier)
                obj.addProperty("texture", v.texture)
                obj.addProperty("type", v.type)
                array.add(obj)
            }
            val packet = JsonObject()
            packet.add("icons", array)
            serializePacket(4, packet).also { cachedItemIconsBytes = it }
        }
        sendSerializedPacket(player, bytes)
    }

    fun sendResourcePackKey(player: Player) {
        val bytes = cachedResourcePackKeyBytes ?: run {
            val key = LanternPlugin.instance.config.getString("resource-pack-key") ?: return
            if (key.isBlank()) return
            val packet = JsonObject()
            packet.addProperty("key", key)
            serializePacket(7, packet).also { cachedResourcePackKeyBytes = it }
        }
        sendSerializedPacket(player, bytes)
    }

    fun sendCostumesPacket(player: Player, costumes: Map<String, CostumeCache>) {
        val bytes = cachedCostumesBytes ?: run {
            val array = JsonArray()
            costumes.forEach { (id, cache) ->
                val obj = JsonObject()
                obj.addProperty("id", id)
                obj.addProperty("display-name", cache.displayName)
                obj.addProperty("geo", cache.geo)
                obj.addProperty("texture", cache.texture)

                if (cache.animationFile.isNotBlank()) {
                    val animationsObj = JsonObject()
                    animationsObj.addProperty("file", cache.animationFile)
                    val statesObj = JsonObject()
                    cache.animationStates.forEach { (state, element) ->
                        statesObj.add(state, element)
                    }
                    animationsObj.add("states", statesObj)
                    if (cache.upperBodyBones.isNotEmpty()) {
                        val bones = JsonArray()
                        cache.upperBodyBones.forEach { bones.add(it) }
                        animationsObj.add("upper-body-bones", bones)
                    }
                    obj.add("animations", animationsObj)
                }
                if (cache.hostDriven) obj.addProperty("host-driven", true)

                obj.addProperty("scale", cache.scale)
                val offsetObj = JsonObject()
                offsetObj.addProperty("x", cache.offsetX)
                offsetObj.addProperty("y", cache.offsetY)
                offsetObj.addProperty("z", cache.offsetZ)
                obj.add("offset", offsetObj)

                obj.addProperty("slot", cache.slot)
                obj.addProperty("bone-sync", cache.boneSync)

                val boneMappingObj = JsonObject()
                boneMappingObj.addProperty("head", cache.boneMappingHead)
                boneMappingObj.addProperty("body", cache.boneMappingBody)
                boneMappingObj.addProperty("left_arm", cache.boneMappingLeftArm)
                boneMappingObj.addProperty("right_arm", cache.boneMappingRightArm)
                boneMappingObj.addProperty("left_leg", cache.boneMappingLeftLeg)
                boneMappingObj.addProperty("right_leg", cache.boneMappingRightLeg)
                obj.add("bone-mapping", boneMappingObj)

                array.add(obj)
            }
            val packet = JsonObject()
            packet.add("costumes", array)
            serializePacket(8, packet).also { cachedCostumesBytes = it }
        }
        sendSerializedPacket(player, bytes)
    }

    /**
     * 单个玩家换外观后向全员广播（动画组热切换用）。
     * 外观是别人也看得见的状态，不能只发给本人
     */
    fun sendCostumeAssignmentToAll(playerUUID: UUID, costumeId: String) {
        val assignments = mapOf(playerUUID to mapOf("full_body" to costumeId))
        Bukkit.getOnlinePlayers().forEach { sendCostumeAssignment(it, assignments) }
    }

    fun sendCostumeAssignment(
        player: Player,
        assignments: Map<UUID, Map<String, String>>,
        removals: List<Pair<UUID, String?>> = emptyList()
    ) {
        val packet = JsonObject()
        val assignArray = JsonArray()
        assignments.forEach { (uuid, slotMap) ->
            val obj = JsonObject()
            obj.addProperty("uuid", uuid.toString())
            val costumesArray = JsonArray()
            slotMap.forEach { (slot, costumeId) ->
                val slotEntry = JsonObject()
                slotEntry.addProperty("slot", slot)
                slotEntry.addProperty("costume", costumeId)
                costumesArray.add(slotEntry)
            }
            obj.add("costumes", costumesArray)
            assignArray.add(obj)
        }
        packet.add("assignments", assignArray)

        val removeArray = JsonArray()
        removals.forEach { (uuid, slot) ->
            val removalObj = JsonObject()
            removalObj.addProperty("uuid", uuid.toString())
            if (slot != null) removalObj.addProperty("slot", slot)
            removeArray.add(removalObj)
        }
        packet.add("removals", removeArray)

        sendPacket(player, 9, packet)
    }

    /**
     * 向所有在线玩家广播当前全量装扮分配。命令/GUI 改动装扮后调用以即时同步。
     */
    fun broadcastCostumeAssignment() {
        val all = CostumeAssignmentHandler.getAll()
        Bukkit.getOnlinePlayers().forEach { sendCostumeAssignment(it, all) }
    }

    /**
     * 下发玩家主动动作定义（packet 19）。触发与播放都在客户端本地完成，
     * 服务端只提供定义——因此不占播控广播，也没有输入往返延迟。
     */
    fun sendPlayerActions(player: Player, actions: Map<String, org.lantern.cache.PlayerActionCache>) {
        val packet = JsonObject()
        val array = com.google.gson.JsonArray()
        actions.forEach { (id, action) ->
            val entry = JsonObject()
            entry.addProperty("id", id)
            entry.addProperty("key", action.key)
            entry.addProperty("file", action.file)
            entry.addProperty("transition", action.transition)
            entry.addProperty("exit-transition", action.exitTransition)
            entry.addProperty("speed", action.speed)
            entry.addProperty("cooldown", action.cooldown)
            entry.addProperty("layer", action.layer)
            entry.addProperty("uninterruptible", action.uninterruptible)
            entry.addProperty("exclusive", action.exclusive)
            entry.addProperty("suppress-vanilla-attack", action.suppressAttackMs)
            entry.addProperty("invulnerable", action.invulnerableMs)
            entry.addProperty("airborne", action.airborne)
            entry.addProperty("require-ground", action.requireGround)
            entry.addProperty("distance", action.distance)
            entry.addProperty("dash-duration", action.dashDuration)
            entry.addProperty("vertical", action.vertical)
            entry.addProperty("trigger", action.trigger)
            // server-checked：客户端不本地播放，改为上报请求给服务端把关（附属扩展点）。
            // 配置值与附属的强制标记取并集
            entry.addProperty(
                "server-checked",
                org.lantern.action.PlayerActionGateway.isServerChecked(id, action.serverChecked)
            )
            if (action.costume.isNotBlank()) entry.addProperty("costume", action.costume)
            val directions = JsonObject()
            action.directions.forEach { (dir, anim) -> directions.addProperty(dir, anim) }
            entry.add("directions", directions)
            if (action.steps.isNotEmpty()) {
                val steps = com.google.gson.JsonArray()
                action.steps.forEach { step ->
                    val o = JsonObject()
                    o.addProperty("animation", step["animation"].toString())
                    o.addProperty("cancel-at", (step["cancel-at"] as? Number)?.toDouble() ?: 0.7)
                    o.addProperty("window", (step["window"] as? Number)?.toLong() ?: 600L)
                    o.addProperty("transition", (step["transition"] as? Number)?.toInt() ?: 2)
                    o.addProperty("exit-transition", (step["exit-transition"] as? Number)?.toInt() ?: 3)
                    steps.add(o)
                }
                entry.add("steps", steps)
            }
            array.add(entry)
        }
        packet.add("actions", array)
        sendPacket(player, 19, packet)
    }

    fun sendBlockModels(player: Player, blockModels: Map<String, BlockModelCache>) {
        val bytes = cachedBlockModelsBytes ?: run {
            val array = JsonArray()
            blockModels.forEach { (id, cache) ->
                val obj = JsonObject()
                obj.addProperty("id", id)
                obj.addProperty("custom_variation", cache.customVariation)
                if (cache.customModelData > 0) {
                    obj.addProperty("custom_model_data", cache.customModelData)
                }
                // GeckoLib 模型资源
                obj.addProperty("geo", cache.geo)
                obj.addProperty("texture", cache.texture)
                obj.addProperty("animation", cache.animation)
                obj.addProperty("scale", cache.scale)
                obj.addProperty("idle_animation", cache.idleAnimation)
                obj.addProperty("block_scale", cache.blockScale)
                obj.addProperty("item_offset_x", cache.itemOffsetX)
                obj.addProperty("item_offset_y", cache.itemOffsetY)
                obj.addProperty("item_offset_z", cache.itemOffsetZ)
                obj.addProperty("hardness", cache.hardness)
                if (cache.preferredTool.isNotBlank()) {
                    obj.addProperty("preferred_tool", cache.preferredTool)
                }
                if (cache.breakSound.isNotBlank()) {
                    obj.addProperty("break_sound", cache.breakSound)
                }
                array.add(obj)
            }
            val packet = JsonObject()
            packet.add("blocks", array)
            serializePacket(10, packet).also { cachedBlockModelsBytes = it }
        }
        sendSerializedPacket(player, bytes)
    }


    /**
     * Send per-player placeholder values for a single screen (Packet 13).
     * NOT cached — values differ per player.
     */
    fun sendPlaceholderUpdate(player: Player, screenId: String, values: Map<String, String>) {
        val packet = JsonObject()
        packet.addProperty("screen-id", screenId)
        val valuesObj = JsonObject()
        for ((key, value) in values) {
            valuesObj.addProperty(key, value)
        }
        packet.add("values", valuesObj)
        sendPacket(player, 13, packet)
    }

    /**
     * 发送动画播控包（packet ID 15）。
     * 客户端对该实体播放/停止指定动画；非 Lantern 模型实体的包会被客户端忽略。
     */
    /**
     * 播控广播范围：只发给同世界、且在半径内的玩家。
     *
     * 原先是 Bukkit.getOnlinePlayers() 全服广播——每次出招都乘以在线人数，
     * 200 人同时在线时每秒数万个 JSON 包，MMO 规模下这是硬伤。收包方只有能看见
     * 该实体的客户端才有意义，视距外的包纯属浪费。半径取渲染视距量级，
     * 由 config.yml 的 animation-broadcast-radius 配置（0 或负数 = 退回全服广播）。
     */
    private inline fun broadcastNear(entity: Entity, send: (Player) -> Unit) {
        val radius = animationBroadcastRadius
        if (radius <= 0.0) {
            Bukkit.getOnlinePlayers().forEach(send)
            return
        }
        val origin = entity.location
        val world = origin.world ?: return
        val radiusSq = radius * radius
        world.players.forEach { viewer ->
            // 被编排的实体若是玩家本人，无论距离都要收到（自己的动作必须看得见）
            if (viewer.uniqueId == entity.uniqueId ||
                viewer.location.distanceSquared(origin) <= radiusSq
            ) {
                send(viewer)
            }
        }
    }

    /** 播控广播半径（格），config.yml 可调。取 getter 而非缓存，reload 后立即生效 */
    private val animationBroadcastRadius: Double
        get() = LanternPlugin.instance.config.getDouble("animation-broadcast-radius", 96.0)

    /**
     * 能看见该实体的观察者列表（同世界 + 半径内，外加实体本人）。
     *
     * 与 [broadcastNear] 同一套范围判定，但返回列表而不是直接发包——
     * 载体绑定需要知道「这一轮谁在范围内」来做进出补发，光有回调拿不到这个集合
     */
    fun nearbyViewers(entity: Entity): List<Player> {
        val radius = animationBroadcastRadius
        if (radius <= 0.0) return Bukkit.getOnlinePlayers().toList()
        val origin = entity.location
        val world = origin.world ?: return emptyList()
        val radiusSq = radius * radius
        return world.players.filter { viewer ->
            viewer.uniqueId == entity.uniqueId || viewer.location.distanceSquared(origin) <= radiusSq
        }
    }

    /** 该观察者此刻是否在实体的广播范围内 */
    fun isNearby(entity: Entity, viewer: Player): Boolean {
        val radius = animationBroadcastRadius
        if (radius <= 0.0) return true
        if (viewer.uniqueId == entity.uniqueId) return true
        val origin = entity.location
        if (viewer.world != origin.world) return false
        return viewer.location.distanceSquared(origin) <= radius * radius
    }

    /**
     * 下发载体绑定（packet 20）。
     *
     * 绑定是纯客户端渲染层行为：载体的服务端坐标、碰撞、AI 都不受影响，
     * 只是渲染时被画到宿主的插值位置上。因此这里没有任何实体状态要改，
     * 只是把一条描述发给能看见宿主的客户端
     */
    fun sendBind(player: Player, bind: org.lantern.bind.BindRegistry.Bind) {
        val packet = JsonObject()
        packet.addProperty("follower", bind.follower.toString())
        packet.addProperty("host", bind.host.toString())
        val offset = JsonArray()
        offset.add(bind.offsetX)
        offset.add(bind.offsetY)
        offset.add(bind.offsetZ)
        packet.add("offset", offset)
        packet.addProperty("rotate", bind.rotate)
        packet.addProperty("visible", bind.visible)
        packet.addProperty("durationMs", if (bind.expireAtMs > 0) bind.expireAtMs - System.currentTimeMillis() else 0L)
        sendPacket(player, 20, packet)
    }

    /** 解绑（packet 20，无 host 字段即解绑） */
    fun sendUnbind(player: Player, followerUuid: UUID) {
        val packet = JsonObject()
        packet.addProperty("follower", followerUuid.toString())
        sendPacket(player, 20, packet)
    }

    /**
     * 下发玩家输入锁（packet 21）。压制在客户端完成——输入本来就产生于客户端，
     * 服务端事后纠正位置只会把玩家拽回去，那是橡皮筋不是锁
     */
    fun sendInputLock(player: Player, id: String, locks: Collection<String>, durationMs: Long) {
        val packet = JsonObject()
        packet.addProperty("id", id)
        val array = JsonArray()
        locks.forEach { array.add(it) }
        packet.add("locks", array)
        packet.addProperty("durationMs", durationMs)
        sendPacket(player, 21, packet)
    }

    /** 解锁（packet 21）；id 为 null 时清除该玩家全部来源 */
    fun sendInputUnlock(player: Player, id: String?) {
        val packet = JsonObject()
        packet.addProperty("clear", true)
        id?.let { packet.addProperty("id", it) }
        sendPacket(player, 21, packet)
    }

    /** 播控实例序号：每次 play 递增，客户端 finish 回带，服务端按实例而不是按名匹配 */
    private val animationSeq = java.util.concurrent.atomic.AtomicLong()

    fun sendAnimationControl(
        player: Player,
        entityUuid: UUID,
        action: String,
        animation: String,
        transitionTicks: Int,
        loop: Boolean,
        speed: Float,
        timeSeconds: Float? = null,
        uninterruptible: Boolean = false,
        layer: String? = null,
        file: String? = null,
        seq: Long = -1L,
        exitTicks: Int? = null
    ) {
        val packet = JsonObject()
        packet.addProperty("uuid", entityUuid.toString())
        packet.addProperty("action", action)
        packet.addProperty("animation", animation)
        packet.addProperty("transition", transitionTicks.coerceAtLeast(0))
        packet.addProperty("mode", if (loop) "loop" else "once")
        packet.addProperty("speed", speed)
        timeSeconds?.let { packet.addProperty("time", it) }
        if (uninterruptible) packet.addProperty("uninterruptible", true)
        layer?.takeIf { it.isNotBlank() }?.let { packet.addProperty("layer", it) }
        // 剪辑所在动画库：不写则客户端用目标当前外观/模型绑定的库
        file?.takeIf { it.isNotBlank() }?.let { packet.addProperty("file", it) }
        if (seq >= 0L) packet.addProperty("seq", seq)
        exitTicks?.let { packet.addProperty("exit", it.coerceAtLeast(0)) }
        sendPacket(player, 15, packet)
    }

    /**
     * 对实体播放指定动画（loop 循环直到 stop；once 播完自动回落并上报 finish）。
     * 广播给全体在线玩家，同时驱动服务端编排（动作轨道/事件/链式）。
     * speed 为负即倒放；uninterruptible 播放期间客户端拒绝新 play 顶替（霸体）。
     */
    fun playAnimation(
        entity: Entity,
        animation: String,
        transitionTicks: Int = 5,
        loop: Boolean = true,
        speed: Float = 1.0f,
        uninterruptible: Boolean = false,
        layer: String? = null,
        /** 剪辑所在动画库（相对 assets/lantern/ 的路径）；null = 目标当前外观/模型绑定的库 */
        file: String? = null,
        /** 播完清层的退出过渡 tick；null = 沿用起手过渡 */
        exitTicks: Int? = null
    ) {
        // 负速度（倒放）合法：绝对值过小才视为无效回退 1.0
        val safeSpeed = if (kotlin.math.abs(speed) > 0.01f) speed else 1.0f
        // 濒死(假死亡)实体只允许 death 动画：MM ~onTimer 技能不受 setAI(false) 影响，
        // 濒死期间的踩踏等 lanternanim 指令会顶掉正在播放的 die，导致死亡流程断裂
        if (org.lantern.animation.DeathAnimationInterceptor.isDying(entity.uniqueId) &&
            animation != org.lantern.animation.AnimationOrchestrator.deathAnimationOf(entity)
        ) {
            return
        }
        val seq = animationSeq.incrementAndGet()
        broadcastNear(entity) {
            sendAnimationControl(
                it, entity.uniqueId, "play", animation, transitionTicks, loop, safeSpeed,
                null, uninterruptible, layer, file, seq, exitTicks
            )
        }
        org.lantern.animation.AnimationOrchestrator.onPlay(entity, animation, loop, seq)
    }

    /** 停止实体上由 [playAnimation] 播放的指定动画。 */
    fun stopAnimation(entity: Entity, animation: String, transitionTicks: Int = 0) {
        broadcastNear(entity) {
            sendAnimationControl(it, entity.uniqueId, "stop", animation, transitionTicks, false, 1.0f)
        }
        org.lantern.animation.AnimationOrchestrator.onStop(entity, animation)
    }

    /** 暂停实体当前播控动画（冻结时间轴与 once 到期，直到 resume/stop）。 */
    fun pauseAnimation(entity: Entity, animation: String) {
        broadcastNear(entity) {
            sendAnimationControl(it, entity.uniqueId, "pause", animation, 0, false, 1.0f)
        }
    }

    /** 恢复实体被 [pauseAnimation] 暂停的播控动画。 */
    fun resumeAnimation(entity: Entity, animation: String) {
        broadcastNear(entity) {
            sendAnimationControl(it, entity.uniqueId, "resume", animation, 0, false, 1.0f)
        }
    }

    /** 跳转实体当前播控动画的时间轴到指定秒（loop 取模，once 钳制到长度内）。 */
    fun seekAnimation(entity: Entity, animation: String, seconds: Float) {
        broadcastNear(entity) {
            sendAnimationControl(it, entity.uniqueId, "seek", animation, 0, false, 1.0f, seconds)
        }
    }

    /**
     * 同步实体的 molang 变量（packet 17，S2C 广播）。
     * 值为字符串：数字或客户端求值的 molang 表达式（可引用 query.*）；空串 = 删除该变量。
     * 更新为合并语义，只传需要变更的键值对。
     */
    fun setMolangVariables(entity: Entity, vars: Map<String, String>) {
        val packet = JsonObject()
        packet.addProperty("uuid", entity.uniqueId.toString())
        val varsObj = JsonObject()
        vars.forEach { (key, value) -> varsObj.addProperty(key, value) }
        packet.add("vars", varsObj)
        val bytes = serializePacket(17, packet)
        Bukkit.getOnlinePlayers().forEach { sendSerializedPacket(it, bytes) }
    }

    /**
     * packet 99：初始同步结束。旧客户端忽略载荷、一律整包重载；
     * 新客户端只在 full=true 时整包重载，否则后台刷新自定义资源
     */
    fun sendReloadResourceManagerPacket(player: Player) {
        val packet = JsonObject()
        packet.addProperty("full", LanternPlugin.instance.config.getBoolean("client-full-reload", false))
        sendPacket(player, 99, packet)
    }

    /**
     * 发送全量方块位置同步（packet ID 11）。
     * 在玩家加入时调用，将所有已追踪的方块位置发送给客户端。
     */
    fun sendBlockPositions(player: Player) {
        val world = player.world.name
        val positions = CustomBlockTracker.getAll(world)

        val array = JsonArray()
        positions.forEach { (packed, variation) ->
            val obj = JsonObject()
            obj.addProperty("x", CustomBlockTracker.unpackX(packed))
            obj.addProperty("y", CustomBlockTracker.unpackY(packed))
            obj.addProperty("z", CustomBlockTracker.unpackZ(packed))
            obj.addProperty("v", variation)
            array.add(obj)
        }
        val packet = JsonObject()
        packet.add("positions", array)
        sendPacket(player, 11, packet)
    }

    /**
     * 发送增量方块位置更新（packet ID 12）。
     * 通知指定世界中的所有在线玩家。
     */
    fun sendBlockPositionUpdate(world: World, action: String, x: Int, y: Int, z: Int, variation: Int) {
        val packet = JsonObject()
        packet.addProperty("action", action)
        packet.addProperty("x", x)
        packet.addProperty("y", y)
        packet.addProperty("z", z)
        if (action == "add") {
            packet.addProperty("v", variation)
        }
        world.players.forEach { player ->
            sendPacket(player, 12, packet)
        }
    }

    private fun sendPacket(player: Player, internalPacketId: Int, obj: JsonObject) {
        sendSerializedPacket(player, serializePacket(internalPacketId, obj))
    }

    /** entityModels 旧五状态 key：string 写法保持 string 下发（线上旧客户端按 asString 读） */
    private val legacyStateKeys = setOf("idle", "walk", "attack", "hurt", "death")

    /**
     * 状态默认语义表（未显式配置 mode/transition 时服务端展开，客户端不做二次默认）：
     * 一次性动作起手要快（2-3 tick），蓄力/空中过渡稍缓，持续姿态默认 5 tick。
     * transition 默认值与事件驱动播放共用 AnimationOrchestrator.defaultTransitionOf（单一事实源）
     */
    private val stateDefaultModes = mapOf(
        "jump" to "once", "landing" to "once", "spawn" to "once",
        "heal" to "once", "attack" to "once", "pull_bow" to "hold"
    )

    private fun defaultModeOf(key: String): String {
        stateDefaultModes[key]?.let { return it }
        if (key.startsWith("hold_")) return "hold"
        return "loop"
    }

    /**
     * states 配置节 -> 下发 JSON。值两种写法：
     * 简写 `sprint: run`（按默认语义表展开为完整 object）
     * 展开：jump 下配 animation/mode/transition 三个字段
     * 例外：旧五 key 的简写保持 string 下发，协议对旧客户端不变
     */
    private fun buildStatesJson(statesSection: org.bukkit.configuration.ConfigurationSection): JsonObject {
        val statesObj = JsonObject()
        for (key in statesSection.getKeys(false)) {
            val raw = statesSection.get(key) ?: continue
            when {
                raw is String -> {
                    if (raw.isBlank()) continue
                    if (key in legacyStateKeys) {
                        statesObj.addProperty(key, raw)
                    } else {
                        statesObj.add(key, expandState(key, raw, null))
                    }
                }
                raw is org.bukkit.configuration.ConfigurationSection -> {
                    val animation = raw.getString("animation")?.takeIf { it.isNotBlank() } ?: continue
                    statesObj.add(key, expandState(key, animation, raw))
                }
            }
        }
        return statesObj
    }

    private fun expandState(
        key: String,
        animation: String,
        section: org.bukkit.configuration.ConfigurationSection?
    ): JsonObject {
        val obj = JsonObject()
        obj.addProperty("animation", animation)
        obj.addProperty("mode", section?.getString("mode")?.takeIf { it.isNotBlank() } ?: defaultModeOf(key))
        obj.addProperty(
            "transition",
            section?.getInt(
                "transition",
                org.lantern.animation.AnimationOrchestrator.defaultTransitionOf(key)
            ) ?: org.lantern.animation.AnimationOrchestrator.defaultTransitionOf(key)
        )
        return obj
    }
}
