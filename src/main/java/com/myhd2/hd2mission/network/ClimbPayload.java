package com.myhd2.hd2mission.network;

import com.myhd2.hd2mission.server.FieldMedic;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.util.UUID;

/** Client intent to start climbing a ledge directly ahead (>1.0 to <=2.5 blocks). */
public record ClimbPayload(UUID attempt, long epoch, int life, long sequence) implements CustomPacketPayload {
    public static final Type<ClimbPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath("hd2mission", "climb_request"));
    public static final StreamCodec<FriendlyByteBuf, ClimbPayload> CODEC = StreamCodec.of(
            (b, p) -> {
                b.writeUUID(p.attempt);
                b.writeLong(p.epoch);
                b.writeInt(p.life);
                b.writeLong(p.sequence);
            },
            b -> new ClimbPayload(b.readUUID(), b.readLong(), b.readInt(), b.readLong())
    );

    @Override
    public Type<ClimbPayload> type() {
        return TYPE;
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToServer(TYPE, CODEC, (p, c) -> c.enqueueWork(() -> {
            if (c.player() instanceof ServerPlayer sender && p.sequence > 0) {
                FieldMedic.climb(sender, p);
            }
        }));
    }
}
