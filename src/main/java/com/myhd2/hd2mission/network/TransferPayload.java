package com.myhd2.hd2mission.network;

import com.myhd2.hd2mission.HD2Mission;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.UUID;
import java.util.function.Consumer;

/** Client presentation only. These messages never change mission state or player movement. */
public record TransferPayload(ResourceLocation world, UUID mission, boolean returning)
        implements CustomPacketPayload {
    static final Type<TransferPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID, "transfer_view"));
    static final StreamCodec<FriendlyByteBuf,TransferPayload> CODEC = StreamCodec.of(
            (buf,p) -> {buf.writeResourceLocation(p.world); buf.writeUUID(p.mission); buf.writeBoolean(p.returning);},
            b -> new TransferPayload(b.readResourceLocation(), b.readUUID(), b.readBoolean()));
    static volatile Consumer<TransferPayload> client = ignored -> {};
    @Override public Type<TransferPayload> type() { return TYPE; }

    public static void send(ServerPlayer p, UUID mission, boolean returning) {
        if (p.connection == null || !p.connection.isAcceptingMessages()) return;
        try {
            PacketDistributor.sendToPlayer(p, new TransferPayload(p.level().dimension().location(), mission, returning));
        } catch (RuntimeException ex) {
            HD2Mission.logger().warn("[Transfer] optional visual handoff unavailable for {}",mission,ex);
        }
    }
}
