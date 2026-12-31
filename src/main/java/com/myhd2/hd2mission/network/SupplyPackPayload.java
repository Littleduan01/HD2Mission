package com.myhd2.hd2mission.network;

import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.core.SupplyPack;
import com.myhd2.hd2mission.server.SupplyPackServer;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.util.UUID;
import java.util.function.Consumer;

/** The client can request a draw, never choose its recipient, quantity or completion tick. */
public record SupplyPackPayload(UUID ticket) implements CustomPacketPayload {
    private static final Type<SupplyPackPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID, "pack_use"));
    static final StreamCodec<FriendlyByteBuf, SupplyPackPayload> CODEC = StreamCodec.of(
            (b, p) -> b.writeUUID(p.ticket), b -> new SupplyPackPayload(b.readUUID()));
    public Type<SupplyPackPayload> type() { return TYPE; }

    public record State(ResourceLocation world, UUID owner, UUID ticket, int boxes, int elapsed) implements CustomPacketPayload {
        public State {
            if (boxes < -1 || boxes > SupplyPack.CAPACITY || elapsed < -1 || elapsed > SupplyPack.DRAW_TICKS
                    || (boxes <= 0 && elapsed != -1)) throw new IllegalArgumentException("Invalid supply pack");
        }
        private static final Type<State> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID, "pack_state"));
        static final StreamCodec<FriendlyByteBuf, State> CODEC = StreamCodec.of((b, p) -> {
            b.writeResourceLocation(p.world); b.writeUUID(p.owner); b.writeUUID(p.ticket);
            b.writeByte(p.boxes); b.writeByte(p.elapsed);
        }, b -> new State(b.readResourceLocation(), b.readUUID(), b.readUUID(), b.readByte(), b.readByte()));
        public Type<State> type() { return TYPE; }
    }

    private static volatile Consumer<State> client = ignored -> {};
    @EventBusSubscriber(modid = HD2Mission.MOD_ID, value = Dist.CLIENT)
    public static final class Registration {
        @SubscribeEvent public static void setup(FMLClientSetupEvent event) {
            client = com.myhd2.hd2mission.client.SupplyPackClient::accept;
        }
    }
    public static void register(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("1");
        registrar.playToServer(TYPE, CODEC, (p, c) -> c.enqueueWork(() -> {
            if (c.player() instanceof ServerPlayer player) SupplyPackServer.request(player, p.ticket);
        }));
        registrar.playToClient(State.TYPE, State.CODEC, (p, c) -> c.enqueueWork(() -> client.accept(p)));
    }
}
