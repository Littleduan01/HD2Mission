package com.myhd2.hd2mission.server;

import com.myhd2.hd2mission.core.*;
import com.myhd2.hd2mission.entity.HellpodEntity;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

/** Registers payload factories and tracks every pod until its shell is removed. No live references. */
public final class HellpodService {
    private static final HellpodPayloadRegistry TYPES = new HellpodPayloadRegistry();
    private static final Map<UUID, PodReference> PODS = new HashMap<>();
    private static final int MAX_ACTIVE_PODS = 64;
    static {
        registerPayload(ReinforcementHellpodPayload.TYPE, ReinforcementHellpodPayload::new);
        registerPayload(InsertionHellpodPayload.TYPE, InsertionHellpodPayload::new);
        registerPayload(SupplyPayload.TYPE, SupplyPayload::new);
        registerPayload(EquipmentPodPayload.TYPE, EquipmentPodPayload::new);
    }
    private HellpodService() {}

    public static void registerPayload(String type, Supplier<? extends HellpodPayload> factory) {
        TYPES.register(type, factory);
    }

    public static HellpodEntity launch(ServerLevel level, UUID podId, UUID caller,
                                       LandingPoint anchor, double altitude, int attempts,
                                       long timeoutTicks, HellpodPayloadDescriptor descriptor) {
        return launch(level, podId, caller, anchor, altitude, attempts, timeoutTicks, descriptor, null);
    }

    public static HellpodEntity launch(ServerLevel level, UUID podId, UUID caller,
                                       LandingPoint anchor, double altitude, int attempts,
                                       long timeoutTicks, HellpodPayloadDescriptor descriptor,
                                       LandingPoint launchAnchor) {
        if (!level.getServer().isSameThread()) throw new IllegalStateException("pod launch must run on server thread");
        if (attempts < 1 || attempts > 128 || timeoutTicks < 20 || timeoutTicks > 3600
                || !Double.isFinite(altitude) || altitude < 8 || altitude > 512) {
            throw new IllegalArgumentException("unbounded pod launch parameters");
        }
        if (PODS.size() >= MAX_ACTIVE_PODS || PODS.containsKey(podId)) {
            throw new IllegalStateException("active pod cap or duplicate pod id");
        }
        // The beacon remains the target even when the high launch position is offset.
        LandingPoint landing = MissionLandingSafety.directSurface(level, anchor);
        LandingPoint spawn = launchAnchor == null
                ? new LandingPoint(landing.x(), MissionLandingSafety.spawnY(level, landing, altitude), landing.z())
                : MissionLandingSafety.findSeparatedPodLaunch(level, launchAnchor, landing, altitude, attempts)
                        .orElseThrow(() -> new IllegalStateException("no clear high pod launch position"));
        HellpodPayload payload = TYPES.create(descriptor.typeId());
        long now = MissionLifeServer.now(level.getServer());
        HellpodContext context = new HellpodContext(podId, caller, level.dimension().location().toString(),
                landing, now, now, descriptor);
        // Supply and equipment shells stay deployed for the whole mission (no 60 s cleanup).
        boolean persistent = SupplyPayload.TYPE.equals(descriptor.typeId())
                || EquipmentPodPayload.TYPE.equals(descriptor.typeId()) || FieldOrders.TYPE.equals(descriptor.typeId());
        HellpodLifecycle lifecycle = new HellpodLifecycle(payload, context, now + timeoutTicks,
                persistent ? Long.MAX_VALUE : HellpodLifecycle.CLEANUP_DELAY_TICKS);
        if (!lifecycle.validate(now)) throw new IllegalStateException(lifecycle.failure());
        HellpodEntity pod = HellpodEntity.create(level, context, lifecycle, spawn);
        try {
            if (!level.addFreshEntity(pod)) throw new IllegalStateException("addFreshEntity refused pod");
            PODS.put(podId, new PodReference(level.dimension(), pod.getUUID()));
            if (!lifecycle.spawned(now)) throw new IllegalStateException(lifecycle.failure());
            pod.syncLifecycle();
            UUID passenger = pod.occupantUuid();
            var player = passenger == null ? null : level.getServer().getPlayerList().getPlayer(passenger);
            if (player != null && player.isSpectator() && player.level() == level)
                player.setCamera(pod);
            return pod;
        } catch (RuntimeException ex) {
            pod.abort();
            throw ex;
        }
    }

