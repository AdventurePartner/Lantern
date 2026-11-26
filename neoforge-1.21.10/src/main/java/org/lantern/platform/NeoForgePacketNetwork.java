package org.lantern.platform;

import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import net.neoforged.neoforge.client.network.event.RegisterClientPayloadHandlersEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import org.lantern.core.protocol.LanternProtocol;
import org.lantern.core.protocol.MainPayloadDecoder;
import org.lantern.core.protocol.MainS2CPacket;
import org.lantern.internal.network.NetworkParser;

public final class NeoForgePacketNetwork {
    private static final MainPayloadDecoder DECODER = new MainPayloadDecoder();

    private NeoForgePacketNetwork() {
    }

    public static void register(IEventBus modBus) {
        modBus.addListener(
            RegisterPayloadHandlersEvent.class,
            (Consumer<RegisterPayloadHandlersEvent>) NeoForgePacketNetwork::registerPayloads
        );
        modBus.addListener(
            RegisterClientPayloadHandlersEvent.class,
            (Consumer<RegisterClientPayloadHandlersEvent>) NeoForgePacketNetwork::registerClientHandlers
        );
    }

    private static void registerPayloads(RegisterPayloadHandlersEvent event) {
        event.registrar("1")
            .optional()
            .playBidirectional(
                LanternMainPayload.TYPE,
                LanternMainPayload.STREAM_CODEC,
                (payload, context) -> {
                }
            );
    }

    private static void registerClientHandlers(RegisterClientPayloadHandlersEvent event) {
        event.register(LanternMainPayload.TYPE, NeoForgePacketNetwork::handleClientPayload);
    }

    private static void handleClientPayload(LanternMainPayload payload, IPayloadContext context) {
        for (MainS2CPacket packet : DECODER.decode(payload.data())) {
            NetworkParser.INSTANCE.parse(packet.getPacketId(), packet.getPayload());
        }
    }

    public static boolean sendKeyboardPacket(String key, boolean press, boolean inGui) {
        ClientPacketListener listener = Minecraft.getInstance().getConnection();
        if (listener == null || !listener.hasChannel(LanternMainPayload.TYPE)) {
            return false;
        }

        byte[] data = LanternProtocol.INSTANCE.encodeKeyboardC2S(key, press, inGui);
        ClientPacketDistributor.sendToServer(new LanternMainPayload(data));
        return true;
    }

    /**
     * C2S 已编码整帧（type 4 界面脚本、type 5/6/7 动作），由共享 NetworkParser.uiScriptSender / frameSender 调用。
     */
    public static boolean sendUiScriptFrame(byte[] frame) {
        ClientPacketListener listener = Minecraft.getInstance().getConnection();
        if (listener == null || !listener.hasChannel(LanternMainPayload.TYPE)) {
            return false;
        }

        ClientPacketDistributor.sendToServer(new LanternMainPayload(frame));
        return true;
    }

    public static void clear() {
        DECODER.clear();
    }
}
