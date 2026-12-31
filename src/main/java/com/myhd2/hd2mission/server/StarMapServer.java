package com.myhd2.hd2mission.server;

import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.HD2MissionConfig;
import com.myhd2.hd2mission.network.StarMapStatePayload;
import com.myhd2.hd2mission.starmap.BoardingCopy;
import com.myhd2.hd2mission.starmap.DeckAnchor;
import com.myhd2.hd2mission.starmap.OrbitState;
import com.myhd2.hd2mission.starmap.StarCatalog;
import com.myhd2.hd2mission.starmap.StarSession;
import com.myhd2.hd2mission.starmap.StarVisit;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.AddReloadListenerEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** One terminal authority on the game thread. No worker, command, or matchmaking dependency. */
@EventBusSubscriber(modid = HD2Mission.MOD_ID)
public final class StarMapServer {
    private static final ResourceLocation CATALOG =
            ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID, "starmap/catalog.json");
    private static final Map<UUID, StarSession> VISITS = new HashMap<>();
    private static final Map<UUID, OrbitTrack> ORBITS = new HashMap<>();
    private static volatile StarCatalog catalog;
    private static long sequence;

    private static final class OrbitTrack {
        OrbitState state;
        boolean hydratedFromProxy;
        boolean localMutated;
        boolean transitActive;

        OrbitTrack(OrbitState state, boolean hydrated) {
            this.state = state;
            this.hydratedFromProxy = hydrated;
            this.transitActive = state.inTransit(System.currentTimeMillis());
        }
    }

    private StarMapServer() {}

    static StarSession departure(ServerPlayer p) {
        StarSession s = VISITS.get(p.getUUID());
        return s != null && deck(p) && s.catalog() == catalog && !s.operating() ? s : null;
    }

    /** Returns all alive online crew members currently sharing this Destroyer world (Host always index 0). */
    static java.util.List<ServerPlayer> deckCrew(ServerPlayer any) {
        if (any == null || !deck(any)) return java.util.List.of();
        StarVisit visit = StarDeckBridge.read(any);
        if (visit == null) return java.util.List.of(any);
        ServerLevel level = any.serverLevel();
        java.util.List<UUID> squadOrder = SocialServer.squadOf(visit.owner());
        var members = new java.util.ArrayList<ServerPlayer>(4);
        for (ServerPlayer candidate : level.players()) {
            if (!candidate.isAlive() || candidate.isSpectator() || candidate.connection == null
                    || !candidate.connection.isAcceptingMessages()) continue;
            StarVisit v = StarDeckBridge.read(candidate);
            if (v != null && v.id().equals(visit.id())) members.add(candidate);
        }
        members.sort((a, b) -> {
            if (a.getUUID().equals(visit.owner())) return -1;
            if (b.getUUID().equals(visit.owner())) return 1;
            int ia = squadOrder.indexOf(a.getUUID());
            int ib = squadOrder.indexOf(b.getUUID());
            if (ia >= 0 && ib >= 0) return Integer.compare(ia, ib);
            if (ia >= 0) return -1;
            if (ib >= 0) return 1;
            return a.getUUID().compareTo(b.getUUID());
        });
        if (members.size() > 4) return java.util.List.copyOf(members.subList(0, 4));
        return java.util.List.copyOf(members);
    }

    /**
     * Authoritative boarding gate: requires an active visit, a selectable mission chosen by the Host,
     * and confirmed orbital arrival for that exact selection revision.
     */
    static boolean canBoard(ServerPlayer p, StarSession session) {
        if (p == null || session == null) return false;
        UUID hostId = session.visit().owner();
        StarSession hostSession = hostId.equals(p.getUUID()) ? session : VISITS.get(hostId);
        if (hostSession == null) return false;
        var selection = hostSession.selection();
        if (selection.planetId().isEmpty() || selection.missionId().isEmpty()) return false;
        if (!hostSession.validSelection()) return false;
        if (selection.operation() != null) {
            ServerPlayer hostPlayer = p.getServer().getPlayerList().getPlayer(hostId);
            if (hostPlayer == null || !hostSession.matchesPublication(StarDeckBridge.profile(hostPlayer, "operations", null)))
                return false;
        }
        OrbitTrack track = ORBITS.get(hostId);
        if (track == null) return false;
        long nowMs = System.currentTimeMillis();
        return track.state.arrivedForSelection(selection, nowMs);
    }

    static OrbitState orbitOf(UUID playerId) {
        OrbitTrack track = ORBITS.get(playerId);
        return track == null ? OrbitState.DEFAULT_EARTH : track.state;
    }

    private static OrbitTrack ensureOrbit(ServerPlayer player) {
        UUID id = player.getUUID();
        long nowMs = System.currentTimeMillis();
        boolean proxyBridge = "1".equals(StarDeckBridge.profile(player, "armory_deck", null));
        String proxyRaw = proxyBridge ? StarDeckBridge.profile(player, "orbit", null) : null;

        OrbitTrack track = ORBITS.get(id);
        if (track == null) {
            OrbitState loaded = null;
            boolean hydrated = !proxyBridge;
            if (proxyRaw != null) {
                loaded = OrbitState.decode(proxyRaw);
                hydrated = true;
            }
            if (loaded == null && !proxyBridge) {
                OrbitWorldData data = OrbitWorldData.get(player.getServer());
                if (data != null) loaded = data.read(id);
            }
            if (loaded == null) loaded = OrbitState.DEFAULT_EARTH;
            loaded = loaded.withoutSessionPermission().reconcile(catalog, nowMs);
            track = new OrbitTrack(loaded, hydrated);
            ORBITS.put(id, track);
            return track;
        }
        // Async HD2Proxy hydration arrives a tick or two after join. Apply once unless player already confirmed.
        if (proxyBridge && !track.hydratedFromProxy && proxyRaw != null) {
            track.hydratedFromProxy = true;
            if (!track.localMutated) {
                OrbitState remote = OrbitState.decode(proxyRaw);
                if (remote != null) {
                    track.state = remote.withoutSessionPermission().reconcile(catalog, nowMs);
                    track.transitActive = track.state.inTransit(nowMs);
                    StarSession session = VISITS.get(id);
                    if (session != null) {
                        send(player, session, new StarSession.Reply(StarSession.SNAPSHOT,
                                StarSession.NONE, StarSession.NONE, ""));
                    }
                }
            }
        }
        return track;
    }

    private static void persistOrbit(ServerPlayer player, OrbitState state) {
        MinecraftServer server = player.getServer();
        OrbitWorldData data = OrbitWorldData.get(server);
        if (data != null) data.write(player.getUUID(), state);
        if ("1".equals(StarDeckBridge.profile(player, "armory_deck", null))) {
            StarDeckBridge.profile(player, "orbit_save", state.encode());
        }
    }

    @SubscribeEvent
    public static void reload(AddReloadListenerEvent event) {
        event.addListener(new SimplePreparableReloadListener<Optional<StarCatalog>>() {
            @Override protected Optional<StarCatalog> prepare(ResourceManager manager, ProfilerFiller profiler) {
                try (var input = manager.open(CATALOG)) {
                    byte[] data = input.readNBytes(StarCatalog.MAX_BYTES + 1);
                    if (data.length > StarCatalog.MAX_BYTES) throw new IOException("catalog too large");
                    return Optional.of(StarCatalog.parse(StandardCharsets.UTF_8.newDecoder()
                            .decode(ByteBuffer.wrap(data)).toString()));
                } catch (IOException | RuntimeException invalid) {
                    HD2Mission.logger().error("[StarMap] Cannot load {}, retaining last valid catalog if present",
                            CATALOG, invalid);
                    return Optional.empty();
                }
            }

            @Override protected void apply(Optional<StarCatalog> candidate, ResourceManager manager, ProfilerFiller profiler) {
                StarCatalog next = candidate.orElse(null);
                if (next == null || next.equals(catalog)) return;
                catalog = next;
                HD2Mission.logger().info("[StarMap] Loaded catalog v{} with {} planets",
                        next.version(), next.planets().size());
            }
        });
    }

    private static boolean deck(ServerPlayer p) {
        var key = p.serverLevel().dimension().location();
        return key.getNamespace().equals("minecraft") && key.getPath().startsWith("hd2deck_r31_");
    }

    private static boolean canOperate(ServerPlayer p, boolean aim) {
        return p.isAlive() && !p.isSpectator() && !p.isPassenger()
                && p.containerMenu == p.inventoryMenu && DeckAnchor.matches(p, aim);
    }

    private static boolean matchesLeader(ServerPlayer player, StarSession session) {
        var leader = VISITS.get(LaunchServer.PARTY.leader(player.getUUID()));
        return leader != null && leader != session && leader.validSelection()
                && session.follows(leader.selection().operation());
    }

    /** Update from the private Destroyer PDC. A changed generation also expires any open consent dialog. */
    private static boolean publishDirectory(ServerPlayer player, StarSession session) {
        if (!session.publish(StarDeckBridge.profile(player,"operations",null))) return false;
        var close = session.interrupt("战区目录已更新，请重新打开星图");
        send(player,session,close == null ? session.available() : close);
        return true;
    }

    /** Re-read the actual sender's world marker even if the dimension name has been reused. */
    public static void handle(ServerPlayer player, StarSession.Request request) {
        BoardingCopy.setLegacy(HD2MissionConfig.legacyBoardingCopy());
        StarSession session = VISITS.get(player.getUUID());
        if (LaunchServer.busy(player.getUUID()) && request.action() != StarSession.SYNC) return;
        long now = player.serverLevel().getGameTime();
        if (session == null || !player.connection.isAcceptingMessages()
                || player.serverLevel().getServer().getPlayerList().getPlayer(player.getUUID()) != player
                || !session.allow(now)) return;
        if (!deck(player) || !session.visit().equals(StarDeckBridge.read(player)) || catalog == null) {
            detach(player);
            return;
        }
        OrbitTrack track = ensureOrbit(player);
        long nowMs = System.currentTimeMillis();
        if (session.catalog() != catalog) {
            track.state = track.state.reconcile(catalog, nowMs);
            send(player, session, session.reload(catalog));
            return;
        }
        boolean isHost = session.visit().isHost(player.getUUID());
        if (!isHost && request.action() != StarSession.SYNC && request.action() != StarSession.CLOSE) {
            send(player, session, new StarSession.Reply(StarSession.REJECTED, request.sessionId(),
                    request.requestId(), "任务由主持人选择"));
            return;
        }
        if (catalog.usesSectors() && request.action() != StarSession.SYNC && request.action() != StarSession.CLOSE) {
            boolean refreshed = publishDirectory(player,session);
            if (refreshed && request.action() != StarSession.OPEN) return;
            if (request.action() == StarSession.OPEN) StarDeckBridge.profile(player,"operations_refresh","1");
            if (!session.directoryReady()) {
                send(player,session,new StarSession.Reply(StarSession.REJECTED,request.sessionId(),
                        request.requestId(),"正在同步战区情报，请稍后重试"));
                return;
            }
        }
        // Prevent a second voyage or screen from fighting over an active orbital transit or warp camera.
        if ((request.action() == StarSession.OPEN || request.action() == StarSession.CONFIRM
                || request.action() == StarSession.CANCEL)
                && track.state.inTransit(nowMs)) {
            send(player, session, new StarSession.Reply(StarSession.REJECTED, request.sessionId(),
                    request.requestId(), BoardingCopy.serverDenyInTransit()));
            return;
        }
        boolean position = switch (request.action()) {
            case StarSession.OPEN -> canOperate(player, true);
            case StarSession.CONFIRM, StarSession.CANCEL, StarSession.DETAIL -> canOperate(player, false);
            default -> false;
        };
        long beforeRevision = session.selection().revision();
        var reply = session.handle(request, now, position);
        if (request.action() == StarSession.DETAIL && reply != null && reply.kind() == StarSession.SNAPSHOT
                && session.previewKey() != null) {
            UUID owner = session.visit().owner();
            StarDeckBridge.profile(player,"operation_map_request",owner + "|" + session.previewKey());
        }
        if (reply != null && reply.kind() == StarSession.ACCEPTED
                && session.selection().revision() != beforeRevision) {
            if (!session.selection().missionId().isEmpty()) {
                beginVoyage(player, session, track, nowMs);
            } else {
                track.state = track.state.withoutSessionPermission();
                track.localMutated = true;
                LaunchServer.resetTeam(player, "任务已取消，请离开喷射舱");
            }
        }
        send(player, session, reply);
        if (reply != null && reply.kind() == StarSession.ACCEPTED
                && session.selection().revision() != beforeRevision && isHost) {
            syncDeckCrew(player);
        }
    }

    private static void beginVoyage(ServerPlayer player, StarSession session, OrbitTrack track, long nowMs) {
        var sel = session.selection();
        OrbitState next = track.state.startVoyage(session.catalog(), sel.planetId(), sel.missionId(),
                sel.revision(), nowMs, HD2MissionConfig.orbitConfig());
        track.state = next;
        track.localMutated = true;
        track.transitActive = next.inTransit(nowMs);
        persistOrbit(player, next);
        String kindName = switch (next.voyageKind()) {
            case OrbitState.NEARBY -> "NEARBY";
            case OrbitState.CRUISE -> "CRUISE";
            case OrbitState.WARP -> "WARP";
            default -> "IDLE";
        };
        HD2Mission.logger().info("[Orbit] VOYAGE kind={} voyage={} player={} from={}:({},{}) to={}:({},{}) durMs={} rev={}",
                kindName, next.voyageId(), player.getUUID(),
                next.fromPlanetId(), String.format(java.util.Locale.ROOT, "%.2f", next.fromLat()),
                String.format(java.util.Locale.ROOT, "%.2f", next.fromLon()),
                next.planetId(), String.format(java.util.Locale.ROOT, "%.2f", next.lat()),
                String.format(java.util.Locale.ROOT, "%.2f", next.lon()),
                Math.max(0L, next.endEpochMs() - next.startEpochMs()), sel.revision());
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        int ticks = event.getServer().getTickCount();
        var players = event.getServer().getPlayerList();
        long nowMs = System.currentTimeMillis();

        // Fast 2-tick cadence for transit arrival & proxy orbit hydration.
        if (ticks % 2 == 0) {
            for (ServerPlayer player : players.getPlayers()) {
                UUID id = player.getUUID();
                StarSession session = VISITS.get(id);
                if (session == null || !deck(player) || !player.connection.isAcceptingMessages()) continue;
                OrbitTrack track = ensureOrbit(player);
                if (track.transitActive && !track.state.inTransit(nowMs)) {
                    track.transitActive = false;
                    track.state = track.state.reconcile(session.catalog(), nowMs);
                    persistOrbit(player, track.state);
                    HD2Mission.logger().info("[Orbit] ARRIVED world={} player={} planet={} mission={} rev={}",
                            session.visit().world(), id, track.state.planetId(),
                            track.state.voyageMissionId().isEmpty() ? "-" : track.state.voyageMissionId(),
                            track.state.selectionRevision());
                    send(player, session, new StarSession.Reply(StarSession.SNAPSHOT,
                            StarSession.NONE, StarSession.NONE, ""));
                    if (session.visit().isHost(id)) {
                        syncDeckCrew(player);
                    }
                }
            }
        }

        if (ticks % 10 != 0) return;
        BoardingCopy.setLegacy(HD2MissionConfig.legacyBoardingCopy());
        // Covers hybrid dimension transitions that skip NeoForge events.
        VISITS.keySet().removeIf(id -> players.getPlayer(id) == null);
        ORBITS.keySet().removeIf(id -> players.getPlayer(id) == null);
        for (ServerPlayer player : players.getPlayers()) {
            if (catalog == null || !deck(player) || !player.connection.isAcceptingMessages()) {
                detach(player);
                continue;
            }
            StarVisit marker = StarDeckBridge.read(player);
            UUID id = player.getUUID();
            StarSession session = VISITS.get(id);
            if (session != null && !session.visit().equals(marker)) {
                detach(player);
                session = null;
            }
            if (marker == null || !marker.unlocked()) continue;
            OrbitTrack track = ensureOrbit(player);
            if (session == null) {
                session = new StarSession(marker, catalog);
                VISITS.put(id, session);
                if (marker.isHost(id)) {
                    if (catalog.usesSectors()) session.publish(StarDeckBridge.profile(player, "operations", null));
                } else {
                    // Guest entering an active Host Destroyer immediately mirrors Host's selection & orbit sky.
                    StarSession hostSes = VISITS.get(marker.owner());
                    OrbitTrack hostOrbit = ORBITS.get(marker.owner());
                    if (hostSes != null) session.mirrorHost(hostSes.selection());
                    if (hostOrbit != null) {
                        track.state = hostOrbit.state;
                        track.transitActive = hostOrbit.transitActive;
                        track.localMutated = true;
                    }
                }
                send(player, session, session.available());
            } else if (session.catalog() != catalog) {
                track.state = track.state.reconcile(catalog, nowMs);
                send(player, session, session.reload(catalog));
            }
            if (marker.isHost(id) && catalog.usesSectors() && !LaunchServer.busy(id)) {
                publishDirectory(player, session);
            } else if (!marker.isHost(id)) {
                // Keep guest selection & orbital sky locked to Host even if Host changed planet/mission.
                StarSession hostSes = VISITS.get(marker.owner());
                OrbitTrack hostOrbit = ORBITS.get(marker.owner());
                if (hostSes != null && (!session.selection().equals(hostSes.selection())
                        || (hostOrbit != null && !track.state.equals(hostOrbit.state)))) {
                    session.mirrorHost(hostSes.selection());
                    if (hostOrbit != null) {
                        track.state = hostOrbit.state;
                        track.transitActive = hostOrbit.transitActive;
                        track.localMutated = true;
                    }
                    send(player, session, new StarSession.Reply(StarSession.SNAPSHOT,
                            StarSession.NONE, StarSession.NONE, ""));
                }
            }
            if (session.operating()) {
                long now = player.serverLevel().getGameTime();
                send(player,session,session.maintain(now,canOperate(player,false)));
                if (session.previewKey() != null)
                    send(player,session,session.publishPreview(StarDeckBridge.profile(player,"operation_map",null),now));
            }
        }
    }

    private static void leaveSquad(ServerPlayer player, StarSession session) {
        if (!session.inSquad()) return;
        var close = session.interrupt("小队已变更，请重新选择任务");
        session.leaveSquad();
        send(player,session,close == null ? session.available() : close);
    }

    static void syncDeckCrew(ServerPlayer host) {
        var source = VISITS.get(host.getUUID());
        var hostOrbit = ORBITS.get(host.getUUID());
        if (source == null) return;
        for (ServerPlayer member : deckCrew(host)) {
            if (member.getUUID().equals(host.getUUID())) continue;
            var session = VISITS.get(member.getUUID());
            if (session == null) continue;
            session.mirrorHost(source.selection());
            OrbitTrack track = ensureOrbit(member);
            if (hostOrbit != null) {
                track.state = hostOrbit.state;
                track.transitActive = hostOrbit.transitActive;
                track.localMutated = true;
            }
            send(member, session, new StarSession.Reply(StarSession.SNAPSHOT,
                    StarSession.NONE, StarSession.NONE, ""));
        }
    }

    static void syncTeam(ServerPlayer leader) {
        syncDeckCrew(leader);
    }

    private static void send(ServerPlayer player, StarSession session, StarSession.Reply reply) {
        if (reply == null) return;
        StarSession.Selection selection = session.selection();
        if (session.logTransition(reply, player.serverLevel().getGameTime())) {
            String action = switch (reply.kind()) {
                case StarSession.AVAILABLE -> "AVAILABLE";
                case StarSession.OPENED -> "OPEN";
                case StarSession.ACCEPTED -> selection.missionId().isEmpty() ? "CANCEL" : "CONFIRM";
                case StarSession.CLOSED -> "CLOSE";
                case StarSession.CLEARED -> "CLEAR";
                default -> throw new IllegalStateException("Unlogged star map action");
            };
            HD2Mission.logger().info("[StarMap] {} world={} visit={} revision={} planet={} mission={}",
                    action, session.visit().world(), session.visit().id(), selection.revision(),
                    selection.planetId().isEmpty() ? "-" : selection.planetId(),
                    selection.missionId().isEmpty() ? "-" : selection.missionId());
        }
        if (!player.connection.isAcceptingMessages()) return;
        long nowMs = System.currentTimeMillis();
        OrbitTrack track = ORBITS.get(player.getUUID());
        OrbitState orbit = track == null ? OrbitState.DEFAULT_EARTH : track.state;
        PacketDistributor.sendToPlayer(player, new StarMapStatePayload(reply.kind(), session.visit().world(),
                session.visit().id(), reply.sessionId(), reply.requestId(), ++sequence, session.catalog(),
                selection.planetId(), selection.missionId(), selection.revision(), selection.startedAt(),
                reply.reason(), nowMs, orbit, session.sectors(),
                selection.operation() == null ? StarSession.NONE : selection.operation().sectorId(),
                selection.operation() == null ? -1 : selection.operation().slot(),
                selection.operation() == null ? "" : selection.operation().template()));
    }

    private static void detach(ServerPlayer player) {
        StarSession session = VISITS.remove(player.getUUID());
        if (session != null) send(player, session, session.cleared());
    }

    @SubscribeEvent
    public static void death(LivingDeathEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        StarSession session = VISITS.get(player.getUUID());
        if (session != null) send(player, session, session.interrupt("操作中止"));
    }

    @SubscribeEvent
    public static void respawn(PlayerEvent.PlayerRespawnEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        StarSession session = VISITS.get(player.getUUID());
        if (session != null && deck(player) && session.visit().equals(StarDeckBridge.read(player))) {
            send(player, session, session.available());
        }
    }

    @SubscribeEvent
    public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            detach(player);
            ORBITS.remove(player.getUUID());
        }
    }

    @SubscribeEvent
    public static void changeDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) detach(player);
    }

    @SubscribeEvent
    public static void unload(LevelEvent.Unload event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        String name = level.dimension().location().getPath();
        if (!name.startsWith("hd2deck_r31_")) return;
        ServerLevel current = level.getServer().getLevel(level.dimension());
        if (current != null && current != level) return;
        for (ServerPlayer player : level.players()) detach(player);
        VISITS.values().removeIf(session -> name.equals(session.visit().world()));
    }

    @SubscribeEvent
    public static void clear(ServerStoppedEvent event) {
        VISITS.clear();
        ORBITS.clear();
        catalog = null;
    }
}
