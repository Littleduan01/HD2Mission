package com.myhd2.hd2mission.server;

import com.myhd2.hd2mission.core.EvacPanelSequence;
import com.myhd2.hd2mission.core.ExtractionRun.Route;
import com.myhd2.hd2mission.network.EvacPanelAim;
import com.myhd2.hd2mission.network.EvacPanelInputPayload;
import com.myhd2.hd2mission.network.EvacPanelStatePayload;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/** Owns one active operator and one five-key challenge per ready extraction panel. */
public final class EvacPanelServer {
    private static final int SNAPSHOT_INTERVAL = 18;
    private static final int VIEWER_CHECK_INTERVAL = 2;
    private static final int OPEN_INTERVAL = 5;
    private static final int INPUTS_PER_TICK = 4;
    private static final int ERROR_TICKS = 12;
    private static final int GESTURE_TICKS = 8;
    private static final int VIEW_DISTANCE_SQUARED = 32 * 32;
    private static final Map<ResourceKey<Level>, Session> SESSIONS = new HashMap<>();
    private static final Map<UUID, Vec3> AVAILABLE_TRACKED = new HashMap<>();
    private static final Map<UUID, Long> LAST_OPEN = new HashMap<>();
    private static int nextSessionId;

    private EvacPanelServer() {}

    static boolean operating(ServerPlayer p) {
        Session session = SESSIONS.get(p.level().dimension());
        return session != null && session.operator.equals(p.getUUID());
    }

    public static void handle(ServerPlayer player, int action, int sessionId) {
        ServerLevel level = player.serverLevel();
        var key = level.dimension();
        long now = MissionLifeServer.now(level.getServer());
        if (sessionId == 0 && (action == EvacPanelInputPayload.OPEN || action == EvacPanelInputPayload.OPEN_LONG)) {
            open(player, now, action == EvacPanelInputPayload.OPEN_LONG ? Route.LONG : Route.SHORT);
            return;
        }

        Session session = SESSIONS.get(key);
        if (session == null || session.id != sessionId || !session.operator.equals(player.getUUID())) return;
        if (action == EvacPanelInputPayload.CLOSE) {
            closeLevel(level);
            return;
        }
        if (action < 0 || action >= EvacPanelSequence.DIRECTIONS || !session.acceptInput(now)) return;
        if (!validOperator(player, session)) {
            closeLevel(level);
            return;
        }

        session.press(action, now);
        if (session.sequence.complete()) {
            closeLevel(level);
            ExtractionServer.callFromPanel(player, session.route);
        } else {
            publishSession(level, session, now);
        }
    }

    private static void open(ServerPlayer player, long now, Route route) {
        if (FieldMedic.moving(player)) return;
        UUID id = player.getUUID();
        Long last = LAST_OPEN.get(id);
        if (last != null && now - last < OPEN_INTERVAL) return;
        LAST_OPEN.put(id, now);
        ServerLevel level = player.serverLevel();
        Vec3 center = ExtractionServer.panelTarget(player, true);
        if (center == null) return;
        Session current = SESSIONS.get(level.dimension());
        if (current != null) {
            if (current.operator.equals(id)) PacketDistributor.sendToPlayer(player, current.snapshot(now));
            else player.displayClientMessage(Component.literal("Evacuation panel in use"), true);
            return;
        }

        var session = new Session(newId(), id, center, route, ThreadLocalRandom.current().nextInt(EvacPanelSequence.POSSIBILITIES));
        SESSIONS.put(level.dimension(), session);
        player.displayClientMessage(Component.literal(route == Route.LONG ? "长撤离 · 03:00" : "短撤离 · 02:00"), true);
        publishSession(level, session, now);
    }

    private static int newId() {
        if (++nextSessionId == 0) ++nextSessionId;
        return nextSessionId;
    }

    static void tick(MinecraftServer server) {
        long now = MissionLifeServer.now(server);
        boolean refresh = now % SNAPSHOT_INTERVAL == 0;
        boolean checkViewers = refresh || now % VIEWER_CHECK_INTERVAL == 0;
        for (var iterator = SESSIONS.entrySet().iterator(); iterator.hasNext();) {
            var entry = iterator.next();
            ServerLevel level = server.getLevel(entry.getKey());
            Session session = entry.getValue();
            ServerPlayer operator = server.getPlayerList().getPlayer(session.operator);
            if (level == null || operator == null || operator.serverLevel() != level
                    || !validOperator(operator, session)) {
                iterator.remove();
                session.syncedViewers.clear();
                if (level != null) publish(level, session.closed());
            } else if (refresh) {
                publishSession(level, session, now);
            } else if (checkViewers) {
                // New viewers entering range get the ACTIVE state immediately instead of waiting up to 18 ticks.
                for (ServerPlayer viewer : level.players()) {
                    boolean inRange = viewer.connection.isAcceptingMessages()
                            && (viewer.getUUID().equals(session.operator)
                                    || viewer.distanceToSqr(session.center) <= VIEW_DISTANCE_SQUARED);
                    if (inRange) {
                        if (session.syncedViewers.add(viewer.getUUID()))
                            PacketDistributor.sendToPlayer(viewer, session.snapshot(now));
                    } else {
                        session.syncedViewers.remove(viewer.getUUID());
                    }
                }
            }
        }
        if (checkViewers) {
            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                Vec3 center = ExtractionServer.panelTarget(player, false);
                if (center != null) {
                    Vec3 last = AVAILABLE_TRACKED.get(player.getUUID());
                    if (refresh || last == null || !last.equals(center)) {
                        PacketDistributor.sendToPlayer(player, new EvacPanelStatePayload(EvacPanelStatePayload.AVAILABLE,
                                0, EvacPanelStatePayload.NO_OPERATOR, center, 0, 0, 0, -1, 0));
                        AVAILABLE_TRACKED.put(player.getUUID(), center);
                    }
                } else {
                    AVAILABLE_TRACKED.remove(player.getUUID());
                }
            }
        }
        if (!refresh) return;

