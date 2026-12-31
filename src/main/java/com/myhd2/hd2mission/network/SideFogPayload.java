package com.myhd2.hd2mission.network;

import com.myhd2.hd2mission.HD2Mission;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.util.function.Consumer;

/** Optional, one-way local weather visuals. There is no client-written mission or gameplay state. */
@EventBusSubscriber(modid = HD2Mission.MOD_ID)
public record SideFogPayload(ResourceLocation world, BlockPos origin, int kind) implements CustomPacketPayload {
    public static final int CLEAR = 0, SPORES = 1, ASH = 2, STEAM = 3;
    public static final Type<SideFogPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("hd2mission", "side_fog"));
    public static final StreamCodec<FriendlyByteBuf, SideFogPayload> CODEC = StreamCodec.of(
            (b, p) -> {
                b.writeUtf(p.world.toString(), 96);
                b.writeBlockPos(p.origin);
                b.writeByte(p.kind);
            }, b -> new SideFogPayload(ResourceLocation.parse(b.readUtf(96)), b.readBlockPos(), b.readUnsignedByte()));

    public SideFogPayload {
        if (kind < CLEAR || kind > STEAM) throw new IllegalArgumentException("Unknown field atmosphere");
        origin = origin.immutable();
    }
    @Override public Type<SideFogPayload> type() { return TYPE; }

    private static volatile Consumer<SideFogPayload> receiver = ignored -> {};
    public static void receive(Consumer<SideFogPayload> client) { receiver = client; }

    @SubscribeEvent
    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").optional().playToClient(TYPE, CODEC, (p, c) -> c.enqueueWork(() -> receiver.accept(p)));
    }
}
