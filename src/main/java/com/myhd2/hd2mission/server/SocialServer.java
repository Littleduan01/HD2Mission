package com.myhd2.hd2mission.server;

import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.network.SocialPayload;
import com.myhd2.hd2mission.network.SocialPayload.*;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Server-thread bridge between HD2Mission clients and HD2Game's SocialBridge PDC keys.
 * Holds only UUIDs and compact strings (never ServerPlayer/ServerLevel references).
 */
@EventBusSubscriber(modid = HD2Mission.MOD_ID)
public final class SocialServer {
    private static final Map<UUID, UUID> SQUAD_HOST = new HashMap<>();
    private static final Map<UUID, List<UUID>> SQUAD_MEMBERS = new HashMap<>();
    private static final Map<UUID, String> LAST_HUD_DIGEST = new HashMap<>();
    private static final Map<UUID, Long> LAST_ACTION_MS = new HashMap<>();
    private static long nonceSeq;

    private SocialServer() {}

    public static UUID hostOf(UUID playerId) {
        if (playerId == null) return SocialPayload.NONE;
        return SQUAD_HOST.getOrDefault(playerId, playerId);
    }

    public static List<UUID> squadOf(UUID playerId) {
        if (playerId == null) return List.of();
        List<UUID> list = SQUAD_MEMBERS.get(playerId);
        return list == null || list.isEmpty() ? List.of(playerId) : list;
    }

    public static boolean isHost(UUID playerId) {
        return playerId != null && playerId.equals(hostOf(playerId));
    }

    public static void handle(ServerPlayer player, Action action) {
        if (player == null || player.connection == null || !player.connection.isAcceptingMessages()) return;
        UUID id = player.getUUID();
        long nowMs = System.currentTimeMillis();
        // Lightweight anti-flood throttle (exempt OFFER_REPLY so Y/N always feels instant).
        if (action.op() != SocialPayload.OP_OFFER_REPLY) {
            long prev = LAST_ACTION_MS.getOrDefault(id, 0L);
            if (nowMs - prev < 150L) return;
        }
        LAST_ACTION_MS.put(id, nowMs);

        String nonce = Long.toHexString(++nonceSeq);
        String wire = switch (action.op()) {
            case SocialPayload.OP_OPEN -> nonce + "|OPEN";
            case SocialPayload.OP_FRIEND_ADD -> nonce + "|FRIEND_ADD|" + action.target();
            case SocialPayload.OP_FRIEND_ACCEPT -> nonce + "|FRIEND_ACCEPT|" + action.target();
            case SocialPayload.OP_FRIEND_REJECT -> nonce + "|FRIEND_REJECT|" + action.target();
            case SocialPayload.OP_FRIEND_REMOVE -> nonce + "|FRIEND_REMOVE|" + action.target();
            case SocialPayload.OP_INVITE -> nonce + "|INVITE|" + action.target();
            case SocialPayload.OP_SQUAD_LEAVE -> nonce + "|SQUAD_LEAVE";
            case SocialPayload.OP_SQUAD_KICK -> nonce + "|SQUAD_KICK|" + action.target();
            case SocialPayload.OP_OFFER_REPLY ->
                    nonce + "|OFFER_REPLY|" + action.offerId() + "|" + (action.accept() ? "true" : "false");
            default -> null;
        };
        if (wire != null) {
            StarDeckBridge.profile(player, "social_req", wire);
        }
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        int ticks = event.getServer().getTickCount();
        if (ticks % 2 != 0) return;
        boolean periodicOfferSync = (ticks % 40 == 0);
        for (ServerPlayer player : event.getServer().getPlayerList().getPlayers()) {
            if (player.connection == null || !player.connection.isAcceptingMessages()) continue;
            UUID id = player.getUUID();

            // 1. Deliver full social screen response if HD2Game.SocialBridge completed a request.
            String resp = StarDeckBridge.profile(player, "social_resp", null);
            if (resp != null && !resp.isEmpty()) {
                StarDeckBridge.removeProfile(player, "social_resp");
                Snapshot snap = parseSnapshot(id, resp);
                if (snap != null) {
                    updateSquadCache(id, snap.hostId(), snap.squad().stream().map(SquadMember::id).toList());
                    PacketDistributor.sendToPlayer(player, snap);
                }
            }

            // 2. Sync lightweight HUD state (squad host/roster, pending friend request count, active 20s offer).
            String sqRaw = StarDeckBridge.profile(player, "social_squad", null);
            String offerRaw = StarDeckBridge.profile(player, "social_offer", null);
            String countRaw = StarDeckBridge.profile(player, "social_req_count", null);

            UUID host = id;
            List<UUID> members = List.of(id);
            if (sqRaw != null && !sqRaw.isEmpty()) {
                int bar = sqRaw.indexOf('|');
                if (bar > 0) {
                    UUID parsedHost = parseUuid(sqRaw.substring(0, bar));
                    if (parsedHost != null) host = parsedHost;
                    String rest = sqRaw.substring(bar + 1);
                    if (!rest.isEmpty()) {
                        var list = new ArrayList<UUID>(4);
                        for (String item : rest.split(",")) {
                            int colon = item.indexOf(':');
                            UUID m = parseUuid(colon > 0 ? item.substring(0, colon) : item);
                            if (m != null && !list.contains(m) && list.size() < 4) list.add(m);
                        }
                        if (!list.isEmpty()) members = List.copyOf(list);
                    }
                }
            }
            updateSquadCache(id, host, members);

            int reqCount = parseInt(countRaw, 0);
            OfferView offer = parseOffer(offerRaw);
            String offerKey = offer.present() ? (offer.id() + ":" + offer.kind() + ":" + (offer.remainingMs() / 1000)) : "";
            String digest = host + "|" + members + "|" + reqCount + "|" + (offer.present() ? offer.id() : "");
            String prev = LAST_HUD_DIGEST.get(id);
            if (!Objects.equals(prev, digest) || (periodicOfferSync && offer.present())) {
                LAST_HUD_DIGEST.put(id, digest);
                PacketDistributor.sendToPlayer(player, new HudSync(host, members, reqCount, offer));
            }
        }
    }

