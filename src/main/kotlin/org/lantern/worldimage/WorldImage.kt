package org.lantern.worldimage

import com.google.gson.JsonObject
import net.minecraft.Util
import org.lantern.Lantern
import org.lantern.core.image.ImageAnimSpec
import org.lantern.core.image.ImageVars
import org.lantern.internal.handler.TextureHandler
import org.lantern.platform.IdentifierBridge
import java.util.Locale
import java.util.UUID

/** 渲染类型：TEXTURE = 贴图面片；TEXT = 原版字体文字（伤害数值路线）。 */
enum class ImageType { TEXTURE, TEXT }

/** 朝向：BILLBOARD = 每帧面向本地观察相机；FIXED = 固定 rot（实体 yaw/pitch 同语义，度）。 */
enum class ImageFacing { BILLBOARD, FIXED }

/** 绑定目标：PLAYER 按玩家名 / ENTITY 按实体 UUID / POSITION 固定世界坐标（可带维度键）。 */
enum class ImageBind { PLAYER, ENTITY, POSITION }

/**
 * 绑定实体时 offset 的起点：FEET = 脚底；HEAD = 碰撞箱顶（每帧现取 bbHeight，蹲下、游泳、
 * 缩放、自定义模型改过的碰撞箱都跟着变）；EYES = 眼睛高度。位置绑定不受影响。
 */
enum class ImageAnchor { FEET, HEAD, EYES }

/**
 * 世界图片的渲染参数。opcode 22 的 images 段是模板表，opcode 23 spawn 的实例用
 * template 字段引用模板，其余字段按"实例 > 模板 > 默认"逐项覆盖合并。
 *
 * size 语义随类型变化：TEXTURE = 面片边长（格），TEXT = 字符行高（格，9px 映射）。
 * 贴图只存路径不存解析产物——http 直链首次解析是缺失占位，缓存会把占位定格在
 * 实例整个寿命里，渲染时现解析才能在下载完成后自动换上真图。
 */
class WorldImageSpec(
    val type: ImageType,
    val texturePath: String?,
    val text: String,
    val color: Int,
    val size: Float,
    val scale: Float,
    val offsetX: Double,
    val offsetY: Double,
    val offsetZ: Double,
    val rotYaw: Double,
    val rotPitch: Double,
    val facing: ImageFacing,
    val firstPersonVisible: Boolean,
    val seeThrough: Boolean,
    /** TEXT 型是否画字体投影；拿字符图标拼的美术字一般要关掉 */
    val shadow: Boolean,
    val anchor: ImageAnchor,
    /** 离相机超过这么多格不画；0 = 不限 */
    val viewDistance: Double,
    /** 绑定实体时 offset 的 x/z 按实体身体朝向转（x 右 z 前），fixed 朝向也叠加实体 yaw */
    val followYaw: Boolean
) {
    /** 文字里有 %键% 记号：绑定实体时每帧按该实体的变量表替换（[WorldImageVariables]） */
    val textHasVars: Boolean = type == ImageType.TEXT && ImageVars.tokens(text).isNotEmpty()
}

/**
 * 一个在播实例。动画存**已解析引用**而非名字；引用了模板的实例另存原始 JSON（[source]），
 * 模板表重建（opcode 22）时按新模板重新解析，挂着的称号随 /lantern reload 立刻换样。
 * 寿命规则：非循环动画播完即删；loop 动画与无动画实例按 ageTicks 到期删；
 * 绑定实体/玩家的实例可以不给 age，常驻到服务端 remove 或断线（服务端挂载登记表负责回收）。
 */
class WorldImageInstance(
    val id: String,
    val spec: WorldImageSpec,
    val bind: ImageBind,
    val bindPlayer: String?,
    val bindEntity: UUID?,
    val bindWorld: String?,
    val bindX: Double,
    val bindY: Double,
    val bindZ: Double,
    val anim: ImageAnimSpec?,
    val ageTicks: Int?,
    val spawnAtMillis: Long,
    val source: JsonObject?
)

/** opcode 22/23 载荷的解析入口。校验失败记一条 warn 并丢弃该条目，不静默降级。 */
object WorldImageCodec {

