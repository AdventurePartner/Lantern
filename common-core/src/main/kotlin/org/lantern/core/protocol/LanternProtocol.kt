package org.lantern.core.protocol

import com.google.gson.JsonObject
import org.lantern.core.CoreLog
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.LinkedHashMap
import java.util.zip.Deflater
import java.util.zip.Inflater

data class MainS2CPacket(
    val packetId: Int,
    val payload: JsonObject
)

data class KeyboardC2SPacket(
    val key: String,
    val press: Boolean,
    val inGui: Boolean
)

/**
 * predicted 动作已在发起者本地起播（[instance] 是发起者生成的实例号）。
 * [length] 是本地解析到的剪辑长度：服务端没有剪辑资产，按百分比写的伤害帧/窗口靠它换算
 */
data class ActionStartC2SPacket(
    val action: String,
    val step: Int,
    val direction: String,
    val instance: Long,
    val length: Float
)

/** confirmed 动作请求服务端放行 */
data class ActionRequestC2SPacket(
    val action: String,
    val direction: String
)

/** 动作播完（[length] 是客户端读到的剪辑长度，服务端没有剪辑资产，靠它计时） */
data class ActionFinishC2SPacket(
    val uuid: String,
    val instance: Long,
    val length: Float
)

/** 界面脚本 `server.send(name, data)`；[data] 是 JSON 文本，没带数据时为 `null` */
data class UiScriptC2SPacket(
    val screenId: String,
    val name: String,
    val data: String
)

/**
 * 客户端 lantern:main 解码器，每个连接一份（断线时 [clear]）。
 *
 * 字段表按位置编码，版本不一致时解出来的不是报错就是错位的值，所以数据要等同版本的协议版本包确认后才解。
 * 服务端最先发版本包，但代理链路会打乱同一 tick 内插件消息的先后：版本包之前到的帧按到达顺序暂存，
 * 版本一致时跟在版本包后面一起交出，不一致或识别出旧版 JSON 帧时丢弃。
 * 协议版本包本身（以及旧版 JSON 帧）作为 [LanternProtocol.PROTOCOL_INFO_PACKET_ID] 交给上层提示玩家，
 * payload 里的 held / overflow 是补交的帧数和超出暂存上限丢掉的帧数。
 *
 * Fabric 的断线事件可能在 Netty 线程上调 [clear]，两个入口都加锁
 */
class MainPayloadDecoder {
    private enum class Handshake { PENDING, ACCEPTED, REJECTED }

    private class PendingMessage(val totalChunks: Int) {
        val chunks = arrayOfNulls<ByteArray>(totalChunks)
        var receivedChunks = 0
        var receivedBytes = 0
    }

    private val pendingMessages = LinkedHashMap<Int, PendingMessage>()
    private val heldFrames = ArrayList<ByteArray>()
    private var heldBytes = 0L
    private var heldOverflow = 0
    private var handshake = Handshake.PENDING
    private var legacyReported = false
    private val reportedFailures = HashSet<Int>()

    @Synchronized
    fun decode(data: ByteArray): List<MainS2CPacket> {
        if (data.isEmpty()) return emptyList()
        val head = data[0].toInt() and 0xFF
        return try {
            when {
                head == LanternProtocol.PROTOCOL_INFO_PACKET_ID -> onProtocolInfo(data)
                head == LanternProtocol.CHUNK_FRAME_HEAD && isLegacyJsonFrame(data) -> reportLegacy()
                handshake == Handshake.ACCEPTED -> listOfNotNull(decodeData(data))
                handshake == Handshake.PENDING -> {
                    hold(data)
                    emptyList()
                }
                else -> emptyList()
            }
        } catch (e: Exception) {
            reportFailure(head, e)
            emptyList()
        }
    }

    @Synchronized
    fun clear() {
        pendingMessages.clear()
        releaseHeld()
        handshake = Handshake.PENDING
        legacyReported = false
        reportedFailures.clear()
    }

