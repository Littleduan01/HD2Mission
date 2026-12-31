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

import java.util.function.Consumer;

/**
 * Server -> client real muzzle/camera flinch impulse when struck by a Terminid or blast.
 */
public record HitFlinchPayload(float pitchDelta, float yawDelta, float shakeStrength) implements CustomPacketPayload {
    public static final Type<HitFlinchPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath("hd2mission", "hit_flinch"));
    public static final StreamCodec<FriendlyByteBuf, HitFlinchPayload> CODEC = StreamCodec.of(
            (b, p) -> {
                b.writeFloat(p.pitchDelta);
                b.writeFloat(p.yawDelta);
                b.writeFloat(p.shakeStrength);
            },
            b -> new HitFlinchPayload(b.readFloat(), b.readFloat(), b.readFloat())
    );

    @Override
    public Type<HitFlinchPayload> type() {
        return TYPE;
    }

    private static volatile Consumer<HitFlinchPayload> handler = ignored -> {};

    @EventBusSubscriber(modid = HD2Mission.MOD_ID, value = Dist.CLIENT)
    public static final class Registration {
        @SubscribeEvent
        public static void setup(FMLClientSetupEvent event) {
            handler = com.myhd2.hd2mission.client.medic.FieldBodyClient::onFlinch;
        }
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToClient(TYPE, CODEC, (p, c) -> c.enqueueWork(() -> handler.accept(p)));
    }
}