    fun parseSpec(obj: JsonObject, base: WorldImageSpec?): WorldImageSpec? {
        val rawType = primitive(obj, "type")?.lowercase(Locale.ROOT)
        val type = when (rawType) {
            null -> base?.type ?: ImageType.TEXTURE
            "texture" -> ImageType.TEXTURE
            "text" -> ImageType.TEXT
            else -> {
                Lantern.logger.warn("[Lantern] world image: 未知 type '$rawType'，丢弃")
                return null
            }
        }

        val rawFacing = primitive(obj, "facing")?.lowercase(Locale.ROOT)
        val facing = when (rawFacing) {
            null -> base?.facing ?: ImageFacing.BILLBOARD
            "billboard" -> ImageFacing.BILLBOARD
            "fixed" -> ImageFacing.FIXED
            else -> {
                Lantern.logger.warn("[Lantern] world image: 未知 facing '$rawFacing'，丢弃")
                return null
            }
        }

        val rawAnchor = primitive(obj, "anchor")?.lowercase(Locale.ROOT)
        val anchor = when (rawAnchor) {
            null -> base?.anchor ?: ImageAnchor.FEET
            "feet" -> ImageAnchor.FEET
            "head" -> ImageAnchor.HEAD
            "eyes" -> ImageAnchor.EYES
            else -> {
                Lantern.logger.warn("[Lantern] world image: 未知 anchor '$rawAnchor'，丢弃")
                return null
            }
        }

        val texturePath = primitive(obj, "texture") ?: base?.texturePath
        val text = primitive(obj, "text") ?: base?.text ?: ""

        // 类型完备性：texture 型必须有贴图路径，text 型必须有内容
        if (type == ImageType.TEXTURE && texturePath == null) {
            Lantern.logger.warn("[Lantern] world image: texture 型缺少 texture 路径，丢弃")
            return null
        }
        // 本地路径装载即校验：非法路径（大写/空格等会抛 ResourceLocationException）在这里
        // 拦下只记一条日志，否则渲染期每帧解析失败刷 warn 直到实例到期
        if (type == ImageType.TEXTURE && texturePath != null &&
            !TextureHandler.isHttpUrl(texturePath) &&
            runCatching { IdentifierBridge.of(Lantern.MOD_ID, texturePath) }.isFailure
        ) {
            Lantern.logger.warn("[Lantern] world image: 非法贴图路径 '$texturePath'，丢弃")
            return null
        }
        if (type == ImageType.TEXT && text.isBlank()) {
            Lantern.logger.warn("[Lantern] world image: text 型缺少 text 内容，丢弃")
            return null
        }

        val offset = doubleTriple(obj.get("offset")) ?: base?.let { Triple(it.offsetX, it.offsetY, it.offsetZ) }
            ?: Triple(0.0, 0.0, 0.0)
        val rot = doublePair(obj.get("rot")) ?: base?.let { it.rotYaw to it.rotPitch } ?: (0.0 to 0.0)

        return WorldImageSpec(
            type = type,
            texturePath = texturePath,
            text = text,
            color = parseColor(primitive(obj, "color")) ?: base?.color ?: WHITE,
            size = (primitive(obj, "size")?.toDoubleOrNull() ?: base?.size?.toDouble()
                ?: if (type == ImageType.TEXT) 0.4 else 1.0).toFloat(),
            scale = (primitive(obj, "scale")?.toDoubleOrNull() ?: base?.scale?.toDouble() ?: 1.0).toFloat(),
            offsetX = offset.first,
            offsetY = offset.second,
            offsetZ = offset.third,
            rotYaw = rot.first,
            rotPitch = rot.second,
            facing = facing,
            firstPersonVisible = primitive(obj, "first-person")?.toBooleanStrictOrNull()
                ?: base?.firstPersonVisible ?: true,
            seeThrough = primitive(obj, "see-through")?.toBooleanStrictOrNull() ?: base?.seeThrough ?: false,
            shadow = primitive(obj, "shadow")?.toBooleanStrictOrNull() ?: base?.shadow ?: true,
            anchor = anchor,
            viewDistance = (primitive(obj, "view-distance")?.toDoubleOrNull() ?: base?.viewDistance ?: 0.0)
                .coerceAtLeast(0.0),
            followYaw = primitive(obj, "follow-yaw")?.toBooleanStrictOrNull() ?: base?.followYaw ?: false
        )
    }