    private fun onProtocolInfo(frame: ByteArray): List<MainS2CPacket> {
        val reader = PacketReader(frame, 1)
        val version = reader.readVarInt()
        reader.expectEnd()
        val held = ArrayList(heldFrames)
        val overflow = heldOverflow
        releaseHeld()
        if (version != LanternProtocol.PROTOCOL_VERSION) {
            handshake = Handshake.REJECTED
            return listOf(LanternProtocol.protocolInfoPacket(version))
        }
        handshake = Handshake.ACCEPTED
        val packets = ArrayList<MainS2CPacket>(held.size + 1)
        packets.add(LanternProtocol.protocolInfoPacket(version, held.size, overflow))
        held.forEach { heldFrame ->
            try {
                decodeData(heldFrame)?.let { packets.add(it) }
            } catch (e: Exception) {
                reportFailure(heldFrame[0].toInt() and 0xFF, e)
            }
        }
        return packets
    }

    private fun hold(frame: ByteArray) {
        if (heldFrames.size >= MAX_HELD_FRAMES || heldBytes + frame.size > MAX_HELD_BYTES) {
            heldOverflow++
            return
        }
        heldFrames.add(frame)
        heldBytes += frame.size
    }

    private fun releaseHeld() {
        heldFrames.clear()
        heldBytes = 0L
        heldOverflow = 0
    }

    private fun reportFailure(head: Int, e: Exception) {
        val packetId = head and LanternProtocol.PACKET_ID_MASK
        if (reportedFailures.add(packetId)) {
            CoreLog.logger.warning("lantern:main packet $packetId failed to decode and was dropped: ${e.message}")
        }
    }

    private fun decodeData(data: ByteArray): MainS2CPacket? {
        if ((data[0].toInt() and 0xFF) == LanternProtocol.CHUNK_FRAME_HEAD) {
            return decodeChunk(data)?.let { decodeFrame(it) }
        }
        return decodeFrame(data)
    }

    private fun decodeFrame(frame: ByteArray): MainS2CPacket {
        val head = frame[0].toInt() and 0xFF
        val packetId = head and LanternProtocol.PACKET_ID_MASK
        if (packetId == LanternProtocol.CHUNK_FRAME_HEAD || packetId == LanternProtocol.PROTOCOL_INFO_PACKET_ID) {
            throw MalformedPacketException("frame head $head is not a data packet")
        }

        val reader = PacketReader(frame, 1)
        val body = if (head and LanternProtocol.COMPRESSED_FLAG != 0) {
            val expectedLength = reader.readVarInt()
            LanternProtocol.inflate(reader.readRemaining(), expectedLength)
        } else {
            reader.readRemaining()
        }
        return MainS2CPacket(packetId, LanternProtocol.decodeBody(packetId, body))
    }

    private fun decodeChunk(data: ByteArray): ByteArray? {
        val reader = PacketReader(data, 1)
        val messageId = reader.readVarInt()
        val totalChunks = reader.readVarInt()
        val chunkIndex = reader.readVarInt()
        val chunk = reader.readRemaining()

        if (
            totalChunks !in 1..MAX_CHUNKS ||
            chunkIndex !in 0 until totalChunks ||
            chunk.isEmpty() || chunk.size > MAX_CHUNK_BYTES
        ) {
            return null
        }

        var pending = pendingMessages[messageId]
        if (pending == null) {
            if (pendingMessages.size >= MAX_PENDING_MESSAGES) return null
            pending = PendingMessage(totalChunks)
            pendingMessages[messageId] = pending
        } else if (pending.totalChunks != totalChunks) {
            pendingMessages.remove(messageId)
            return null
        }

        if (pending.chunks[chunkIndex] != null) return null
        if (pending.receivedBytes.toLong() + chunk.size > MAX_MESSAGE_BYTES) {
            pendingMessages.remove(messageId)
            return null
        }

        pending.chunks[chunkIndex] = chunk
        pending.receivedChunks++
        pending.receivedBytes += chunk.size
        if (pending.receivedChunks != totalChunks) return null

        pendingMessages.remove(messageId)
        val assembled = ByteArray(pending.receivedBytes)
        var offset = 0
        pending.chunks.forEach { stored ->
            stored!!.copyInto(assembled, offset)
            offset += stored.size
        }
        return assembled
    }

