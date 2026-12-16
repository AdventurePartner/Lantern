package org.lantern.worldimage

import com.google.gson.JsonObject
import org.lantern.Lantern
import org.lantern.core.image.ImageAnims
import org.lantern.core.image.ImageAnimSpec
import org.lantern.core.image.WorldImageCodecs

/**
 * 世界图片的模板表、动画表与在播实例表。五个客户端平台共享（编进各自 source set），
 * 渲染入口 [WorldImageRenderer] 由各平台的世界渲染钩子驱动。
 *
 * 调用侧（NetworkParser 的 22/23 分支）已把收包统一调度到主线程，这里的表都是主线程访问。
 */
object WorldImageManager {

    /** 首个模板表到达前最多暂存多少条实例指令（进服同步正常只有几十条） */
    private const val MAX_PENDING = 1024

    private val templates = LinkedHashMap<String, WorldImageSpec>()
    private val animations = LinkedHashMap<String, ImageAnimSpec>()
    private val instances = LinkedHashMap<String, WorldImageInstance>()

    /**
     * 本次会话还没收到过模板表（opcode 22）时到达的实例指令。代理链路会打乱同一 tick 内
     * 插件消息的先后，进服同步里挂在实体上的称号可能早于模板表到达；那时解析会因为
     * 未知模板被丢掉，而常驻的称号服务端不会再发第二次
     */
    private val pending = ArrayDeque<JsonObject>()
    private var configReceived = false
    private var pendingOverflowWarned = false

    init {
        animations.putAll(ImageAnims.BUILT_INS)
    }

    /**
     * opcode 22：模板与动画表整体重建。引用了模板的在播实例按新表重新解析（沿用开始时间），
     * 其余实例保持原样；之后补交模板表到达前暂存的实例指令。
     */
    fun handleConfig(obj: JsonObject) {
        // 先全量解析、后原子提交：中途任何一条抛异常都不会留下"新模板 + 旧动画"的半更新状态
        val newTemplates = LinkedHashMap<String, WorldImageSpec>()
        jsonSection(obj, "images")?.entrySet()?.forEach { (name, element) ->
            if (!element.isJsonObject) return@forEach
            val spec = runCatching { WorldImageCodec.parseSpec(element.asJsonObject, null) }
                .getOrElse {
                    Lantern.logger.warn("[Lantern] world image template '$name' 解析失败：${it.message}")
                    null
                } ?: return@forEach
            newTemplates[name] = spec
        }
        val customs = WorldImageCodecs.parseAnimations(jsonSection(obj, "animations"))

        templates.clear()
        templates.putAll(newTemplates)
        animations.clear()
        animations.putAll(ImageAnims.BUILT_INS)
        animations.putAll(customs)
        Lantern.logger.info(
            "[Lantern] world images synced: {} templates, {} animations ({} custom)",
            templates.size, animations.size, customs.size
        )

        reresolveInstances()
        configReceived = true
        if (pending.isNotEmpty()) {
            Lantern.logger.info("[Lantern] world images: {} 条实例指令早于模板表到达，现在补交", pending.size)
            while (pending.isNotEmpty()) apply(pending.removeFirst())
        }
    }

    /** opcode 23：spawn 同 id = 整体替换（重启动画），remove 按 id，clear 清空。 */
    fun handleCommand(obj: JsonObject) {
        if (configReceived) {
            apply(obj)
            return
        }
        if (pending.size >= MAX_PENDING) {
            pending.removeFirst()
            if (!pendingOverflowWarned) {
                pendingOverflowWarned = true
                Lantern.logger.warn("[Lantern] world images: 模板表迟迟未到，暂存的实例指令超过 {} 条，丢弃最早的", MAX_PENDING)
            }
        }
        pending.addLast(obj)
    }

    /** 断线/换服清空：实例、模板与实体变量随会话作废（否则跨服残留成幽灵图），动画表回内置基线。 */
    fun clear() {
        templates.clear()
        animations.clear()
        animations.putAll(ImageAnims.BUILT_INS)
        instances.clear()
        pending.clear()
        configReceived = false
        pendingOverflowWarned = false
        WorldImageVariables.clear()
    }

    /** 渲染帧调用：先剔除到期实例，再给出快照（渲染线程与主线程同为渲染侧调用）。 */
    fun activeInstances(nowMillis: Long): List<WorldImageInstance> {
        instances.values.removeIf { instance ->
            val ticks = (nowMillis - instance.spawnAtMillis) / 50.0
            ImageAnims.finished(instance.anim, ticks) ||
                (instance.ageTicks != null && ticks >= instance.ageTicks)
        }
        return instances.values.toList()
    }

    private fun apply(obj: JsonObject) {
        when (obj.get("action")?.takeIf { it.isJsonPrimitive }?.asString) {
            "spawn" -> {
                val array = obj.get("images")?.takeIf { it.isJsonArray }?.asJsonArray ?: return
                array.forEach { element ->
                    if (!element.isJsonObject) return@forEach
                    val instance = runCatching {
                        WorldImageCodec.parseInstance(element.asJsonObject, templates::get, animations::get)
                    }.getOrElse {
                        Lantern.logger.warn("[Lantern] world image instance 解析失败：${it.message}")
                        null
                    } ?: return@forEach
                    instances[instance.id] = instance
                }
            }
            "remove" -> obj.get("ids")?.takeIf { it.isJsonArray }?.asJsonArray?.forEach { element ->
                if (element.isJsonPrimitive) instances.remove(element.asString)
            }
            "clear" -> instances.clear()
        }
    }

    /** 模板表换了：引用模板的实例按新表重新解析；模板没了的解析失败（已记 warn）就删掉 */
    private fun reresolveInstances() {
        val iterator = instances.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            val source = entry.value.source ?: continue
            val reparsed = runCatching {
                WorldImageCodec.parseInstance(source, templates::get, animations::get, entry.value.spawnAtMillis)
            }.getOrNull()
            if (reparsed == null) iterator.remove() else entry.setValue(reparsed)
        }
    }

    /** 字段存在且是 JsonObject 才取出，否则 null——getAsJsonObject 对异类型字段会抛异常。 */
    private fun jsonSection(obj: JsonObject, key: String): JsonObject? =
        obj.get(key)?.takeIf { it.isJsonObject }?.asJsonObject
}