        LAST_OPEN.values().removeIf(last -> now - last >= SNAPSHOT_INTERVAL);
        AVAILABLE_TRACKED.keySet().removeIf(id -> server.getPlayerList().getPlayer(id) == null);
        for (Session session : SESSIONS.values())
            session.syncedViewers.removeIf(id -> server.getPlayerList().getPlayer(id) == null);
    }

    static void close(ServerPlayer player) {
        UUID id = player.getUUID();
        LAST_OPEN.remove(id);
        for (var iterator = SESSIONS.entrySet().iterator(); iterator.hasNext();) {
            var entry = iterator.next();
            Session session = entry.getValue();
            if (!session.operator.equals(id)) continue;
            iterator.remove();
            ServerLevel level = player.serverLevel().getServer().getLevel(entry.getKey());
            if (level != null) publish(level, session.closed());
            // A cross-world player is no longer in the closed session's viewer list.
            if (player.serverLevel() != level && player.connection.isAcceptingMessages()) {
                PacketDistributor.sendToPlayer(player, session.closed());
            }
            return;
        }
    }

    static void closeLevel(ServerLevel level) {
        Session session = SESSIONS.remove(level.dimension());
        if (session != null) publish(level, session.closed());
    }

    static void stop() {
        SESSIONS.clear();
        AVAILABLE_TRACKED.clear();
        LAST_OPEN.clear();
    }

    private static boolean validOperator(ServerPlayer player, Session session) {
        return session.center.equals(ExtractionServer.panelTarget(player, false))
                && EvacPanelAim.canOperate(player, session.center);
    }

    private static void publishSession(ServerLevel level, Session session, long now) {
        EvacPanelStatePayload state = session.snapshot(now);
        session.syncedViewers.clear();
        for (ServerPlayer viewer : level.players()) {
            if (viewer.connection.isAcceptingMessages() && (viewer.getUUID().equals(state.operator())
                    || viewer.distanceToSqr(state.center()) <= VIEW_DISTANCE_SQUARED)) {
                PacketDistributor.sendToPlayer(viewer, state);
                session.syncedViewers.add(viewer.getUUID());
            }
        }
    }

    private static void publish(ServerLevel level, EvacPanelStatePayload state) {
        for (ServerPlayer viewer : level.players()) {
            if (viewer.connection.isAcceptingMessages() && (viewer.getUUID().equals(state.operator())
                    || viewer.distanceToSqr(state.center()) <= VIEW_DISTANCE_SQUARED)) {
                PacketDistributor.sendToPlayer(viewer, state);
            }
        }
    }

    private static final class Session {
        final int id;
        final UUID operator;
        final Vec3 center;
        final Route route;
        final EvacPanelSequence sequence;
        long failureUntil;
        int gesture = -1;
        long gestureUntil;
        long inputTick = -1;
        int inputs;
        final Set<UUID> syncedViewers = new HashSet<>();

        Session(int id, UUID operator, Vec3 center, Route route, int sequence) {
            this.id = id;
            this.operator = operator;
            this.center = center;
            this.route = route;
            this.sequence = new EvacPanelSequence(sequence);
        }

        boolean acceptInput(long now) {
            if (now != inputTick) {
                inputTick = now;
                inputs = 0;
            }
            if (inputs >= INPUTS_PER_TICK) return false;
            inputs++;
            return true;
        }

        void press(int direction, long now) {
            gesture = direction;
            gestureUntil = now + GESTURE_TICKS;
            if (!sequence.press(direction)) failureUntil = now + ERROR_TICKS;
        }

        EvacPanelStatePayload snapshot(long now) {
            return new EvacPanelStatePayload(EvacPanelStatePayload.ACTIVE, id, operator, center,
                    sequence.encoded(), sequence.progress(), remaining(failureUntil, now), gesture, remaining(gestureUntil, now));
        }

        EvacPanelStatePayload closed() {
            return new EvacPanelStatePayload(EvacPanelStatePayload.CLOSED, id, operator, center, 0, 0, 0, -1, 0);
        }

        private static int remaining(long until, long now) {
            return (int) Math.max(0, until - now);
        }
    }
}