    /** @param spawnAtMillis 模板表重建时重新解析在播实例，沿用原来的开始时间，动画不重播 */
    fun parseInstance(
        obj: JsonObject,
        templates: (String) -> WorldImageSpec?,
        animations: (String) -> ImageAnimSpec?,
        spawnAtMillis: Long = Util.getMillis()
    ): WorldImageInstance? {
        val id = primitive(obj, "id")?.takeIf { it.isNotBlank() }
        if (id == null) {
            Lantern.logger.warn("[Lantern] world image instance: 缺少 id，丢弃")
            return null
        }

        val templateName = primitive(obj, "template")
        val base = templateName?.let { templates(it) }
        if (templateName != null && base == null) {
            Lantern.logger.warn("[Lantern] world image instance '$id': 未知模板 '$templateName'，丢弃")
            return null
        }
        val spec = parseSpec(obj, base) ?: return null

        // bind 三形态：{"player": 名字} / {"entity": uuid} / {"pos": [x,y,z], "world": 维度键(可省)}
        val bindObj = obj.getAsJsonObject("bind")
        var bind = ImageBind.POSITION
        var bindPlayer: String? = null
        var bindEntity: UUID? = null
        var bindWorld: String? = null
        var bindX = 0.0
        var bindY = 0.0
        var bindZ = 0.0
        if (bindObj != null && bindObj.get("player")?.isJsonPrimitive == true) {
            bind = ImageBind.PLAYER
            bindPlayer = bindObj.get("player").asString
        } else if (bindObj != null && bindObj.get("entity")?.isJsonPrimitive == true) {
            val uuid = runCatching { UUID.fromString(bindObj.get("entity").asString) }.getOrNull()
            if (uuid == null) {
                Lantern.logger.warn("[Lantern] world image instance '$id': entity uuid 非法，丢弃")
                return null
            }
            bind = ImageBind.ENTITY
            bindEntity = uuid
        } else if (bindObj != null && bindObj.get("pos")?.isJsonArray == true) {
            val pos = doubleTriple(bindObj.get("pos"))
            if (pos == null) {
                Lantern.logger.warn("[Lantern] world image instance '$id': pos 不是 [x,y,z]，丢弃")
                return null
            }
            bind = ImageBind.POSITION
            bindWorld = bindObj.get("world")?.takeIf { it.isJsonPrimitive }?.asString
            bindX = pos.first
            bindY = pos.second
            bindZ = pos.third
        } else {
            Lantern.logger.warn("[Lantern] world image instance '$id': 缺少 bind（player/entity/pos 三选一），丢弃")
            return null
        }

        val animName = primitive(obj, "animation")?.takeIf { it.isNotBlank() }
        val anim = if (animName != null) {
            val resolved = animations(animName)
            if (resolved == null) {
                Lantern.logger.warn("[Lantern] world image instance '$id': 未知动画 '$animName'，丢弃")
                return null
            }
            resolved
        } else {
            null
        }
        val age = primitive(obj, "age")?.toIntOrNull()?.takeIf { it > 0 }
        // 寿命完备性：非循环动画播完自灭；固定坐标的循环/无动画实例必须给 age，否则永不到期。
        // 绑定实体/玩家的可以常驻（头顶称号），由服务端挂载登记表在实体消失时 remove
        if ((anim == null || anim.loop) && age == null && bind == ImageBind.POSITION) {
            Lantern.logger.warn("[Lantern] world image instance '$id': 固定坐标的循环或无动画实例缺 age，没有寿命，丢弃")
            return null
        }

        return WorldImageInstance(
            id, spec, bind, bindPlayer, bindEntity, bindWorld, bindX, bindY, bindZ,
            anim, age, spawnAtMillis, obj.takeIf { templateName != null }
        )
    }

    /** "#RRGGBB" / "#AARRGGBB" / 十进制整数。 */
    fun parseColor(raw: String?): Int? {
        if (raw == null) return null
        val s = raw.trim()
        if (s.startsWith("#")) {
            val hex = s.substring(1)
            return when (hex.length) {
                6 -> (0xFF shl 24) or hex.toInt(16)
                8 -> hex.toLong(16).toInt()
                else -> null
            }
        }
        return s.toIntOrNull()
    }

    private const val WHITE = 0xFFFFFFFF.toInt()

    private fun primitive(obj: JsonObject, key: String): String? =
        obj.get(key)?.takeIf { it.isJsonPrimitive }?.asString

    private fun doubleTriple(element: com.google.gson.JsonElement?): Triple<Double, Double, Double>? {
        if (element == null || !element.isJsonArray || element.asJsonArray.size() < 3) return null
        val array = element.asJsonArray
        val x = array.get(0).takeIf { it.isJsonPrimitive }?.asDouble ?: return null
        val y = array.get(1).takeIf { it.isJsonPrimitive }?.asDouble ?: return null
        val z = array.get(2).takeIf { it.isJsonPrimitive }?.asDouble ?: return null
        return Triple(x, y, z)
    }

    private fun doublePair(element: com.google.gson.JsonElement?): Pair<Double, Double>? {
        if (element == null || !element.isJsonArray || element.asJsonArray.size() < 2) return null
        val array = element.asJsonArray
        val a = array.get(0).takeIf { it.isJsonPrimitive }?.asDouble ?: return null
        val b = array.get(1).takeIf { it.isJsonPrimitive }?.asDouble ?: return null
        return a to b
    }
}