    /** 旧版 JSON 帧：type 0 + int packetId，packetId 都小于 256，所以前四个字节全是 0 */
    private fun isLegacyJsonFrame(data: ByteArray): Boolean =
        handshake != Handshake.ACCEPTED && data.size >= 5 &&
            data[1].toInt() == 0 && data[2].toInt() == 0 && data[3].toInt() == 0

    private fun reportLegacy(): List<MainS2CPacket> {
        handshake = Handshake.REJECTED
        releaseHeld()
        if (legacyReported) return emptyList()
        legacyReported = true
        return listOf(LanternProtocol.protocolInfoPacket(LanternProtocol.LEGACY_JSON_PROTOCOL_VERSION))
    }

    private companion object {
        const val MAX_PENDING_MESSAGES = 128
        const val MAX_CHUNKS = 4096
        const val MAX_CHUNK_BYTES = 32766
        const val MAX_MESSAGE_BYTES = LanternProtocol.MAX_MESSAGE_BYTES
        const val MAX_HELD_FRAMES = MAX_CHUNKS
        const val MAX_HELD_BYTES = MAX_MESSAGE_BYTES
    }
}

/**
 * lantern:main 的线上格式。
 *
 * S2C 帧的首字节：
 *   0x01..0x7E  packetId，后面直接是包体
 *   | 0x80      最高位 = 包体经 zlib 压缩，先写 varint 解压后长度
 *   0x00        分片：varint 消息号 + varint 总片数 + varint 片序号 + 片数据，拼完是一个普通帧
 *   0x7F        协议版本：varint 版本号，格式永远不变
 * 包体：有字段表的包按 [PacketSchemas] 逐字段写，其余整包走 [BinaryJson]。
 *
 * C2S 帧：1 键盘、4 界面脚本消息、5 动作起播、6 动作请求、7 动作播完（3 旧动画事件已退役）
 */
object LanternProtocol {
    const val CHANNEL_MAIN = "lantern:main"

    /** 线上格式或 [PacketSchemas] 有任何改动都要加一 */
    const val PROTOCOL_VERSION = 4
    /** 第一版：type 0 + int packetId + JSON 文本 */
    const val LEGACY_JSON_PROTOCOL_VERSION = 1

    const val CHUNK_FRAME_HEAD = 0x00
    const val PROTOCOL_INFO_PACKET_ID = 0x7F
    const val COMPRESSED_FLAG = 0x80
    const val PACKET_ID_MASK = 0x7F

    const val C2S_KEYBOARD_PACKET_TYPE = 1
    const val C2S_UI_SCRIPT_PACKET_TYPE = 4
    const val C2S_ACTION_START_PACKET_TYPE = 5
    const val C2S_ACTION_REQUEST_PACKET_TYPE = 6
    const val C2S_ACTION_FINISH_PACKET_TYPE = 7

    /** 界面脚本消息里 JSON 数据的上限（UTF-8 字节），整帧仍在一条插件消息之内 */
    const val MAX_UI_SCRIPT_DATA_BYTES = 32 * 1024 - 512

    /** 超过这个大小的帧要分片（Bukkit 插件消息上限） */
    const val MAX_FRAME_BYTES = 32766
    const val MAX_CHUNK_PAYLOAD_BYTES = 32_000
    const val MAX_MESSAGE_BYTES = 64 * 1024 * 1024
    /** 包体达到这个大小才尝试压缩 */
    const val COMPRESSION_THRESHOLD = 256

