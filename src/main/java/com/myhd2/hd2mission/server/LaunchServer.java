package com.myhd2.hd2mission.server;

import com.myhd2.hd2core.mission.MissionWorldLayout;
import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.armory.Outfit;
import com.myhd2.hd2mission.launch.Bays;
import com.myhd2.hd2mission.launch.DeckParty;
import com.myhd2.hd2mission.launch.Equipment;
import com.myhd2.hd2mission.launch.LaunchManifest;
import com.myhd2.hd2mission.network.LaunchPayload;
import com.myhd2.hd2mission.network.LaunchPayload.Crew;
import com.myhd2.hd2mission.network.LaunchPayload.DeckSync;
import com.myhd2.hd2mission.network.LaunchPayload.DropInput;
import com.myhd2.hd2mission.network.LaunchPayload.DropSync;
import com.myhd2.hd2mission.network.LaunchPayload.State;
import com.myhd2.hd2mission.starmap.BoardingCopy;
import com.myhd2.hd2mission.starmap.StarSession;
import com.myhd2.hd2mission.starmap.StarVisit;
import com.myhd2.hd2weapons.stratagem.StratagemRegistry;
import com.myhd2.hd2weapons.stratagem.StratagemRuntime;
import com.myhd2.hd2weapons.stratagem.StratagemService;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.*;

import static com.myhd2.hd2mission.server.StarDeckBridge.Field.*;
import com.myhd2.hd2protocol.OperationBinding;

/**
 * Shared Destroyer boarding room, 30s Host countdown, forced bay assignment,
 * multi-player drop zone cursor & recommendation sync, any-order loadout ready,
 * and multi-bay dispatch.
 */
@EventBusSubscriber(modid = HD2Mission.MOD_ID)
public final class LaunchServer {
    public static final long HOST_COUNTDOWN_MS = 30_000L;
    private static final long BOARD_ANIM_MS = 5_000L;

    private static final Map<UUID, Seat> ACTIVE = new HashMap<>();
    private static final Map<UUID, DeckRoom> ROOMS = new HashMap<>();
    static final DeckParty PARTY = new DeckParty();

    private record Seat(UUID playerId, StarVisit visit, ResourceKey<Level> world, StarSession.Selection selection,
                        int bay, UUID token, Vec3 anchor, long sinceTick, long enteredMs, boolean forced,
                        boolean dispatched) {
        Seat launch(long nowTick, UUID mission) {
            return new Seat(playerId, visit, world, selection, bay, mission, anchor, nowTick, enteredMs, forced, true);
        }
    }

    private static final class DeckRoom {
        StarVisit visit;
        final ResourceKey<Level> world;
        final StarSession.Selection selection;
        int phase = DeckSync.PHASE_IDLE;
        long countdownEndMs;
        long lastBoardedAtMs;
        UUID missionToken;
        boolean surveyRequested;
        LaunchPayload.Grid survey;
        String layoutDigest;
        boolean surveyDistributed;
        boolean dropLocked;
        int finalDropX, finalDropZ;
        int activeBaysMask;
        boolean dispatched;
        final Map<Integer, UUID> bayOwner = new HashMap<>();
        final List<UUID> roster = new ArrayList<>();
        final Map<UUID, int[]> hovers = new HashMap<>();
        final Map<UUID, int[]> recs = new HashMap<>();
        final Map<UUID, Long> lastHoverMs = new HashMap<>();
        long lastSyncMs;

        DeckRoom(StarVisit visit, ResourceKey<Level> world, StarSession.Selection selection) {
            this.visit = visit;
            this.world = world;
            this.selection = selection;
        }

        UUID hostId() { return visit.owner(); }

        OperationBinding frozenOperation() {
            return selection.operation() == null ? null : selection.operation().withDigest(layoutDigest);
        }

        int occupiedMask() {
            int mask = 0;
            for (int b : bayOwner.keySet()) mask |= (1 << b);
            return mask;
        }

        int firstFreeBay() {
            for (int b = 0; b < 4; b++) {
                if (!bayOwner.containsKey(b)) return b;
            }
            return -1;
        }

        void removePlayer(UUID id) {
            bayOwner.values().removeIf(id::equals);
            hovers.remove(id);
            recs.remove(id);
            lastHoverMs.remove(id);
        }
    }

    private LaunchServer() {}