    private static void updateSquadCache(UUID player, UUID host, List<UUID> members) {
        if (host != null && !SocialPayload.NONE.equals(host)) {
            SQUAD_HOST.put(player, host);
        }
        if (members != null && !members.isEmpty()) {
            SQUAD_MEMBERS.put(player, List.copyOf(members));
        }
    }

    private static Snapshot parseSnapshot(UUID self, String encoded) {
        String[] lines = encoded.split("\n", -1);
        if (lines.length < 8) return null;
        UUID host = parseUuid(lines[1]);
        if (host == null) host = self;

        var squad = new ArrayList<SquadMember>(4);
        if (!lines[2].isEmpty()) {
            for (String item : lines[2].split(";")) {
                String[] f = item.split(":", -1);
                if (f.length < 4 || squad.size() >= 4) continue;
                UUID id = parseUuid(f[0]);
                if (id != null) squad.add(new SquadMember(id, trim(f[1], 24), "1".equals(f[2]), trim(f[3], 4)));
            }
        }

        var online = new ArrayList<OnlineEntry>();
        if (!lines[3].isEmpty()) {
            for (String item : lines[3].split(";")) {
                String[] f = item.split(":", -1);
                if (f.length < 5 || online.size() >= 64) continue;
                UUID id = parseUuid(f[0]);
                if (id != null) online.add(new OnlineEntry(id, trim(f[1], 24), trim(f[2], 4),
                        Math.clamp(parseInt(f[3], 1), 0, 4), Math.clamp(parseInt(f[4], 0), 0, 3)));
            }
        }

        var friends = new ArrayList<FriendEntry>();
        if (!lines[4].isEmpty()) {
            for (String item : lines[4].split(";")) {
                String[] f = item.split(":", -1);
                if (f.length < 6 || friends.size() >= 64) continue;
                UUID id = parseUuid(f[0]);
                if (id != null) friends.add(new FriendEntry(id, trim(f[1], 24), "1".equals(f[2]),
                        trim(f[3], 4), Math.clamp(parseInt(f[4], 0), 0, 4), "1".equals(f[5])));
            }
        }

        var requests = new ArrayList<RequestEntry>();
        if (!lines[5].isEmpty()) {
            for (String item : lines[5].split(";")) {
                String[] f = item.split(":", -1);
                if (f.length < 2 || requests.size() >= 32) continue;
                UUID id = parseUuid(f[0]);
                if (id != null) requests.add(new RequestEntry(id, trim(f[1], 24)));
            }
        }

        OfferView offer = parseOffer(lines[6]);
        String notice = trim(lines[7], 160);
        return new Snapshot(host, List.copyOf(squad), List.copyOf(online),
                List.copyOf(friends), List.copyOf(requests), offer, notice);
    }

    private static OfferView parseOffer(String raw) {
        if (raw == null || raw.isEmpty()) return OfferView.EMPTY;
        String[] f = raw.split("[|]", -1);
        if (f.length < 6) return OfferView.EMPTY;
        UUID id = parseUuid(f[0]);
        int kind = parseInt(f[1], -1);
        UUID from = parseUuid(f[2]);
        long remaining = parseLong(f[5], 0L);
        if (id == null || kind < 0 || kind > 2 || from == null || remaining <= 0L) return OfferView.EMPTY;
        return new OfferView(id, kind, from, trim(f[3], 24), trim(f[4], 64), Math.min(remaining, 30_000L));
    }

    private static UUID parseUuid(String s) {
        if (s == null || s.length() != 36) return null;
        try { return UUID.fromString(s); }
        catch (IllegalArgumentException ignored) { return null; }
    }

    private static int parseInt(String s, int fallback) {
        if (s == null || s.isEmpty()) return fallback;
        try { return Integer.parseInt(s.trim()); }
        catch (NumberFormatException ignored) { return fallback; }
    }

    private static long parseLong(String s, long fallback) {
        if (s == null || s.isEmpty()) return fallback;
        try { return Long.parseLong(s.trim()); }
        catch (NumberFormatException ignored) { return fallback; }
    }

    private static String trim(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max);
    }

    @SubscribeEvent
    public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        UUID id = event.getEntity().getUUID();
        SQUAD_HOST.remove(id);
        SQUAD_MEMBERS.remove(id);
        LAST_HUD_DIGEST.remove(id);
        LAST_ACTION_MS.remove(id);
    }

    @SubscribeEvent
    public static void stopping(ServerStoppingEvent event) {
        SQUAD_HOST.clear();
        SQUAD_MEMBERS.clear();
        LAST_HUD_DIGEST.clear();
        LAST_ACTION_MS.clear();
    }
}
