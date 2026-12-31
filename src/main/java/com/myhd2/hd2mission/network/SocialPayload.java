package com.myhd2.hd2mission.network;

import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.server.SocialServer;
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

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/** Client <-> Server social, friends, squad host, invite & 20-second reconnect offer packets. */
public final class SocialPayload {
    public static final UUID NONE = new UUID(0, 0);

    public static final int OP_OPEN = 0;
    public static final int OP_FRIEND_ADD = 1;
    public static final int OP_FRIEND_ACCEPT = 2;
    public static final int OP_FRIEND_REJECT = 3;
    public static final int OP_FRIEND_REMOVE = 4;
    public static final int OP_INVITE = 5;
    public static final int OP_SQUAD_LEAVE = 6;
    public static final int OP_SQUAD_KICK = 7;
    public static final int OP_OFFER_REPLY = 8;

    public static final int OFFER_DECK_INVITE = 0;
    public static final int OFFER_MISSION_INVITE = 1;
    public static final int OFFER_REJOIN_MISSION = 2;

    private SocialPayload() {}

    public record Action(int op, UUID target, UUID offerId, boolean accept) implements CustomPacketPayload {
        public static final Type<Action> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID, "social_action"));
        public static final StreamCodec<FriendlyByteBuf, Action> CODEC = StreamCodec.of(
                (b, p) -> b.writeByte(p.op).writeUUID(p.target).writeUUID(p.offerId).writeBoolean(p.accept),
                b -> new Action(b.readUnsignedByte(), b.readUUID(), b.readUUID(), b.readBoolean()));

        public Action {
            if (op < OP_OPEN || op > OP_OFFER_REPLY) throw new IllegalArgumentException("social op");
            target = target == null ? NONE : target;
            offerId = offerId == null ? NONE : offerId;
        }

        @Override public Type<Action> type() { return TYPE; }
    }

    public record SquadMember(UUID id, String name, boolean host, String loc) {}
    public record OnlineEntry(UUID id, String name, String loc, int squadSize, int relationFlag) {}
    public record FriendEntry(UUID id, String name, boolean online, String loc, int squadSize, boolean sameSquad) {}
    public record RequestEntry(UUID id, String name) {}

    public record OfferView(UUID id, int kind, UUID fromId, String fromName, String detail, long remainingMs) {
        public static final OfferView EMPTY = new OfferView(NONE, -1, NONE, "", "", 0L);
        public boolean present() { return !NONE.equals(id) && kind >= 0 && remainingMs > 0; }
    }

    public record Snapshot(UUID hostId, List<SquadMember> squad, List<OnlineEntry> online,
                           List<FriendEntry> friends, List<RequestEntry> requests,
                           OfferView offer, String notice) implements CustomPacketPayload {
        public static final Type<Snapshot> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID, "social_snapshot"));
        public static final StreamCodec<FriendlyByteBuf, Snapshot> CODEC = StreamCodec.of(
                (b, s) -> {
                    b.writeUUID(s.hostId);
                    b.writeVarInt(s.squad.size());
                    for (var m : s.squad) {
                        b.writeUUID(m.id).writeUtf(m.name, 24).writeBoolean(m.host).writeUtf(m.loc, 4);
                    }
                    b.writeVarInt(s.online.size());
                    for (var o : s.online) {
                        b.writeUUID(o.id).writeUtf(o.name, 24).writeUtf(o.loc, 4)
                                .writeByte(o.squadSize).writeByte(o.relationFlag);
                    }
                    b.writeVarInt(s.friends.size());
                    for (var f : s.friends) {
                        b.writeUUID(f.id).writeUtf(f.name, 24).writeBoolean(f.online)
                                .writeUtf(f.loc, 4).writeByte(f.squadSize).writeBoolean(f.sameSquad);
                    }
                    b.writeVarInt(s.requests.size());
                    for (var r : s.requests) {
                        b.writeUUID(r.id).writeUtf(r.name, 24);
                    }
                    writeOffer(b, s.offer);
                    b.writeUtf(s.notice, 160);
                },
                b -> {
                    UUID host = b.readUUID();
                    int sn = clampCount(b.readVarInt(), 4);
                    var squad = new ArrayList<SquadMember>(sn);
                    for (int i = 0; i < sn; i++) {
                        squad.add(new SquadMember(b.readUUID(), b.readUtf(24), b.readBoolean(), b.readUtf(4)));
                    }
                    int on = clampCount(b.readVarInt(), 64);
                    var online = new ArrayList<OnlineEntry>(on);
                    for (int i = 0; i < on; i++) {
                        online.add(new OnlineEntry(b.readUUID(), b.readUtf(24), b.readUtf(4),
                                b.readUnsignedByte(), b.readUnsignedByte()));
                    }
                    int fn = clampCount(b.readVarInt(), 64);
                    var friends = new ArrayList<FriendEntry>(fn);
                    for (int i = 0; i < fn; i++) {
                        friends.add(new FriendEntry(b.readUUID(), b.readUtf(24), b.readBoolean(),
                                b.readUtf(4), b.readUnsignedByte(), b.readBoolean()));
                    }
                    int rn = clampCount(b.readVarInt(), 32);
                    var reqs = new ArrayList<RequestEntry>(rn);
                    for (int i = 0; i < rn; i++) {
                        reqs.add(new RequestEntry(b.readUUID(), b.readUtf(24)));
                    }
                    return new Snapshot(host, List.copyOf(squad), List.copyOf(online),
                            List.copyOf(friends), List.copyOf(reqs), readOffer(b), b.readUtf(160));
                });

        @Override public Type<Snapshot> type() { return TYPE; }
    }

    public record HudSync(UUID hostId, List<UUID> squadIds, int pendingRequests, OfferView offer)
            implements CustomPacketPayload {
        public static final Type<HudSync> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID, "social_hud"));
        public static final StreamCodec<FriendlyByteBuf, HudSync> CODEC = StreamCodec.of(
                (b, h) -> {
                    b.writeUUID(h.hostId);
                    b.writeByte(h.squadIds.size());
                    for (UUID id : h.squadIds) b.writeUUID(id);
                    b.writeVarInt(h.pendingRequests);
                    writeOffer(b, h.offer);
                },
                b -> {
                    UUID host = b.readUUID();
                    int n = clampCount(b.readUnsignedByte(), 4);
                    var ids = new ArrayList<UUID>(n);
                    for (int i = 0; i < n; i++) ids.add(b.readUUID());
                    return new HudSync(host, List.copyOf(ids), Math.max(0, b.readVarInt()), readOffer(b));
                });

        @Override public Type<HudSync> type() { return TYPE; }
    }

    private static int clampCount(int n, int max) {
        if (n < 0 || n > max) throw new IllegalArgumentException("social list overflow: " + n);
        return n;
    }

    private static void writeOffer(FriendlyByteBuf b, OfferView o) {
        OfferView v = o == null ? OfferView.EMPTY : o;
        b.writeBoolean(v.present());
        if (v.present()) {
            b.writeUUID(v.id).writeByte(v.kind).writeUUID(v.fromId)
                    .writeUtf(v.fromName, 24).writeUtf(v.detail, 64).writeVarLong(v.remainingMs);
        }
    }

    private static OfferView readOffer(FriendlyByteBuf b) {
        if (!b.readBoolean()) return OfferView.EMPTY;
        return new OfferView(b.readUUID(), b.readUnsignedByte(), b.readUUID(),
                b.readUtf(24), b.readUtf(64), Math.max(0L, b.readVarLong()));
    }

    private static volatile Consumer<Snapshot> snapshotSink = ignored -> {};
    private static volatile Consumer<HudSync> hudSink = ignored -> {};

    @EventBusSubscriber(modid = HD2Mission.MOD_ID, value = Dist.CLIENT)
    public static final class ClientRegistration {
        @SubscribeEvent
        public static void setup(FMLClientSetupEvent event) {
            snapshotSink = com.myhd2.hd2mission.client.social.SocialClient::onSnapshot;
            hudSink = com.myhd2.hd2mission.client.social.SocialClient::onHudSync;
        }
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        var reg = event.registrar("1");
        reg.playToServer(Action.TYPE, Action.CODEC, (msg, ctx) ->
                ctx.enqueueWork(() -> {
                    if (ctx.player() instanceof ServerPlayer sender) SocialServer.handle(sender, msg);
                }));
        reg.playToClient(Snapshot.TYPE, Snapshot.CODEC, (msg, ctx) ->
                ctx.enqueueWork(() -> snapshotSink.accept(msg)));
        reg.playToClient(HudSync.TYPE, HudSync.CODEC, (msg, ctx) ->
                ctx.enqueueWork(() -> hudSink.accept(msg)));
    }
}
