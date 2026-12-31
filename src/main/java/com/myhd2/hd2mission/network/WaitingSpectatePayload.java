package com.myhd2.hd2mission.network;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 *  #5: server -> client, "you are now spectating squadmates while waiting".
 * The client enables its A/D (switch) and Space (nudge) edge listeners only while active.
 */
public record WaitingSpectatePayload(boolean active) implements CustomPacketPayload {
    public static final Type<WaitingSpectatePayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath("hd2mission", "waiting_spectate"));
    public static final StreamCodec<ByteBuf, WaitingSpectatePayload> CODEC = StreamCodec.of(
            (buf, message) -> buf.writeBoolean(message.active()),
            buf -> new WaitingSpectatePayload(buf.readBoolean()));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToClient(TYPE, CODEC, WaitingSpectatePayload::handle);
    }
    private static void handle(WaitingSpectatePayload message, IPayloadContext context) {
        context.enqueueWork(() ->
                com.myhd2.hd2mission.client.MissionSpectateClient.onWaitingSpectate(message.active()));
    }
}
