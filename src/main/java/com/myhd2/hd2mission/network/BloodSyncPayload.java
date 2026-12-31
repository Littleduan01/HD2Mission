package com.myhd2.hd2mission.network;

import com.myhd2.hd2mission.HD2Mission;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.util.UUID;
import java.util.function.Consumer;

/** Syncs a player's green-yellow Terminid blood stain tier (0..3) to owner and tracking viewers. */
public record BloodSyncPayload(UUID player, int level) implements CustomPacketPayload {
    public static final Type<BloodSyncPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath("hd2mission", "blood_sync"));
    public static final StreamCodec<FriendlyByteBuf, BloodSyncPayload> CODEC = StreamCodec.of(
            (b, p) -> {
                b.writeUUID(p.player);
                b.writeByte(p.level);
            },
            b -> new BloodSyncPayload(b.readUUID(), b.readUnsignedByte())
    );

    @Override
    public Type<BloodSyncPayload> type() {
        return TYPE;
    }

    private static volatile Consumer<BloodSyncPayload> handler = ignored -> {};

    @EventBusSubscriber(modid = HD2Mission.MOD_ID, value = Dist.CLIENT)
    public static final class Registration {
        @SubscribeEvent
        public static void setup(FMLClientSetupEvent event) {
            handler = com.myhd2.hd2mission.client.medic.FieldBodyClient::onBloodSync;
        }
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToClient(TYPE, CODEC, (p, c) -> c.enqueueWork(() -> handler.accept(p)));
    }
}
