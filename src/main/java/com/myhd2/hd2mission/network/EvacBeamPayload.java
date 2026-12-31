package com.myhd2.hd2mission.network;

import com.myhd2.hd2mission.HD2Mission;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.util.function.Consumer;

/** A visual waypoint only. No interaction entitlement or panel sequence travels at range. */
public record EvacBeamPayload(ResourceLocation world, BlockPos pad, boolean visible) implements CustomPacketPayload {
    private static final Type<EvacBeamPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID, "evac_beam"));
    private static final StreamCodec<FriendlyByteBuf, EvacBeamPayload> CODEC = StreamCodec.of((buf, value) -> {
        buf.writeResourceLocation(value.world);
        buf.writeBlockPos(value.pad);
        buf.writeBoolean(value.visible);
    }, buf -> new EvacBeamPayload(buf.readResourceLocation(), buf.readBlockPos(), buf.readBoolean()));

    @Override public Type<EvacBeamPayload> type() { return TYPE; }

    private static volatile Consumer<EvacBeamPayload> client = ignored -> {};

    @EventBusSubscriber(modid = HD2Mission.MOD_ID, value = Dist.CLIENT)
    public static final class Registration {
        @SubscribeEvent public static void setup(FMLClientSetupEvent event) {
            client = com.myhd2.hd2mission.client.EvacBeamClient::accept;
        }
    }

    static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToClient(TYPE, CODEC, (p, c) -> c.enqueueWork(() -> client.accept(p)));
    }
}
