package com.myhd2.hd2mission.network;

import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.core.EvacCountdownState;
import com.myhd2.hd2mission.core.EvacCountdownState.Mode;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.util.function.Consumer;

/**
 * Synchronizes the authoritative extraction countdown across all squad members in the mission,
 * including the optional world-space center of the deployed evacuation beacon's 3D screen.
 */
public record EvacCountdownPayload(ResourceLocation world, EvacCountdownState state,
                                   Vec3 screenCenter) implements CustomPacketPayload {
    private static final int MAX_TICKS = 72_000;
    private static final double MAX_COORD = 30_000_000.0D;
    public static final Type<EvacCountdownPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID, "evac_countdown"));

    static final StreamCodec<FriendlyByteBuf, EvacCountdownPayload> CODEC = StreamCodec.of((buf, value) -> {
        buf.writeResourceLocation(value.world);
        EvacCountdownState s = value.state == null ? EvacCountdownState.HIDDEN : value.state;
        buf.writeByte(s.mode().ordinal());
        buf.writeVarInt(Math.clamp(s.remainingTicks(), 0, MAX_TICKS));
        buf.writeVarInt(Math.clamp(s.totalTicks(), 1, MAX_TICKS));
        buf.writeVarInt(Math.clamp(s.secondaryTicks(), 0, MAX_TICKS));
        buf.writeBoolean(s.paused());
        boolean hasScreen = validCoord(value.screenCenter);
        buf.writeBoolean(hasScreen);
        if (hasScreen) {
            buf.writeDouble(value.screenCenter.x);
            buf.writeDouble(value.screenCenter.y);
            buf.writeDouble(value.screenCenter.z);
        }
    }, buf -> {
        ResourceLocation world = buf.readResourceLocation();
        int rawMode = buf.readUnsignedByte();
        Mode[] modes = Mode.values();
        Mode mode = rawMode < modes.length ? modes[rawMode] : Mode.HIDDEN;
        int remaining = Math.clamp(buf.readVarInt(), 0, MAX_TICKS);
        int total = Math.clamp(buf.readVarInt(), 1, MAX_TICKS);
        int secondary = Math.clamp(buf.readVarInt(), 0, MAX_TICKS);
        boolean paused = buf.readBoolean();
        Vec3 screenCenter = null;
        if (buf.readBoolean()) {
            Vec3 candidate = new Vec3(buf.readDouble(), buf.readDouble(), buf.readDouble());
            if (validCoord(candidate)) screenCenter = candidate;
        }
        return new EvacCountdownPayload(world,
                new EvacCountdownState(mode, remaining, total, secondary, paused), screenCenter);
    });

    private static boolean validCoord(Vec3 pos) {
        return pos != null
                && Double.isFinite(pos.x) && Double.isFinite(pos.y) && Double.isFinite(pos.z)
                && Math.abs(pos.x) <= MAX_COORD && Math.abs(pos.y) <= MAX_COORD && Math.abs(pos.z) <= MAX_COORD;
    }

    public static EvacCountdownPayload hidden(ResourceLocation world) {
        return new EvacCountdownPayload(world, EvacCountdownState.HIDDEN, null);
    }

    @Override
    public Type<EvacCountdownPayload> type() {
        return TYPE;
    }

    private static volatile Consumer<EvacCountdownPayload> client = ignored -> {};

    @EventBusSubscriber(modid = HD2Mission.MOD_ID, value = Dist.CLIENT)
    public static final class Registration {
        @SubscribeEvent
        public static void setup(FMLClientSetupEvent event) {
            client = com.myhd2.hd2mission.client.EvacCountdownClient::accept;
        }
    }

    static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToClient(TYPE, CODEC, (p, c) -> c.enqueueWork(() -> client.accept(p)));
    }
}
