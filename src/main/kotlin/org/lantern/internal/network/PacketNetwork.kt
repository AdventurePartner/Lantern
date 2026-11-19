@file:Suppress("INFERRED_INVISIBLE_RETURN_TYPE_WARNING")

package org.lantern.internal.network

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry
import net.minecraft.resources.ResourceLocation
import org.lantern.Lantern
import org.lantern.core.protocol.LanternProtocol
import org.lantern.core.protocol.MainPayloadDecoder
import org.lantern.internal.network.packet.KeyboardPacket
import org.lantern.internal.network.packet.LanternDataPacket
import org.lantern.internal.network.packet.LanternMainPacket
import org.lantern.platform.IdentifierBridge

object PacketNetwork {
    val LANTERN_DATA_ID: ResourceLocation = IdentifierBridge.of(Lantern.MOD_ID, "data")
    val KEYBOARD_ID: ResourceLocation = IdentifierBridge.of(Lantern.MOD_ID, "keyboard")
    val LANTERN_MAIN_ID: ResourceLocation = IdentifierBridge.of(Lantern.MOD_ID, "main")

    private val mainPayloadDecoder = MainPayloadDecoder()

    fun clearPendingMainChunks() {
        mainPayloadDecoder.clear()
    }

    fun registerPackets() {
        PayloadTypeRegistry.playS2C().register(LanternDataPacket.TYPE, LanternDataPacket.CODEC)
        ClientPlayNetworking.registerGlobalReceiver(LanternDataPacket.TYPE) { payload, context ->
            context.client().execute {
                NetworkParser.parse(payload.packetId, payload.obj)
            }
        }

        PayloadTypeRegistry.playS2C().register(LanternMainPacket.TYPE, LanternMainPacket.CODEC)
        ClientPlayNetworking.registerGlobalReceiver(LanternMainPacket.TYPE) { payload, context ->
            context.client().execute {
                // DISCONNECT 可能已经在 Netty 线程上清过解码器，旧连接还排着的包不能进下一个连接的暂存区
                if (context.client().connection?.getConnection()?.isConnected != true) return@execute
                mainPayloadDecoder.decode(payload.data).forEach { packet ->
                    NetworkParser.parse(packet.packetId, packet.payload)
                }
            }
        }

        PayloadTypeRegistry.playC2S().register(KeyboardPacket.TYPE, KeyboardPacket.CODEC)
        PayloadTypeRegistry.playC2S().register(LanternMainPacket.TYPE, LanternMainPacket.CODEC)
    }

    fun sendKeyboardPacket(key: String, press: Boolean, inGui: Boolean = false) {
        if (ClientPlayNetworking.canSend(LanternMainPacket.TYPE)) {
            ClientPlayNetworking.send(LanternMainPacket(LanternProtocol.encodeKeyboardC2S(key, press, inGui)))
            return
        }
        if (ClientPlayNetworking.canSend(KeyboardPacket.TYPE)) {
            ClientPlayNetworking.send(KeyboardPacket(key, press, inGui))
        }
    }

    /** C2S 动画生命周期事件上报（type 3），由 NetworkParser.animationEventSender 调用 */
    fun sendAnimationEvent(uuid: java.util.UUID, animation: String, event: String) {
        if (ClientPlayNetworking.canSend(LanternMainPacket.TYPE)) {
            ClientPlayNetworking.send(
                LanternMainPacket(LanternProtocol.encodeAnimationEventC2S(uuid.toString(), animation, event))
            )
        }
    }

    /** C2S 界面脚本消息（type 4，整帧已编码），由 NetworkParser.uiScriptSender 调用 */
    fun sendUiScriptFrame(frame: ByteArray): Boolean {
        if (!ClientPlayNetworking.canSend(LanternMainPacket.TYPE)) return false
        ClientPlayNetworking.send(LanternMainPacket(frame))
        return true
    }
}