    @SubscribeEvent public static void commands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("hd2team")
                .executes(c -> tell(c.getSource().getPlayerOrException(),
                        "联机请按 [O] 打开社交界面添加好友并邀请加入驱逐舰。"))
                .then(Commands.literal("invite").then(Commands.argument("name", StringArgumentType.word())
                        .executes(c -> tell(c.getSource().getPlayerOrException(),
                                "请按 [O] 在好友列表中邀请玩家加入驱逐舰。"))))
                .then(Commands.literal("accept").executes(c -> tell(c.getSource().getPlayerOrException(),
                        "收到左侧邀请弹窗时请直接按 [Y] 同意 / [N] 拒绝。")))
                .then(Commands.literal("leave").executes(c -> tell(c.getSource().getPlayerOrException(),
                        "请按 [O] 在社交界面右侧点击「离开小队」。"))));
    }

    private static int tell(ServerPlayer p, String reason) {
        p.sendSystemMessage(Component.literal("[HD2] " + reason));
        return 1;
    }

    private static boolean present(ServerPlayer p) {
        if (p == null || !p.connection.isAcceptingMessages() || !p.isAlive() || p.isSpectator()) return false;
        var session = StarMapServer.departure(p);
        return session != null && session.visit().equals(StarDeckBridge.read(p));
    }

    static boolean busy(UUID id) { return ACTIVE.containsKey(id); }

    static boolean canEquip(ServerPlayer p, StarVisit visit) {
        var seat = ACTIVE.get(p.getUUID());
        return seat != null && !seat.dispatched && seat.visit.id().equals(visit.id())
                && seat.world.equals(p.level().dimension())
                && (seat.forced || Bays.near(p) == seat.bay)
                && p.distanceToSqr(seat.anchor) < 1.5;
    }

    static void resetTeam(ServerPlayer p, String reason) {
        if (p == null) return;
        StarVisit visit = StarDeckBridge.read(p);
        if (visit != null) {
            DeckRoom room = ROOMS.get(visit.id());
            if (room != null) {
                resetRoom(p.getServer(), room, reason);
                return;
            }
        }
        Seat seat = ACTIVE.get(p.getUUID());
        if (seat != null && !seat.dispatched) exitPlayer(p.getServer(), seat, reason);
    }

    private static void resetRoom(MinecraftServer server, DeckRoom room, String reason) {
        if (room == null || room.dispatched) return;
        ROOMS.remove(room.visit.id(), room);
        List<UUID> seated = new ArrayList<>(room.bayOwner.values());
        for (UUID id : seated) {
            PARTY.unready(id);
            Seat seat = ACTIVE.get(id);
            if (seat != null && !seat.dispatched) exitPlayer(server, seat, reason);
        }
        clearDeckPdc(server, room.world, room.missionToken);
        broadcastEmptyDeck(server, room.world, room.visit.id());
    }

    private static void broadcastEmptyDeck(MinecraftServer server, ResourceKey<Level> worldKey, UUID visitId) {
        ServerLevel level = server.getLevel(worldKey);
        if (level == null) return;
        DeckSync empty = new DeckSync(visitId, DeckSync.PHASE_IDLE, 0L, 0, 0, List.of());
        for (ServerPlayer player : level.players()) {
            if (player.connection != null && player.connection.isAcceptingMessages()) {
                PacketDistributor.sendToPlayer(player, empty);
            }
        }
    }

    private static void broadcastDeck(MinecraftServer server, DeckRoom room, long nowMs) {
        ServerLevel level = server.getLevel(room.world);
        if (level == null) return;
        var slots = new ArrayList<DeckSync.BaySlot>(4);
        for (var entry : room.bayOwner.entrySet()) {
            UUID pid = entry.getValue();
            Seat seat = ACTIVE.get(pid);
            ServerPlayer sp = server.getPlayerList().getPlayer(pid);
            if (seat == null || sp == null) continue;
            long elapsed = Math.max(0L, nowMs - seat.enteredMs);
            slots.add(new DeckSync.BaySlot(entry.getKey(), pid, sp.getGameProfile().getName(),
                    ArmoryServer.outfit(sp), elapsed, seat.forced));
        }
        slots.sort(Comparator.comparingInt(DeckSync.BaySlot::bay));
        long rem = room.phase == DeckSync.PHASE_COUNTDOWN ? Math.max(0L, room.countdownEndMs - nowMs) : 0L;
        int mask = room.dispatched ? room.activeBaysMask : room.occupiedMask();
        int count = room.dispatched ? Integer.bitCount(mask) : slots.size();
        DeckSync pkt = new DeckSync(room.visit.id(), room.phase, rem, mask, count, List.copyOf(slots));
        room.lastSyncMs = nowMs;
        for (ServerPlayer viewer : level.players()) {
            if (viewer.connection != null && viewer.connection.isAcceptingMessages()) {
                PacketDistributor.sendToPlayer(viewer, pkt);
            }
        }
    }

    private static void broadcastDrop(MinecraftServer server, DeckRoom room) {
        if (room.missionToken == null) return;
        var players = server.getPlayerList();
        var markers = new ArrayList<DropSync.DropMarker>(room.roster.size());
        for (int i = 0; i < room.roster.size() && i < 4; i++) {
            UUID pid = room.roster.get(i);
            ServerPlayer sp = players.getPlayer(pid);
            if (sp == null) continue;
            int[] h = room.hovers.get(pid);
            int[] r = room.recs.get(pid);
            markers.add(new DropSync.DropMarker(
                    pid, sp.getGameProfile().getName(), i + 1,
                    h != null, h == null ? 0 : h[0], h == null ? 0 : h[1],
                    r != null, r == null ? 0 : r[0], r == null ? 0 : r[1]));
        }
        DropSync pkt = new DropSync(room.visit.id(), room.missionToken, room.phase, room.dropLocked,
                room.finalDropX, room.finalDropZ, List.copyOf(markers));
        for (UUID pid : room.bayOwner.values()) {
            ServerPlayer sp = players.getPlayer(pid);
            if (sp != null && sp.connection != null && sp.connection.isAcceptingMessages()) {
                PacketDistributor.sendToPlayer(sp, pkt);
            }
        }
    }

    private static void broadcastCrew(MinecraftServer server, DeckRoom room, UUID sourceId, int ack, String reason) {
        var players = server.getPlayerList();
        List<UUID> ordered = orderedCrewIds(server, room);
        if (ordered.isEmpty()) return;
        PARTY.syncRoster(ordered);
        var pilots = new ArrayList<Crew.Pilot>(ordered.size());
        for (UUID id : ordered) {
            ServerPlayer player = players.getPlayer(id);
            if (player == null || !player.connection.isAcceptingMessages()) continue;
            var draft = PARTY.draft(id);
            boolean boarded = ACTIVE.containsKey(id) && draft != null;
            pilots.add(new Crew.Pilot(id, player.getGameProfile().getName(), Math.max(0, player.experienceLevel),
                    ArmoryServer.outfit(player), boarded, PARTY.waiting(id),
                    boarded ? draft.slots() : LaunchManifest.BLANK, boarded ? draft.boosterId() : null));
        }
        if (pilots.isEmpty()) return;
        for (UUID id : ordered) {
            Seat seat = ACTIVE.get(id);
            if (seat == null || seat.dispatched) continue;
            ServerPlayer sp = players.getPlayer(id);
            if (sp == null || !sp.connection.isAcceptingMessages()) continue;
            boolean self = id.equals(sourceId);
            if (!self && ack != 0 && !reason.isEmpty()) continue;
            var op = seat.selection.operation();
            PacketDistributor.sendToPlayer(sp, new Crew(seat.visit.id(), seat.token,
                    self ? ack : 0, self ? reason : "", op == null ? "" : op.template(), pilots));
        }
    }

    private static List<UUID> orderedCrewIds(MinecraftServer server, DeckRoom room) {
        ServerLevel level = server.getLevel(room.world);
        if (level == null) return List.of();
        ServerPlayer any = null;
        for (ServerPlayer sp : level.players()) {
            StarVisit v = StarDeckBridge.read(sp);
            if (v != null && v.id().equals(room.visit.id())) { any = sp; break; }
        }
        List<UUID> result = new ArrayList<>(4);
        if (any != null) {
            for (ServerPlayer sp : StarMapServer.deckCrew(any)) result.add(sp.getUUID());
        }
        // Keep any already-seated member in the list in case they're still present.
        for (UUID seated : room.bayOwner.values()) {
            if (!result.contains(seated) && result.size() < 4) result.add(seated);
        }
        return result;
    }

    static void outfitChanged(ServerPlayer player, boolean replaced) {
        UUID id = player.getUUID();
        Seat seat = ACTIVE.get(id);
        if (seat == null) return;
        DeckRoom room = ROOMS.get(seat.visit.id());
        if (room == null || room.dispatched) return;
        boolean released = replaced && id.equals(PARTY.vitalityOwner(id)) && !PARTY.waiting(id);
        if (replaced) PARTY.outfitChanged(id);
        broadcastCrew(player.getServer(), room, id, 0, released ? "装备已更换，请重新选择强化资源" : "");
        broadcastDeck(player.getServer(), room, System.currentTimeMillis());
    }

    private static boolean selectable(com.myhd2.hd2weapons.stratagem.StratagemDefinition def) {
        return def != null && def.enabled()
                && (def.defaultEquipped()
                || def.category() == com.myhd2.hd2weapons.stratagem.StratagemDefinition.Category.SUPPORT);
    }

    private static List<String> available() {
        var defs = StratagemRegistry.snapshot().definitions();
        return LaunchManifest.OPTIONS.stream().filter(id -> selectable(defs.get(ResourceLocation.parse(id)))).toList();
    }

    private static void reply(ServerPlayer p, Seat seat, int kind, String reason) {
        int mask = 0;
        if (kind == State.BOARD || kind == State.DENY)
            for (String id : available()) mask |= 1 << LaunchManifest.OPTIONS.indexOf(id);
        PacketDistributor.sendToPlayer(p, new State(kind, seat.visit.id(), seat.token, seat.bay, mask,
                reason.substring(0, Math.min(reason.length(), 150)),
                kind == State.BOARD || kind == State.DENY ? LaunchEquipment.choices() : List.of()));
    }

    public static void input(ServerPlayer p, LaunchPayload message) {
        var level = p.serverLevel();
        long nowTick = level.getGameTime();
        long nowMs = System.currentTimeMillis();
        UUID id = p.getUUID();

        if (message.action() == LaunchPayload.RESELECT) {
            EquipmentRecovery.confirm(p, message);
            return;
        }
        if (message.action() == LaunchPayload.WORLD_LOADED) {
            InitialMissionInsertion.worldLoaded(p, message.token());
            return;
        }
        var session = StarMapServer.departure(p);
        Seat seat = ACTIVE.get(id);

        if (message.action() == LaunchPayload.CANCEL) {
            if (seat != null && !seat.dispatched && seat.token.equals(message.token()) && seat.bay == message.bay()
                    && seat.visit.id().equals(message.visit()) && seat.selection.revision() == message.revision()
                    && level.getServer().getPlayerList().getPlayer(id) == p) {
                handleCancel(p, seat, nowMs);
            }
            return;
        }

        if (message.action() == LaunchPayload.UNREADY) {
            if (seat != null && !seat.dispatched && seat.token.equals(message.token())) {
                DeckRoom room = ROOMS.get(seat.visit.id());
                if (room != null && !room.dispatched) {
                    PARTY.unready(id);
                    reply(p, seat, State.DENY, "");
                    broadcastCrew(level.getServer(), room, id, 0, "");
                }
            }
            return;
        }

        if (session == null || !session.allow(nowTick) || !p.connection.isAcceptingMessages()
                || level.getServer().getPlayerList().getPlayer(id) != p
                || !session.visit().id().equals(message.visit()) || !session.visit().equals(StarDeckBridge.read(p))
                || message.revision() != session.selection().revision()) return;

        var selection = session.selection();
        if (message.action() == LaunchPayload.ENTER) {
            handleEnter(p, level, session, selection, message, nowTick, nowMs);
            return;
        }

        if (seat == null || seat.dispatched || !seat.token.equals(message.token()) || seat.bay != message.bay()
                || !seat.visit.id().equals(session.visit().id()) || !seat.selection.equals(selection)) return;
        DeckRoom room = ROOMS.get(seat.visit.id());
        if (room == null || room.dispatched) return;

        if (message.action() == LaunchPayload.EDIT) {
            if (room.phase != DeckSync.PHASE_LOADOUT || !canEquip(p, seat.visit) || p.containerMenu != p.inventoryMenu
                    || !StarMapServer.canBoard(p, session) || !LaunchManifest.valid(message.slots(), available())) {
                broadcastCrew(level.getServer(), room, id, message.editId(), "战备或舱位已变化，请重新选择");
                return;
            }
            var change = PARTY.edit(id, seat.token, message.editId(), message.slots(), message.boosterId());
            broadcastCrew(level.getServer(), room, id, message.editId(), switch (change) {
                case ACCEPTED -> "";
                case TAKEN -> "队友已装备生命强化，全队共享";
                case EXPIRED -> "准备状态已更新";
                case INVALID -> "战备选择无效";
            });
            return;
        }

        if (message.action() == LaunchPayload.READY) {
            handleReady(p, level, session, seat, room, message, nowTick, nowMs);
        }
    }

    private static void handleEnter(ServerPlayer p, ServerLevel level, StarSession session,
                                    StarSession.Selection selection, LaunchPayload message, long nowTick, long nowMs) {
        UUID id = p.getUUID();
        if (ACTIVE.containsKey(id) || !message.token().equals(StarSession.NONE)) return;
        StarVisit visit = session.visit();
        boolean isHost = visit.isHost(id);

        Seat probe = new Seat(id, visit, level.dimension(), selection, message.bay(), UUID.randomUUID(),
                p.position(), nowTick, nowMs, false, false);
        if (Bays.near(p) != probe.bay || p.containerMenu != p.inventoryMenu) {
            reply(p, probe, State.EXIT, BoardingCopy.serverDenyNoMission());
            return;
        }
        if (!StarMapServer.canBoard(p, session)) {
            reply(p, probe, State.EXIT, BoardingCopy.serverDenyNotArrived());
            return;
        }

        DeckRoom room = ROOMS.computeIfAbsent(visit.id(), k -> new DeckRoom(visit, level.dimension(), selection));
        room.visit = visit;
        if (room.dispatched || room.phase >= DeckSync.PHASE_DROP_SELECT) {
            reply(p, probe, State.EXIT, "小队已进入落点选择，无法中途登舱");
            return;
        }
        if (room.bayOwner.containsKey(probe.bay)) {
            reply(p, probe, State.EXIT, "该空降舱已有队友占用，请换一个空舱");
            return;
        }

        ACTIVE.put(id, probe);
        PARTY.board(id, probe.token);
        room.bayOwner.put(probe.bay, id);
        room.lastBoardedAtMs = nowMs;

        List<ServerPlayer> crew = StarMapServer.deckCrew(p);
        List<UUID> crewIds = crew.stream().map(ServerPlayer::getUUID).toList();
        room.roster.clear();
        room.roster.addAll(crewIds);
        PARTY.syncRoster(crewIds);

        reply(p, probe, State.BOARD, isHost ? "" : "wing");

        if (isHost) {
            room.missionToken = probe.token;
            if (allCrewBoarded(room, crew)) {
                beginDropSelect(level, room, nowMs);
            } else {
                room.phase = DeckSync.PHASE_COUNTDOWN;
                room.countdownEndMs = nowMs + HOST_COUNTDOWN_MS;
                for (ServerPlayer mate : crew) {
                    if (!ACTIVE.containsKey(mate.getUUID())) {
                        tell(mate, "主持人已登舱，请在 30 秒内进入空降舱，超时将自动强拉入舱！");
                    }
                }
            }
        } else if (room.phase == DeckSync.PHASE_COUNTDOWN && allCrewBoarded(room, crew)) {
            beginDropSelect(level, room, nowMs);
        }

        broadcastDeck(level.getServer(), room, nowMs);
        broadcastCrew(level.getServer(), room, id, 0, "");
        HD2Mission.logger().info("[Launch] boarding bay={} visit={} player={} host={} phase={}",
                probe.bay, visit.id(), p.getGameProfile().getName(), isHost, room.phase);
    }

    private static boolean allCrewBoarded(DeckRoom room, List<ServerPlayer> crew) {
        if (crew.isEmpty()) return false;
        for (ServerPlayer member : crew) {
            if (!ACTIVE.containsKey(member.getUUID())) return false;
        }
        return true;
    }

    private static void beginDropSelect(ServerLevel level, DeckRoom room, long nowMs) {
        room.phase = DeckSync.PHASE_DROP_SELECT;
        room.countdownEndMs = 0L;
        room.dropLocked = false;
        room.hovers.clear();
        room.recs.clear();
        if (room.missionToken == null) {
            Seat hostSeat = ACTIVE.get(room.hostId());
            if (hostSeat != null) room.missionToken = hostSeat.token;
        }
        if (room.missionToken != null && !room.surveyRequested) {
            room.surveyRequested = true;
            String survey = room.missionToken + "|" + room.visit.id()
                    + (room.selection.operation() == null ? ""
                    : "|" + room.selection.operation().layoutId() + "|" + room.selection.operation().template());
            StarDeckBridge.write(level, GRID, null);
            if (!StarDeckBridge.write(level, SURVEY, survey)) {
                resetRoom(level.getServer(), room, "无法获取任务地形");
                return;
            }
        }
        broadcastDeck(level.getServer(), room, nowMs);
        if (room.survey != null) {
            distributeSurveyAndDrop(level.getServer(), room);
        }
    }

    private static void distributeSurveyAndDrop(MinecraftServer server, DeckRoom room) {
        if (room.survey == null) return;
        room.surveyDistributed = true;
        var players = server.getPlayerList();
        for (UUID pid : room.bayOwner.values()) {
            ServerPlayer sp = players.getPlayer(pid);
            if (sp != null && sp.connection != null && sp.connection.isAcceptingMessages()) {
                PacketDistributor.sendToPlayer(sp, room.survey);
            }
        }
        broadcastDrop(server, room);
        broadcastCrew(server, room, room.hostId(), 0, "");
    }

    private static void handleCancel(ServerPlayer p, Seat seat, long nowMs) {
        UUID id = p.getUUID();
        MinecraftServer server = p.getServer();
        DeckRoom room = ROOMS.get(seat.visit.id());
        if (room == null) {
            exitPlayer(server, seat, "");
            return;
        }
        boolean isHost = room.hostId().equals(id);
        if (room.phase == DeckSync.PHASE_COUNTDOWN && isHost) {
            // Host exiting cancels the 30s countdown; Host leaves pod, early-boarded guests stay in IDLE.
            room.phase = DeckSync.PHASE_IDLE;
            room.countdownEndMs = 0L;
            room.missionToken = null;
            room.removePlayer(id);
            exitPlayer(server, seat, "已取消倒计时");
            if (room.bayOwner.isEmpty()) {
                ROOMS.remove(room.visit.id(), room);
                broadcastEmptyDeck(server, room.world, room.visit.id());
            } else {
                broadcastDeck(server, room, nowMs);
                broadcastCrew(server, room, id, 0, "");
            }
            return;
        }
        if (room.phase >= DeckSync.PHASE_DROP_SELECT) {
            if (isHost) {
                resetRoom(server, room, "主持人已离开空降舱");
                return;
            }
            // Non-host cancelling leaves their bay; remaining crew can still proceed!
            room.removePlayer(id);
            room.roster.remove(id);
            exitPlayer(server, seat, "");
            broadcastDeck(server, room, nowMs);
            broadcastDrop(server, room);
            broadcastCrew(server, room, id, 0, "");
            tryAssembleAndLaunch(server, p.serverLevel(), room, nowMs);
            return;
        }
        // IDLE or guest exiting during COUNTDOWN
        room.removePlayer(id);
        exitPlayer(server, seat, "");
        if (room.bayOwner.isEmpty()) {
            ROOMS.remove(room.visit.id(), room);
            broadcastEmptyDeck(server, room.world, room.visit.id());
        } else {
            broadcastDeck(server, room, nowMs);
            broadcastCrew(server, room, id, 0, "");
        }
    }

    public static void dropInput(ServerPlayer p, DropInput input) {
        UUID id = p.getUUID();
        Seat seat = ACTIVE.get(id);
        if (seat == null || seat.dispatched || !seat.visit.id().equals(input.visit())) return;
        DeckRoom room = ROOMS.get(seat.visit.id());
        if (room == null || room.dispatched || room.survey == null) return;
        boolean isHost = room.hostId().equals(id);
        long nowMs = System.currentTimeMillis();

        switch (input.action()) {
            case DropInput.HOVER -> {
                if (room.phase != DeckSync.PHASE_DROP_SELECT || room.dropLocked) return;
                if (!LaunchManifest.Drop.inside(input.x(), input.z())) return;
                long prev = room.lastHoverMs.getOrDefault(id, 0L);
                if (nowMs - prev < 60L) return;
                room.lastHoverMs.put(id, nowMs);
                room.hovers.put(id, new int[]{input.x(), input.z()});
                broadcastDrop(p.getServer(), room);
            }
            case DropInput.RECOMMEND -> {
                if (isHost || room.phase != DeckSync.PHASE_DROP_SELECT || room.dropLocked) return;
                if (!LaunchManifest.Drop.inside(input.x(), input.z())) return;
                room.recs.put(id, new int[]{input.x(), input.z()});
                room.hovers.put(id, new int[]{input.x(), input.z()});
                broadcastDrop(p.getServer(), room);
            }
            case DropInput.CLEAR_RECOMMEND -> {
                if (isHost || room.phase != DeckSync.PHASE_DROP_SELECT || room.dropLocked) return;
                if (room.recs.remove(id) != null) broadcastDrop(p.getServer(), room);
            }
            case DropInput.CONFIRM -> {
                if (!isHost || room.phase != DeckSync.PHASE_DROP_SELECT || room.dropLocked) return;
                if (!LaunchManifest.Drop.inside(input.x(), input.z())) return;
                room.dropLocked = true;
                room.finalDropX = input.x();
                room.finalDropZ = input.z();
                room.phase = DeckSync.PHASE_LOADOUT;
                broadcastDrop(p.getServer(), room);
                broadcastDeck(p.getServer(), room, nowMs);
                broadcastCrew(p.getServer(), room, id, 0, "");
                HD2Mission.logger().info("[Launch] drop locked by host={} at ({},{})",
                        p.getGameProfile().getName(), input.x(), input.z());
            }
            case DropInput.RESELECT -> {
                if (!isHost || room.phase != DeckSync.PHASE_LOADOUT) return;
                room.dropLocked = false;
                room.phase = DeckSync.PHASE_DROP_SELECT;
                PARTY.unreadyAll(id);
                // Reset any already-waiting teammates' client ready latch so everyone re-enters drop pick cleanly.
                var players = p.getServer().getPlayerList();
                for (UUID pid : room.bayOwner.values()) {
                    Seat s = ACTIVE.get(pid);
                    ServerPlayer sp = players.getPlayer(pid);
                    if (s != null && sp != null && !pid.equals(id)) {
                        reply(sp, s, State.DENY, "主持人正在重选落点");
                    }
                }
                broadcastDrop(p.getServer(), room);
                broadcastDeck(p.getServer(), room, nowMs);
                broadcastCrew(p.getServer(), room, id, 0, "");
            }
        }
    }

    private static void handleReady(ServerPlayer p, ServerLevel level, StarSession session,
                                    Seat seat, DeckRoom room, LaunchPayload message, long nowTick, long nowMs) {
        UUID id = p.getUUID();
        if (PARTY.waiting(id)) return;
        if (room.phase != DeckSync.PHASE_LOADOUT || !room.dropLocked || room.survey == null) {
            reply(p, seat, State.DENY, "请先等待主持人确认落点");
            return;
        }
        if (nowMs - seat.enteredMs < 4700L || !LaunchManifest.valid(message.slots(), available())) {
            reply(p, seat, State.DENY, "请确认登舱完成，战备可用且没有重复");
            return;
        }
        if ((!seat.forced && Bays.near(p) != seat.bay) || p.containerMenu != p.inventoryMenu
                || p.distanceToSqr(seat.anchor) > 1.5 || !StarMapServer.canBoard(p, session)
                || !LaunchManifest.destination(seat.selection.planetId(), seat.selection.missionId())) {
            handleCancel(p, seat, nowMs);
            return;
        }
        if (!ArmoryServer.ready(p)) {
            reply(p, seat, State.DENY, "请等待军械库存档同步完成");
            return;
        }
        var equipment = Equipment.resolve(LaunchEquipment.choices(), message.primary(), message.secondary());
        if (equipment == null) {
            reply(p, seat, State.DENY, "请重新选择可用的主手和副手");
            return;
        }
        var grenade = com.myhd2.hd2mission.grenade.GrenadeType.parse(message.grenade());
        if (grenade == null) {
            reply(p, seat, State.DENY, "请重新选择手雷");
            return;
        }
        LaunchManifest manifest = new LaunchManifest(
                seat.token, id, seat.visit.id(),
                seat.selection.planetId(), seat.selection.missionId(),
                seat.bay, message.slots(),
                new LaunchManifest.Drop(room.finalDropX, room.finalDropZ),
                equipment, grenade.token(), message.boosterId(), room.frozenOperation());
        if (!PARTY.matches(manifest)) {
            reply(p, seat, State.DENY, "强化资源已变化，请重新确认");
            broadcastCrew(level.getServer(), room, id, 0, "");
            return;
        }
        if (!PARTY.submitAny(manifest)) {
            reply(p, seat, State.DENY, "准备状态同步失败，请重试");
            return;
        }
        reply(p, seat, State.WAIT, "");
        broadcastCrew(level.getServer(), room, id, 0, "");
        tryAssembleAndLaunch(level.getServer(), level, room, nowMs);
    }

    private static void tryAssembleAndLaunch(MinecraftServer server, ServerLevel level, DeckRoom room, long nowMs) {
        if (room.dispatched || room.phase != DeckSync.PHASE_LOADOUT || !room.dropLocked) return;
        UUID hostId = room.hostId();
        List<UUID> expected = new ArrayList<>(room.bayOwner.size());
        if (ACTIVE.containsKey(hostId)) expected.add(hostId);
        for (UUID pid : room.roster) {
            if (!pid.equals(hostId) && ACTIVE.containsKey(pid) && !expected.contains(pid)) expected.add(pid);
        }
        for (UUID pid : room.bayOwner.values()) {
            if (!expected.contains(pid) && ACTIVE.containsKey(pid)) expected.add(pid);
        }
        if (expected.isEmpty() || !expected.getFirst().equals(hostId)) return;

        List<LaunchManifest> seats = PARTY.assembleAny(hostId, expected);
        if (seats.isEmpty()) return;

        var players = server.getPlayerList();
        for (var row : seats) {
            var active = ACTIVE.get(row.owner());
            var other = players.getPlayer(row.owner());
            var memberSession = other == null ? null : StarMapServer.departure(other);
            if (active == null || !active.token.equals(row.request()) || !present(other)
                    || memberSession == null || !StarMapServer.canBoard(other, memberSession)
                    || !canEquip(other, active.visit) || other.containerMenu != other.inventoryMenu || other.isPassenger()
                    || !PARTY.matches(row)
                    || !Objects.equals(row.operation(), room.frozenOperation())
                    || !ArmoryServer.ready(other) || !LaunchManifest.valid(row.slots(), available())
                    || Equipment.resolve(LaunchEquipment.choices(), row.equipment().primary(), row.equipment().secondary()) == null) {
                resetRoom(server, room, "队员状态或装备已变化，请重新登舱");
                return;
            }
        }

        String wire = DeckParty.bundle(seats);
        if (!StarDeckBridge.write(level, RESULT, null) || !StarDeckBridge.write(level, REQUEST, wire)) {
            resetRoom(server, room, "任务服务当前不可用");
            return;
        }

        int mask = 0;
        for (var row : seats) mask |= (1 << row.bay());
        room.activeBaysMask = mask;
        room.dispatched = true;
        room.phase = DeckSync.PHASE_LAUNCHING;
        UUID missionId = seats.getFirst().request();
        room.missionToken = missionId;

        PARTY.disband(hostId);
        broadcastDeck(server, room, nowMs);
        String flyArg = missionId + "|" + mask + "|" + seats.size();
        for (var row : seats) {
            ServerPlayer other = players.getPlayer(row.owner());
            Seat active = ACTIVE.get(row.owner());
            if (other == null || active == null) continue;
            ACTIVE.put(row.owner(), active.launch(other.serverLevel().getGameTime(), missionId));
            reply(other, active, State.FLY, flyArg);
        }
        HD2Mission.logger().info("[Launch] dispatch mission={} crew={} mask={} drop=({},{})",
                missionId, seats.size(), mask, room.finalDropX, room.finalDropZ);
    }

    private static void exitPlayer(MinecraftServer server, Seat seat, String reason) {
        if (!ACTIVE.remove(seat.playerId, seat)) return;
        PARTY.unseat(seat.playerId, seat.token);
        ServerPlayer p = server.getPlayerList().getPlayer(seat.playerId);
        if (p != null && p.connection != null && p.connection.isAcceptingMessages()) {
            reply(p, seat, State.EXIT, reason);
        }
    }

    private static void clearDeckPdc(MinecraftServer server, ResourceKey<Level> worldKey, UUID token) {
        if (server == null || worldKey == null) return;
        ServerLevel level = server.getLevel(worldKey);
        if (level == null) return;
        StarDeckBridge.write(level, GRID, null);
        if (token == null) return;
        for (var key : List.of(REQUEST, RESULT, SURVEY)) {
            String value = StarDeckBridge.value(level, key);
            if (value != null && value.startsWith(token + "|")) StarDeckBridge.write(level, key, null);
        }
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        var server = event.getServer();
        int ticks = server.getTickCount();
        if (ticks % 100 == 0) PARTY.expire(ticks);
        if (ROOMS.isEmpty() && ACTIVE.isEmpty()) return;
        if (ticks % 2 != 0) return;

        long nowMs = System.currentTimeMillis();
        var players = server.getPlayerList();

        // 1. Validate live seats
        for (Seat seat : List.copyOf(ACTIVE.values())) {
            if (ACTIVE.get(seat.playerId) != seat) continue;
            ServerPlayer p = players.getPlayer(seat.playerId);
            DeckRoom room = ROOMS.get(seat.visit.id());
            if (p == null || !p.connection.isAcceptingMessages()) {
                if (!seat.dispatched) {
                    if (room != null) {
                        if (room.hostId().equals(seat.playerId)) {
                            resetRoom(server, room, "主持人已离开，请重新登舱");
                        } else {
                            room.removePlayer(seat.playerId);
                            room.roster.remove(seat.playerId);
                            ACTIVE.remove(seat.playerId, seat);
                            PARTY.unseat(seat.playerId, seat.token);
                            broadcastDeck(server, room, nowMs);
                            broadcastCrew(server, room, seat.playerId, 0, "");
                        }
                    } else {
                        ACTIVE.remove(seat.playerId, seat);
                        PARTY.unseat(seat.playerId, seat.token);
                    }
                } else {
                    ACTIVE.remove(seat.playerId, seat);
                }
                continue;
            }
            var session = StarMapServer.departure(p);
            if (session == null || !seat.selection.equals(session.selection())
                    || !seat.visit.id().equals(session.visit().id()) || !p.isAlive() || p.isSpectator()
                    || p.isPassenger() || p.distanceToSqr(seat.anchor) > 1.5) {
                if (!seat.dispatched) handleCancel(p, seat, nowMs);
                else ACTIVE.remove(seat.playerId, seat);
            }
        }

        // 2. Tick each shared DeckRoom
        for (DeckRoom room : List.copyOf(ROOMS.values())) {
            ServerLevel level = server.getLevel(room.world);
            if (level == null || room.bayOwner.isEmpty()) {
                ROOMS.remove(room.visit.id(), room);
                continue;
            }

            // 2a. 30-second Host countdown
            if (room.phase == DeckSync.PHASE_COUNTDOWN) {
                ServerPlayer host = players.getPlayer(room.hostId());
                if (host == null || !ACTIVE.containsKey(room.hostId())) {
                    resetRoom(server, room, "主持人已离开空降舱");
                    continue;
                }
                List<ServerPlayer> crew = StarMapServer.deckCrew(host);
                if (allCrewBoarded(room, crew)) {
                    beginDropSelect(level, room, nowMs);
                } else if (nowMs >= room.countdownEndMs) {
                    forceBoardRemaining(level, room, crew, nowMs);
                    beginDropSelect(level, room, nowMs);
                } else if (nowMs - room.lastSyncMs >= 500L) {
                    broadcastDeck(server, room, nowMs);
                }
                continue;
            }

            // 2b. Poll single Host terrain survey in DROP_SELECT
            if (room.phase == DeckSync.PHASE_DROP_SELECT && room.survey == null) {
                byte[] data = StarDeckBridge.grid(level);
                if (data != null) {
                    StarDeckBridge.write(level, GRID, null);
                    var grid = new LaunchPayload.Grid(data);
                    var operation = room.selection.operation();
                    if (!grid.valid() || !grid.token().equals(room.missionToken)
                            || !Objects.equals(grid.layoutId(), operation == null ? null : operation.layoutId())
                            || (operation == null) != (grid.layoutDigest() == null)) {
                        resetRoom(server, room, "地形数据无效，请重新登舱");
                        continue;
                    }
                    room.survey = grid;
                    room.layoutDigest = grid.layoutDigest();
                    if (nowMs >= room.lastBoardedAtMs + BOARD_ANIM_MS - 300L) {
                        distributeSurveyAndDrop(server, room);
                    }
                } else if (nowMs - room.lastBoardedAtMs > 25_000L) {
                    resetRoom(server, room, "地形加载超时，请重新登舱");
                    continue;
                }
            } else if (room.phase == DeckSync.PHASE_DROP_SELECT && room.survey != null && !room.surveyDistributed) {
                // Wait until the last (possibly forced) boarder finishes their 5-second boarding animation!
                if (nowMs >= room.lastBoardedAtMs + BOARD_ANIM_MS - 300L) {
                    distributeSurveyAndDrop(server, room);
                }
            }

            // 2c. Monitor dispatched launch failure from HD2Game / HD2Proxy
            if (room.dispatched && room.missionToken != null) {
                String result = StarDeckBridge.value(level, RESULT);
                String prefix = room.missionToken + "|FAILED|";
                if (result != null && result.startsWith(prefix)) {
                    ServerPlayer host = players.getPlayer(room.hostId());
                    if (host != null && room.selection.operation() != null) {
                        StarDeckBridge.profile(host, "operations_refresh", "1");
                    }
                    String err = result.substring(prefix.length());
                    ROOMS.remove(room.visit.id(), room);
                    for (UUID pid : new ArrayList<>(room.bayOwner.values())) {
                        Seat s = ACTIVE.get(pid);
                        if (s != null) exitPlayer(server, s, err);
                    }
                    clearDeckPdc(server, room.world, room.missionToken);
                    broadcastEmptyDeck(server, room.world, room.visit.id());
                    continue;
                }
                if (nowMs - room.lastSyncMs > 50_000L) {
                    ROOMS.remove(room.visit.id(), room);
                    for (UUID pid : new ArrayList<>(room.bayOwner.values())) {
                        Seat s = ACTIVE.get(pid);
                        if (s != null) exitPlayer(server, s, "任务转接超时");
                    }
                    clearDeckPdc(server, room.world, room.missionToken);
                }
            }
        }
    }

    private static void forceBoardRemaining(ServerLevel level, DeckRoom room, List<ServerPlayer> crew, long nowMs) {
        long nowTick = level.getGameTime();
        for (ServerPlayer mate : crew) {
            UUID pid = mate.getUUID();
            if (ACTIVE.containsKey(pid)) continue;
            int bay = room.firstFreeBay();
            if (bay < 0) break;
            Vec3 front = Bays.front(bay);
            Vec3 stand = Bays.center(bay).add(front.scale(2.45));
            float yaw = (float) Math.toDegrees(Math.atan2(front.x, -front.z));
            mate.closeContainer();
            mate.teleportTo(level, stand.x, 74.0, stand.z, yaw, 0f);
            Vec3 anchor = new Vec3(stand.x, 74.0, stand.z);
            Seat forcedSeat = new Seat(pid, room.visit, level.dimension(), room.selection, bay,
                    UUID.randomUUID(), anchor, nowTick, nowMs, true, false);
            ACTIVE.put(pid, forcedSeat);
            PARTY.board(pid, forcedSeat.token);
            room.bayOwner.put(bay, pid);
            if (!room.roster.contains(pid)) room.roster.add(pid);
            room.lastBoardedAtMs = nowMs;
            reply(mate, forcedSeat, State.BOARD, "force");
            tell(mate, "登舱倒计时结束，已强制进入 " + (bay + 1) + " 号空降舱！");
            HD2Mission.logger().info("[Launch] force-boarded {} into bay={} visit={}",
                    mate.getGameProfile().getName(), bay, room.visit.id());
        }
        PARTY.syncRoster(room.roster);
    }

    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) {
            Seat seat = ACTIVE.get(p.getUUID());
            if (seat != null && !seat.dispatched) handleCancel(p, seat, System.currentTimeMillis());
            else ACTIVE.remove(p.getUUID());
        }
    }

    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) {
            Seat seat = ACTIVE.get(p.getUUID());
            if (seat != null && !seat.dispatched && !seat.world.equals(p.level().dimension())) {
                handleCancel(p, seat, System.currentTimeMillis());
            }
        }
    }

    @SubscribeEvent public static void stopping(ServerStoppingEvent event) {
        ROOMS.values().forEach(r -> clearDeckPdc(event.getServer(), r.world, r.missionToken));
        ROOMS.clear();
        ACTIVE.clear();
        PARTY.clear();
    }

    /** Called on Worker entry, including reconnect & mid-mission friend drop-in. */
    static void applyManifest(ServerPlayer player, MissionWorldLayout layout) {
        if (layout == null) return;
        LaunchEquipment.sendCatalog(player);
        var manifest = LaunchManifest.read(StarDeckBridge.value(player.serverLevel(), MANIFEST),
                layout.missionId(), player.getUUID());
        var defs = StratagemRegistry.snapshot().definitions();
        var state = StratagemRuntime.state(player.getUUID());

        if (manifest != null) {
            LaunchEquipment.issueOnce(player, manifest);
            for (String name : LaunchManifest.OPTIONS) {
                var id = ResourceLocation.parse(name);
                var def = defs.get(id);
                if (manifest.slots().contains(name) && selectable(def)) state.equip(def);
                else if (state.isEquipped(id)) state.unequip(id);
            }
        } else {
            // Mid-mission invited friend: equip saved Armory weapons (or default choices) + default stratagems.
            applyMidJoinLoadout(player, layout, defs);
        }
        for (String name : com.myhd2.hd2weapons.data.WeaponGameplayTables.coreDefaultStratagems()) {
            var def = defs.get(ResourceLocation.parse(name));
            if (def != null && def.enabled() && def.defaultEquipped()) state.equip(def);
        }
        StratagemService.sendLoadout(player, state, StratagemRuntime.now());
        if (manifest != null) {
            HD2Mission.logger().info("[Launch] applied request={} slots={}", manifest.request(), manifest.slots());
        }
    }

    private static void applyMidJoinLoadout(ServerPlayer player, MissionWorldLayout layout,
                                            Map<ResourceLocation, com.myhd2.hd2weapons.stratagem.StratagemDefinition> defs) {
        var state = StratagemRuntime.state(player.getUUID());
        var choices = LaunchEquipment.choices();
        Outfit saved = Outfit.read(StarDeckBridge.profile(player, "armory", null));
        String savedPrimary = saved != null ? saved.primary() : "-";
        String savedSecondary = saved != null ? saved.secondary() : "-";
        String grenade = saved != null ? saved.grenade() : LaunchManifest.DEFAULT_GRENADE;
        String primary = ("-".equals(savedPrimary) || choices.stream().noneMatch(c -> c.primary() && savedPrimary.equals(c.id())))
                ? choices.stream().filter(Equipment.Choice::primary).map(Equipment.Choice::id).findFirst().orElse("")
                : savedPrimary;
        String secondary = ("-".equals(savedSecondary) || choices.stream().noneMatch(c -> !c.primary() && savedSecondary.equals(c.id())))
                ? choices.stream().filter(c -> !c.primary()).map(Equipment.Choice::id).findFirst().orElse("")
                : savedSecondary;
        Equipment eq = Equipment.resolve(choices, primary, secondary);
        if (eq != null) {
            LaunchManifest synthetic = new LaunchManifest(
                    layout.missionId(), player.getUUID(), layout.missionId(),
                    "cinder", "cinder_rift", 0,
                    List.of("hd2weapons:orbital_precision_strike", "hd2weapons:support_mgx42", "-", "-"),
                    new LaunchManifest.Drop(0, 0), eq, grenade);
            LaunchEquipment.issueOnce(player, synthetic);
        }
        int equipped = 0;
        for (String name : LaunchManifest.OPTIONS) {
            if (equipped >= 4) break;
            var def = defs.get(ResourceLocation.parse(name));
            if (def != null && def.enabled() && def.defaultEquipped()) {
                state.equip(def);
                equipped++;
            }
        }
        HD2Mission.logger().info("[Launch] applied mid-mission join loadout for {}", player.getGameProfile().getName());
    }
}
