package org.lantern.anim

import com.google.gson.JsonObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import org.lantern.Lantern
import org.lantern.core.animgraph.def.AnimDefs
import org.lantern.core.animgraph.def.ClipSetDef
import org.lantern.core.animgraph.def.DefIssues
import org.lantern.core.animgraph.def.DefParser
import org.lantern.core.animgraph.def.GraphDef
import org.lantern.core.animgraph.def.RigDef
import org.lantern.core.animgraph.runtime.ServerPlay
import org.lantern.core.protocol.LanternProtocol
import org.lantern.internal.network.NetworkParser

/**
 * 客户端动画会话状态（五端共用，不碰 Minecraft 类型）：服务端下发的动画定义、参数快照、
 * 还没被消费的播放/控制/触发器消息、调试叠层开关，以及动作的 C2S 上报。
 *
 * 服务端消息先进收件箱，由各端 AnimationHost 在驱动实体时取走：实体还没渲染过（没有图实例）时
 * 消息不会丢，几秒内进入视野照样播出来
 */
object AnimClient {

    sealed class Message {
        class Play(val play: ServerPlay) : Message()
        class Control(val instance: Long, val op: String, val value: Float, val action: String?) : Message()
        class Trigger(val name: String) : Message()
    }

    private class Inbound(val atMs: Long, val message: Message)

    @Volatile
    var defs: AnimDefs = AnimDefs.EMPTY
        private set

    /** 每收到一次定义加一：图实例据此判断要不要重建 */
    @Volatile
    var version = 0
        private set

    private val params = ConcurrentHashMap<UUID, Pair<Int, JsonObject>>()
    private var paramSeq = 0
    private val inbox = ConcurrentHashMap<UUID, MutableList<Inbound>>()

    @Volatile
    var debugEnabled = false
        private set

    @Volatile
    var debugTarget: UUID? = null
        private set

    /** 收件箱里的消息这么久没被取走就作废（实体一直没进视野） */
    private const val INBOX_TTL_MS = 5000L

    // ------------------------------------------------------------ 收包（25 ~ 30）

    fun handle(packetId: Int, obj: JsonObject) {
        when (packetId) {
            25 -> onDefs(obj)
            26 -> onParams(obj)
            27 -> uuidOf(obj)?.let { post(it, Message.Trigger(obj.get("trigger")?.asString ?: return)) }
            28 -> onPlay(obj)
            29 -> onControl(obj)
            30 -> {
                debugEnabled = obj.get("enabled")?.asBoolean ?: false
                debugTarget = uuidOf(obj, "target")
            }
        }
    }

    private fun onDefs(obj: JsonObject) {
        val tree = obj.getAsJsonObject("defs") ?: return
        val issues = DefIssues()
        val parsed = DefParser.parse(tree, issues)
        // 服务端加载时已经校验过；客户端这里报错多半是两端版本不一致
        issues.list.filter { it.error }.take(10).forEach { Lantern.logger.warn("[Lantern] 动画定义：{}", it) }
        defs = parsed
        version++
        Lantern.logger.info(
            "[Lantern] 收到动画定义：{} 张图、{} 个动作、{} 个骨架", parsed.graphs.size, parsed.actions.size, parsed.rigs.size
        )
    }

    private fun onParams(obj: JsonObject) {
        val uuid = uuidOf(obj) ?: return
        val values = obj.getAsJsonObject("values") ?: JsonObject()
        params[uuid] = (++paramSeq) to values
    }

    private fun onPlay(obj: JsonObject) {
        val uuid = uuidOf(obj) ?: return
        val play = ServerPlay(
            actionId = obj.get("action")?.asString?.takeIf { it.isNotEmpty() },
            step = obj.get("step")?.asInt ?: 0,
            direction = obj.get("direction")?.asString ?: "none",
            instance = obj.get("instance")?.asLong ?: return,
            offset = obj.get("offset")?.asFloat ?: 0f,
            report = obj.get("report")?.asBoolean ?: false,
            clip = obj.get("clip")?.asString,
            library = obj.get("library")?.asString,
            slot = obj.get("slot")?.asString,
            priority = obj.get("priority")?.asInt ?: 100,
            loop = obj.get("loop")?.asBoolean ?: false,
            speed = obj.get("speed")?.asFloat ?: 1f,
            blendIn = obj.get("blend-in")?.asFloat ?: 0.25f,
            blendOut = obj.get("blend-out")?.asFloat ?: 0.25f
        )
        post(uuid, Message.Play(play))
    }