    /**
     * 编码一个 S2C 包。[onSchemaMiss] 在字段落进附加字段区时回调字段路径，
     * 服务端用它提示字段表该补了
     */
    fun encodeS2C(packetId: Int, payload: JsonObject, onSchemaMiss: ((String) -> Unit)? = null): ByteArray {
        require(packetId in 1 until PROTOCOL_INFO_PACKET_ID) { "packetId $packetId out of range 1..126" }
        val body = encodeBody(packetId, payload, onSchemaMiss)
        if (body.size >= COMPRESSION_THRESHOLD) {
            val compressed = deflate(body)
            val header = PacketWriter(8)
            header.writeByte(packetId or COMPRESSED_FLAG)
            header.writeVarInt(body.size)
            if (header.size + compressed.size < body.size + 1) {
                header.writeBytes(compressed)
                return header.toByteArray()
            }
        }
        val frame = PacketWriter(body.size + 1)
        frame.writeByte(packetId)
        frame.writeBytes(body)
        return frame.toByteArray()
    }

    fun encodeProtocolInfo(): ByteArray {
        val writer = PacketWriter(8)
        writer.writeByte(PROTOCOL_INFO_PACKET_ID)
        writer.writeVarInt(PROTOCOL_VERSION)
        return writer.toByteArray()
    }

    /** 帧不超过 [MAX_FRAME_BYTES] 时原样返回；否则切成分片帧 */
    fun splitIntoChunks(frame: ByteArray, messageId: Int): List<ByteArray> {
        if (frame.size <= MAX_FRAME_BYTES) return listOf(frame)
        val totalChunks = (frame.size + MAX_CHUNK_PAYLOAD_BYTES - 1) / MAX_CHUNK_PAYLOAD_BYTES
        return (0 until totalChunks).map { chunkIndex ->
            val offset = chunkIndex * MAX_CHUNK_PAYLOAD_BYTES
            val length = (frame.size - offset).coerceAtMost(MAX_CHUNK_PAYLOAD_BYTES)
            val writer = PacketWriter(length + 16)
            writer.writeByte(CHUNK_FRAME_HEAD)
            writer.writeVarInt(messageId)
            writer.writeVarInt(totalChunks)
            writer.writeVarInt(chunkIndex)
            writer.writeBytes(frame, offset, length)
            writer.toByteArray()
        }
    }

    internal fun encodeBody(packetId: Int, payload: JsonObject, onSchemaMiss: ((String) -> Unit)?): ByteArray {
        val ctx = EncodeContext(PacketWriter(), onSchemaMiss)
        val schema = PacketSchemas.of(packetId)
        if (schema != null) {
            RecordCodec.write(ctx, schema, payload, "", 0)
        } else {
            BinaryJson.writeObjectBody(ctx, payload, 0)
        }
        return ctx.writer.toByteArray()
    }

    internal fun decodeBody(packetId: Int, body: ByteArray): JsonObject {
        val ctx = DecodeContext(PacketReader(body))
        val schema = PacketSchemas.of(packetId)
        val payload = if (schema != null) {
            RecordCodec.read(ctx, schema, 0)
        } else {
            BinaryJson.readObjectBody(ctx, 0)
        }
        ctx.reader.expectEnd()
        return payload
    }

    internal fun protocolInfoPacket(version: Int, held: Int = 0, overflow: Int = 0): MainS2CPacket {
        val payload = JsonObject()
        payload.addProperty("version", version)
        if (held > 0) payload.addProperty("held", held)
        if (overflow > 0) payload.addProperty("overflow", overflow)
        return MainS2CPacket(PROTOCOL_INFO_PACKET_ID, payload)
    }

    private fun deflate(input: ByteArray): ByteArray {
        val deflater = Deflater()
        try {
            deflater.setInput(input)
            deflater.finish()
            val output = ByteArrayOutputStream(input.size / 2 + 64)
            val buffer = ByteArray(8192)
            while (!deflater.finished()) {
                val count = deflater.deflate(buffer)
                output.write(buffer, 0, count)
            }
            return output.toByteArray()
        } finally {
            deflater.end()
        }
    }