    /** C2S requests are intent only; the current server claim determines the controlled pod. */
    public static void steer(net.minecraft.server.level.ServerPlayer player, int mask, float yaw) {
        if (player == null || !MissionLifeServer.isMissionWorld((ServerLevel) player.level())
                || mask < 0 || mask > 15 || !Float.isFinite(yaw)) return;
        for (PodReference ref : List.copyOf(PODS.values())) {
            if (ref.dimension() != player.level().dimension()) continue;
            var entity = ((ServerLevel) player.level()).getEntity(ref.entityId());
            if (entity instanceof HellpodEntity pod && pod.podState().descending()
                    && player.getUUID().equals(pod.occupantUuid())) {
                pod.acceptSteering(player, mask, yaw);
                return;
            }
        }
    }

    /** 按 podInstanceId 解析活跃舱实体（同维度）。deploy 回填支撑柱等 payload 侧干预用。 */
    public static HellpodEntity findPod(ServerLevel level, UUID podInstanceId) {
        PodReference ref = podInstanceId == null ? null : PODS.get(podInstanceId);
        if (ref == null || !ref.dimension().equals(level.dimension())) return null;
        return level.getEntity(ref.entityId()) instanceof HellpodEntity pod ? pod : null;
    }

    static boolean canReleasePlayer(ServerLevel level, HellpodContext context, ServerPlayer player) {
        HellpodEntity pod = findPod(level, context.podInstanceId());
        if (pod != null) pod.restoreSupport(level);
        return player != null && player.isAlive() && player.level() == level
                && MissionLandingSafety.canRelease(level, player, context.target());
    }

    static boolean releasePlayer(ServerPlayer player, LandingPoint landing) {
        player.teleportTo(landing.x(), landing.y() + 0.25D, landing.z());
        player.setNoGravity(false);
        player.setInvulnerable(false);
        player.setGameMode(GameType.SURVIVAL);
        player.fallDistance = 0.0F;
        return player.gameMode.getGameModeForPlayer() == GameType.SURVIVAL;
    }

    public static void abort(MinecraftServer server, UUID podId) {
        PodReference ref = PODS.get(podId);
        if (ref == null) return;
        ServerLevel level = server == null ? null : server.getLevel(ref.dimension());
        if (level != null && level.getEntity(ref.entityId()) instanceof HellpodEntity pod) pod.abort();
        PODS.remove(podId);
    }

    public static void cleanupLevel(ServerLevel level) {
        SupplyPayload.forget(level.dimension());
        for (Map.Entry<UUID, PodReference> entry : List.copyOf(PODS.entrySet())) {
            if (entry.getValue().dimension().equals(level.dimension())) abort(level.getServer(), entry.getKey());
        }
    }

    /**
     * Registry-only drop for a level that is already gone: there is no {@link ServerLevel} left to
     * resolve entities from, but the pod entries it left behind must not outlive it.
     */
    public static void dropLevel(ResourceKey<Level> dimension) {
        SupplyPayload.forget(dimension);
        if (dimension == null) return;
        for (Map.Entry<UUID, PodReference> entry : List.copyOf(PODS.entrySet())) {
            if (entry.getValue().dimension().equals(dimension)) PODS.remove(entry.getKey());
        }
    }
    public static boolean abortInLevel(ServerLevel level, UUID podId) {
        PodReference ref = PODS.get(podId);
        if (ref == null || !ref.dimension().equals(level.dimension())) return false;
        abort(level.getServer(), podId);
        return true;
    }
    public static List<String> describePods(ServerLevel level) {
        return PODS.entrySet().stream().filter(e -> e.getValue().dimension().equals(level.dimension()))
                .sorted(Map.Entry.comparingByKey()).map(e -> {
                    var entity = level.getEntity(e.getValue().entityId());
                    String state = entity instanceof HellpodEntity pod ? pod.podState().name() : "REMOVING";
                    return e.getKey() + " state=" + state;
                }).toList();
    }
    public static int activePods(ServerLevel level) {
        return (int) PODS.values().stream().filter(p -> p.dimension().equals(level.dimension())).count();
    }
    public static void clearAll(MinecraftServer server) {
        for (UUID id : List.copyOf(PODS.keySet())) abort(server, id);
        PODS.clear();
    }
    public static void removed(UUID podId, UUID entityId) {
        PodReference ref = PODS.get(podId);
        if (ref != null && ref.entityId().equals(entityId)) PODS.remove(podId);
    }
    public static int activePods() { return PODS.size(); }
    private record PodReference(ResourceKey<Level> dimension, UUID entityId) {}
}
