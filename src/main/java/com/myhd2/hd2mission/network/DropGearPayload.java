package com.myhd2.hd2mission.network;

import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.server.EquipmentPodPayload;
import com.myhd2.hd2mission.server.SupplyPackServer;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Client intent to drop a carried backpack or support weapon from the Hold-X radial wheel.
 * Server re-validates ownership, liveness, rate limit, and inventory authoritatively.
 */
@EventBusSubscriber(modid = HD2Mission.MOD_ID)
public record DropGearPayload(byte slot) implements CustomPacketPayload {
    public static final byte SLOT_BACKPACK = 0;
    public static final byte SLOT_SUPPORT_WEAPON = 1;
    private static final long COOLDOWN_TICKS = 6L;

    private static final Map<UUID, Long> LAST_DROP = new HashMap<>();

    private static final Type<DropGearPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID, "drop_gear"));
    static final StreamCodec<FriendlyByteBuf, DropGearPayload> CODEC = StreamCodec.of(
            (buf, payload) -> buf.writeByte(payload.slot),
            buf -> new DropGearPayload(buf.readByte()));

    @Override
    public Type<DropGearPayload> type() {
        return TYPE;
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToServer(TYPE, CODEC, (payload, ctx) -> {
            if (payload.slot != SLOT_BACKPACK && payload.slot != SLOT_SUPPORT_WEAPON) return;
            ctx.enqueueWork(() -> {
                if (!(ctx.player() instanceof ServerPlayer player)) return;
                long now = player.level().getGameTime();
                Long previous = LAST_DROP.get(player.getUUID());
                if (previous != null && now - previous < COOLDOWN_TICKS) return;
                LAST_DROP.put(player.getUUID(), now);
                if (payload.slot == SLOT_BACKPACK) {
                    SupplyPackServer.dropCarriedPack(player);
                } else {
                    EquipmentPodPayload.dropCarriedSupportWeapon(player);
                }
            });
        });
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        LAST_DROP.remove(event.getEntity().getUUID());
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        LAST_DROP.clear();
    }
}