    /** 解压到恰好 [expectedLength] 字节；数据比声明的短或长都拒绝（防压缩炸弹） */
    internal fun inflate(input: ByteArray, expectedLength: Int): ByteArray {
        if (expectedLength !in 1..MAX_MESSAGE_BYTES) {
            throw MalformedPacketException("declared length $expectedLength out of range")
        }
        val inflater = Inflater()
        try {
            inflater.setInput(input)
            val output = ByteArray(expectedLength)
            var written = 0
            while (written < expectedLength) {
                val count = inflater.inflate(output, written, expectedLength - written)
                if (count == 0 && (inflater.finished() || inflater.needsInput() || inflater.needsDictionary())) {
                    throw MalformedPacketException("compressed body shorter than declared $expectedLength bytes")
                }
                written += count
            }
            if (!inflater.finished() && inflater.inflate(ByteArray(1)) != 0) {
                throw MalformedPacketException("compressed body longer than declared $expectedLength bytes")
            }
            if (!inflater.finished() || inflater.remaining != 0) {
                throw MalformedPacketException("compressed body has trailing data")
            }
            return output
        } finally {
            inflater.end()
        }
    }

    fun encodeKeyboardC2S(key: String, press: Boolean, inGui: Boolean): ByteArray {
        val output = ByteArrayOutputStream()
        DataOutputStream(output).use { data ->
            data.writeByte(C2S_KEYBOARD_PACKET_TYPE)
            val keyBytes = key.toByteArray(Charsets.UTF_8)
            data.writeInt(keyBytes.size)
            data.write(keyBytes)
            data.writeBoolean(press)
            data.writeBoolean(inGui)
        }
        return output.toByteArray()
    }

    fun decodeKeyboardC2S(data: ByteArray): KeyboardC2SPacket? {
        if (data.isEmpty()) return null

        return try {
            DataInputStream(ByteArrayInputStream(data)).use { input ->
                if (input.readByte().toInt() != C2S_KEYBOARD_PACKET_TYPE) return null
                val length = input.readInt()
                if (length !in 0..MAX_KEY_BYTES || length > input.available()) return null
                val bytes = ByteArray(length)
                input.readFully(bytes)
                val press = input.readBoolean()
                val inGui = if (input.available() > 0) input.readBoolean() else false
                KeyboardC2SPacket(String(bytes, Charsets.UTF_8), press, inGui)
            }
        } catch (_: Exception) {
            null
        }
    }

    private const val MAX_KEY_BYTES = 1024

    private const val MAX_ACTION_ID_CHARS = 128
    private const val MAX_DIRECTION_CHARS = 32

    private fun c2s(type: Int, body: (DataOutputStream) -> Unit): ByteArray {
        val output = ByteArrayOutputStream()
        DataOutputStream(output).use { data ->
            data.writeByte(type)
            body(data)
        }
        return output.toByteArray()
    }

    private inline fun <T> readC2S(data: ByteArray, type: Int, body: (DataInputStream) -> T?): T? {
        if (data.isEmpty()) return null
        return try {
            DataInputStream(ByteArrayInputStream(data)).use { input ->
                if (input.readByte().toInt() != type) return null
                body(input)
            }
        } catch (_: Exception) {
            null
        }
    }

    fun encodeActionStartC2S(action: String, step: Int, direction: String, instance: Long, length: Float): ByteArray =
        c2s(C2S_ACTION_START_PACKET_TYPE) {
            it.writeUTF(action)
            it.writeByte(step)
            it.writeUTF(direction)
            it.writeLong(instance)
            it.writeFloat(length)
        }

