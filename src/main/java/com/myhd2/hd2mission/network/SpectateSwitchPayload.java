package com.myhd2.hd2mission.network;

import com.myhd2.hd2mission.server.MissionLifeServer;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/**  #5: A/D while waiting — step the spectated teammate by direction (-1/+1). */
public record SpectateSwitchPayload(int direction) implements CustomPacketPayload {
    public static final Type<SpectateSwitchPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath("hd2mission", "spectate_switch"));
    public static final StreamCodec<ByteBuf, SpectateSwitchPayload> CODEC = StreamCodec.of(
            (buf, message) -> buf.writeByte(message.direction() < 0 ? 0 : 1),
            buf -> new SpectateSwitchPayload(buf.readUnsignedByte() == 0 ? -1 : 1));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToServer(TYPE, CODEC, SpectateSwitchPayload::handle);
    }
    private static void handle(SpectateSwitchPayload message, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player() instanceof ServerPlayer player)
                MissionLifeServer.spectateSwitch(player, message.direction());
        });
    }
}
