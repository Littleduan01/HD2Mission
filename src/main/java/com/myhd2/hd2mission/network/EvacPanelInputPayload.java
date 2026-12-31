package com.myhd2.hd2mission.network;

import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.server.EvacPanelServer;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** The player supplies a key intent, never a position, an answer, or a progress value. */
public record EvacPanelInputPayload(int action, int sessionId) implements CustomPacketPayload {
    public static final int OPEN = 4;
    public static final int CLOSE = 5;
    public static final int OPEN_LONG = 6;
    public static final Type<EvacPanelInputPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID, "evac_panel_input"));
    private static final StreamCodec<ByteBuf, EvacPanelInputPayload> CODEC = StreamCodec.of(
            (buf, value) -> { buf.writeByte(value.action()); buf.writeInt(value.sessionId()); },
            buf -> new EvacPanelInputPayload(buf.readUnsignedByte(), buf.readInt()));

    @Override public Type<EvacPanelInputPayload> type() { return TYPE; }

    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToServer(TYPE, CODEC, (message, context) -> {
            if (message.action() > OPEN_LONG) return;
            context.enqueueWork(() -> {
                if (context.player() instanceof ServerPlayer player) {
                    EvacPanelServer.handle(player, message.action(), message.sessionId());
                }
            });
        });
    }
}