    fun decodeActionStartC2S(data: ByteArray): ActionStartC2SPacket? = readC2S(data, C2S_ACTION_START_PACKET_TYPE) { input ->
        val action = input.readUTF()
        if (action.length !in 1..MAX_ACTION_ID_CHARS) return@readC2S null
        val step = input.readUnsignedByte()
        val direction = input.readUTF()
        if (direction.length !in 1..MAX_DIRECTION_CHARS) return@readC2S null
        val instance = input.readLong()
        val length = input.readFloat()
        if (length.isNaN() || length < 0f || length > 3600f) return@readC2S null
        ActionStartC2SPacket(action, step, direction, instance, length)
    }

    fun encodeActionRequestC2S(action: String, direction: String): ByteArray =
        c2s(C2S_ACTION_REQUEST_PACKET_TYPE) {
            it.writeUTF(action)
            it.writeUTF(direction)
        }

    fun decodeActionRequestC2S(data: ByteArray): ActionRequestC2SPacket? = readC2S(data, C2S_ACTION_REQUEST_PACKET_TYPE) { input ->
        val action = input.readUTF()
        if (action.length !in 1..MAX_ACTION_ID_CHARS) return@readC2S null
        val direction = input.readUTF()
        if (direction.length !in 1..MAX_DIRECTION_CHARS) return@readC2S null
        ActionRequestC2SPacket(action, direction)
    }

    fun encodeActionFinishC2S(uuid: String, instance: Long, length: Float): ByteArray =
        c2s(C2S_ACTION_FINISH_PACKET_TYPE) {
            it.writeUTF(uuid)
            it.writeLong(instance)
            it.writeFloat(length)
        }

    fun decodeActionFinishC2S(data: ByteArray): ActionFinishC2SPacket? = readC2S(data, C2S_ACTION_FINISH_PACKET_TYPE) { input ->
        val uuid = input.readUTF()
        if (uuid.length !in 1..64) return@readC2S null
        val instance = input.readLong()
        val length = input.readFloat()
        if (length.isNaN() || length < 0f || length > 3600f) return@readC2S null
        ActionFinishC2SPacket(uuid, instance, length)
    }

    /** 超出长度上限时返回 null，由调用方丢弃（脚本侧已先按同样的上限报错） */
    fun encodeUiScriptC2S(screenId: String, name: String, data: String): ByteArray? {
        if (screenId.length !in 1..MAX_UI_SCRIPT_ID_CHARS || name.length !in 1..MAX_UI_SCRIPT_NAME_CHARS) return null
        val dataBytes = data.toByteArray(Charsets.UTF_8)
        if (dataBytes.size > MAX_UI_SCRIPT_DATA_BYTES) return null
        val output = ByteArrayOutputStream()
        DataOutputStream(output).use { out ->
            out.writeByte(C2S_UI_SCRIPT_PACKET_TYPE)
            out.writeUTF(screenId)
            out.writeUTF(name)
            out.writeInt(dataBytes.size)
            out.write(dataBytes)
        }
        return output.toByteArray()
    }

    fun decodeUiScriptC2S(data: ByteArray): UiScriptC2SPacket? {
        if (data.isEmpty()) return null
        return try {
            DataInputStream(ByteArrayInputStream(data)).use { input ->
                if (input.readByte().toInt() != C2S_UI_SCRIPT_PACKET_TYPE) return null
                val screenId = input.readUTF()
                if (screenId.length !in 1..MAX_UI_SCRIPT_ID_CHARS) return null
                val name = input.readUTF()
                if (name.length !in 1..MAX_UI_SCRIPT_NAME_CHARS) return null
                val length = input.readInt()
                if (length !in 0..MAX_UI_SCRIPT_DATA_BYTES || length > input.available()) return null
                val bytes = ByteArray(length)
                input.readFully(bytes)
                UiScriptC2SPacket(screenId, name, String(bytes, Charsets.UTF_8))
            }
        } catch (_: Exception) {
            null
        }
    }

    const val MAX_UI_SCRIPT_ID_CHARS = 128
    const val MAX_UI_SCRIPT_NAME_CHARS = 64
}
