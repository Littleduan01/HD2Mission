package com.myhd2.hd2mission.network;

import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.server.StarMapServer;
import com.myhd2.hd2mission.starmap.StarCatalog;
import com.myhd2.hd2mission.starmap.StarSession;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.util.UUID;

/** Bounded intent. The server derives player, world, aim and content reference locally. */
public record StarMapInputPayload(int action, UUID visitId, UUID sessionId, int version,
                                  String planetId, String missionId, UUID requestId,
                                  UUID sectorId, long sectorRevision, int slot, boolean switchConfirmed) implements CustomPacketPayload {
    public static final int OPEN = StarSession.OPEN, CONFIRM = StarSession.CONFIRM,
            CLOSE = StarSession.CLOSE, SYNC = StarSession.SYNC, CANCEL = StarSession.CANCEL,
            DETAIL = StarSession.DETAIL;
    public static final UUID NONE = StarSession.NONE;
    public static final Type<StarMapInputPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID, "starmap_input"));
    public StarMapInputPayload(int action, UUID visitId, UUID sessionId, int version,
                               String planetId, String missionId, UUID requestId) {
        this(action, visitId, sessionId, version, planetId, missionId, requestId, NONE, 0, -1, false);
    }

    private boolean extended() {
        return action == DETAIL || !NONE.equals(sectorId) || sectorRevision != 0 || slot != -1 || switchConfirmed;
    }

    private void validate() {
        if (action < 0 || action > DETAIL || (extended() &&
                ((action != DETAIL && action != CONFIRM) || sectorId == null || NONE.equals(sectorId)
                        || sectorRevision <= 0 || (action == DETAIL ? slot != -1 || switchConfirmed : slot < 0 || slot > 2))))
            throw new IllegalArgumentException("invalid mission intent");
    }

    public static final StreamCodec<FriendlyByteBuf, StarMapInputPayload> CODEC = StreamCodec.of(
            (buf, value) -> {
                value.validate();
                boolean extended = value.extended();
                buf.writeByte(value.action | (extended ? 0x80 : 0));
                buf.writeUUID(value.visitId);
                buf.writeUUID(value.sessionId);
                buf.writeInt(value.version);
                buf.writeUtf(value.planetId, StarCatalog.MAX_ID);
                buf.writeUtf(value.missionId, StarCatalog.MAX_ID);
                buf.writeUUID(value.requestId);
                if (extended) {
                    buf.writeByte(2).writeUUID(value.sectorId).writeLong(value.sectorRevision);
                    buf.writeByte(value.slot).writeBoolean(value.switchConfirmed);
                }
            },
            buf -> {
                int flags = buf.readUnsignedByte();
                int action = flags & 0x7f;
                UUID visit = buf.readUUID(), session = buf.readUUID();
                int version = buf.readInt();
                String planet = buf.readUtf(StarCatalog.MAX_ID), mission = buf.readUtf(StarCatalog.MAX_ID);
                UUID request = buf.readUUID();
                StarMapInputPayload value;
                if ((flags & 0x80) != 0) {
                    if (buf.readUnsignedByte() != 2) throw new IllegalArgumentException("mission intent version");
                    UUID sector = buf.readUUID();
                    long revision = buf.readLong();
                    int slot = buf.readByte(), confirmation = buf.readUnsignedByte();
                    if (confirmation > 1 || NONE.equals(sector)) throw new IllegalArgumentException("mission intent fields");
                    value = new StarMapInputPayload(action,visit,session,version,planet,mission,request,
                            sector,revision,slot,confirmation == 1);
                } else value = new StarMapInputPayload(action,visit,session,version,planet,mission,request);
                value.validate();
                return value;
            });

    @Override public Type<StarMapInputPayload> type() { return TYPE; }

    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToServer(TYPE, CODEC, (message, context) -> {
            if (message.action > DETAIL || NONE.equals(message.requestId)) return;
            context.enqueueWork(() -> {
                if (context.player() instanceof ServerPlayer player) {
                    StarMapServer.handle(player, new StarSession.Request(message.action, message.visitId,
                            message.sessionId, message.version, message.planetId, message.missionId, message.requestId,
                            message.sectorId, message.sectorRevision, message.slot, message.switchConfirmed));
                }
            });
        });
    }
}
