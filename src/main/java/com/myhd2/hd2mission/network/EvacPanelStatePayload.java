package com.myhd2.hd2mission.network;

import com.myhd2.hd2mission.HD2Mission;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.util.UUID;

/** A nearby viewer receives either the ready screen or one active operator and panel snapshot. */
public record EvacPanelStatePayload(int kind, int sessionId, UUID operator, Vec3 center,
                                    int sequence, int progress, int failureTicks,
                                    int gesture, int gestureTicks) implements CustomPacketPayload {
    public static final int AVAILABLE = 0;
    public static final int ACTIVE = 1;
    public static final int CLOSED = 2;
    public static final UUID NO_OPERATOR = new UUID(0, 0);
    public static final Type<EvacPanelStatePayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID, "evac_panel_state"));
    private static final StreamCodec<ByteBuf, EvacPanelStatePayload> CODEC = StreamCodec.of(
            (buf, value) -> {
                buf.writeByte(value.kind());
                buf.writeInt(value.sessionId());
                buf.writeLong(value.operator().getMostSignificantBits());
                buf.writeLong(value.operator().getLeastSignificantBits());
                buf.writeDouble(value.center().x);
                buf.writeDouble(value.center().y);
                buf.writeDouble(value.center().z);
                buf.writeShort(value.sequence());
                buf.writeByte(value.progress());
                buf.writeByte(value.failureTicks());
                buf.writeByte(value.gesture());
                buf.writeByte(value.gestureTicks());
            }, buf -> new EvacPanelStatePayload(buf.readUnsignedByte(), buf.readInt(),
                    new UUID(buf.readLong(), buf.readLong()), new Vec3(buf.readDouble(), buf.readDouble(), buf.readDouble()),
                    buf.readUnsignedShort(), buf.readUnsignedByte(), buf.readUnsignedByte(),
                    buf.readByte(), buf.readUnsignedByte()));

    @Override public Type<EvacPanelStatePayload> type() { return TYPE; }

    public static void register(RegisterPayloadHandlersEvent event) {
        EvacBeamPayload.register(event);
        EvacCountdownPayload.register(event);
        event.registrar("1").playToClient(TYPE, CODEC, (message, context) ->
                context.enqueueWork(() -> com.myhd2.hd2mission.client.EvacPanelClient.accept(message)));
    }
}