    private fun onControl(obj: JsonObject) {
        val uuid = uuidOf(obj) ?: return
        post(
            uuid,
            Message.Control(
                obj.get("instance")?.asLong ?: 0L,
                obj.get("op")?.asString ?: return,
                obj.get("value")?.asFloat ?: 0f,
                obj.get("action")?.asString
            )
        )
    }

    private fun post(uuid: UUID, message: Message) {
        val list = inbox.computeIfAbsent(uuid) { ArrayList() }
        synchronized(list) {
            list += Inbound(System.currentTimeMillis(), message)
            // 防止看不见的实体堆积消息
            while (list.size > 64) list.removeAt(0)
        }
    }

    private fun uuidOf(obj: JsonObject, key: String = "uuid"): UUID? =
        obj.get(key)?.asString?.let { runCatching { UUID.fromString(it) }.getOrNull() }

    // ------------------------------------------------------------ 供 AnimationHost 取用

    /** 取走实体的待处理消息（过期的丢掉） */
    fun drain(uuid: UUID): List<Message> {
        val list = inbox.remove(uuid) ?: return emptyList()
        val now = System.currentTimeMillis()
        return synchronized(list) { list.filter { now - it.atMs <= INBOX_TTL_MS }.map { it.message } }
    }

    /** 实体的服务端参数快照：(序号, 参数名 -> 值) */
    fun paramsOf(uuid: UUID): Pair<Int, JsonObject>? = params[uuid]

    fun graph(id: String?): GraphDef? = id?.let { defs.graphs[it] }

    fun rigOf(graph: GraphDef): RigDef? = graph.rig?.let { defs.rigs[it] }

    private fun defaultSet(graph: GraphDef): ClipSetDef? =
        graph.clipsets["default"] ?: graph.clipsets.values.firstOrNull()

    private fun chain(graph: GraphDef, set: ClipSetDef?): Sequence<ClipSetDef> =
        generateSequence(set) { s -> s.parent?.let { graph.clipsets[it] } }.take(8)

    /** 图的默认剪辑集所在动画库（GeckoLib 的 getAnimationResource 与贴身部件用） */
    fun defaultLibrary(graphId: String?): String? {
        val graph = graph(graphId) ?: return null
        return chain(graph, defaultSet(graph)).firstNotNullOfOrNull { it.library }
    }

    /** 默认剪辑集里某个键对应的剪辑名 */
    fun clipName(graphId: String?, key: String): String? {
        val graph = graph(graphId) ?: return null
        return chain(graph, defaultSet(graph)).firstNotNullOfOrNull { it.clips[key] }
    }

    // ------------------------------------------------------------ C2S

    fun sendStart(action: String, step: Int, direction: String, instance: Long, length: Float) {
        NetworkParser.frameSender?.invoke(LanternProtocol.encodeActionStartC2S(action, step, direction, instance, length))
    }

    fun sendRequest(action: String, direction: String) {
        NetworkParser.frameSender?.invoke(LanternProtocol.encodeActionRequestC2S(action, direction))
    }

    fun sendFinish(entity: UUID, instance: Long, length: Float) {
        NetworkParser.frameSender?.invoke(LanternProtocol.encodeActionFinishC2S(entity.toString(), instance, length))
    }

    // ------------------------------------------------------------ 清理

    /**
     * 实体离开客户端世界：丢掉没送达的消息。参数快照保留——实体可能还在服务端的广播半径内
     * （服务端不会重发），走回视距时要接着用
     */
    fun forget(uuid: UUID) {
        inbox.remove(uuid)
    }

    fun clearSession() {
        defs = AnimDefs.EMPTY
        version++
        params.clear()
        inbox.clear()
        debugEnabled = false
        debugTarget = null
    }
}
