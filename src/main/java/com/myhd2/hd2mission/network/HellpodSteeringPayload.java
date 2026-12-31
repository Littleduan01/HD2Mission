package com.myhd2.hd2mission.network;

import com.myhd2.hd2mission.server.HellpodService;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** Small, bounded client intent. Server resolves occupant/pod/validity itself. */
public record HellpodSteeringPayload(int mask, float yaw) implements CustomPacketPayload {
    public static final Type<HellpodSteeringPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath("hd2mission", "hellpod_steer"));
    public static final StreamCodec<ByteBuf, HellpodSteeringPayload> CODEC = StreamCodec.of(
            (buf, message) -> { buf.writeByte(message.mask()); buf.writeFloat(message.yaw()); },
            buf -> new HellpodSteeringPayload(buf.readUnsignedByte(), buf.readFloat()));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToServer(TYPE, CODEC, HellpodSteeringPayload::handle);
    }
    private static void handle(HellpodSteeringPayload message, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player() instanceof ServerPlayer player)
                HellpodService.steer(player, message.mask(), message.yaw());
        });
    }
}
