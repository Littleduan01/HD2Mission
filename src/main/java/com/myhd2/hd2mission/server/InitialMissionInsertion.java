package com.myhd2.hd2mission.server;

import com.myhd2.hd2core.mission.MissionWorldLayout;
import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.launch.LaunchManifest;
import com.myhd2.hd2mission.entity.HellpodEntity;
import net.minecraft.network.protocol.game.ClientboundSetCameraPacket;
import com.myhd2.hd2mission.core.HellpodContext;
import com.myhd2.hd2mission.core.LandingPoint;
import com.myhd2.hd2mission.core.PlayerLifeState;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** First entry uses the shared Hellpod flight while the player remains a living mission member. */
final class InitialMissionInsertion {
    private static final String MISSION = "hd2mission:initial_drop_mission";
    private static final String RECOVERY = "hd2mission:initial_drop_recovery";
    private static final int PAD_READY_TICKS = 120;
    private static final Map<UUID, Entry> PENDING = new HashMap<>();
    private static final Map<UUID, Claim> ACTIVE = new HashMap<>();

    private record Entry(UUID missionId, ResourceKey<Level> world, LandingPoint pad, LandingPoint target,
                         long ready, long expires, boolean cinematic, boolean waiting,
                         long staggerTicks, boolean forceDrop) {}

    private record Claim(Entry entry, UUID podId, long launched) {}

    private InitialMissionInsertion() {}

    private static void releaseFilm(ServerPlayer player, Entry entry) {
        if (entry.cinematic() && entry.world().equals(player.serverLevel().dimension()))
            com.myhd2.hd2mission.network.TransferPayload.send(player, entry.missionId(), false);
    }

    static boolean locked(ServerPlayer player) {
        var entry = PENDING.get(player.getUUID());
        return inFlight(player) || (entry != null && entry.world().equals(player.level().dimension()));
    }

    static boolean inFlight(ServerPlayer player) {
        Claim claim = ACTIVE.get(player.getUUID());
        return claim != null && claim.entry().world().equals(player.serverLevel().dimension());
    }

    static void request(ServerPlayer player, MissionWorldLayout layout) {
        if (layout == null || !player.isAlive() || inFlight(player) || !livingMember(player)) return;
        CompoundTag data = persisted(player);
        boolean sameMission = layout.missionId().toString().equals(data.getString(MISSION));
        String pendingDrop = StarDeckBridge.profile(player, "pending_drop", null);
        boolean rejoinOrMidJoin = "REJOIN".equals(pendingDrop) || "MIDJOIN".equals(pendingDrop);
        if (rejoinOrMidJoin) StarDeckBridge.removeProfile(player, "pending_drop");
        if (sameMission && !data.getBoolean(RECOVERY) && !rejoinOrMidJoin) return;
        if (!sameMission && data.getBoolean(RECOVERY)) recoverPresentation(player);
        var feet = layout.dropZone().feet();
        var pad = new LandingPoint(feet.getX() + .5, feet.getY(), feet.getZ() + .5);
        long now = MissionLifeServer.now(player.getServer());
        if (PENDING.containsKey(player.getUUID())) return;

        if (rejoinOrMidJoin) {
            LandingPoint nearMate = pickTeammateDropTarget(player, layout, pad);
            warm(player, nearMate);
            long start = now + 15L;
            PENDING.put(player.getUUID(), new Entry(layout.missionId(), player.serverLevel().dimension(),
                    pad, nearMate, start, start + PAD_READY_TICKS - 1, false, false, 0L, true));
            HD2Mission.logger().info("[Launch] scheduled {} Hellpod drop-in for {} at ({},{})",
                    pendingDrop, player.getGameProfile().getName(), (int) nearMate.x(), (int) nearMate.z());
            return;
        }

        var raw = StarDeckBridge.value(player.serverLevel(), StarDeckBridge.Field.MANIFEST);
        var operation = layout.operation();
        var manifest = operation == null ? LaunchManifest.read(raw, layout.missionId(), player.getUUID())
                : LaunchManifest.operationMember(raw, layout.missionId(), layout.owner(), player.getUUID(),
                operation.layoutId(), operation.template(), operation.version(), operation.digest());
        if (operation != null && manifest == null) {
            // Mid-mission joiner admitted without a manifest row (fallback if pending_drop wasn't set yet).
            LandingPoint nearMate = pickTeammateDropTarget(player, layout, pad);
            warm(player, nearMate);
            long start = now + 15L;
            PENDING.put(player.getUUID(), new Entry(layout.missionId(), player.serverLevel().dimension(),
                    pad, nearMate, start, start + PAD_READY_TICKS - 1, false, false, 0L, true));
            return;
        }
        boolean cinematic = !sameMission && manifest != null;
        if (!sameMission && operation == null && manifest == null && raw != null)
            manifest = LaunchManifest.squad(raw, layout.missionId(), ExtractionWorldData.identity(player.serverLevel()));
        int slot = LaunchManifest.slotIndex(raw, player.getUUID());
        long staggerTicks = (!sameMission && slot > 0) ? slot * 7L : 0L;
        LandingPoint target = null;
        if (!sameMission && manifest != null && manifest.drop() != null) {
            var drop = manifest.insertion(raw);
            if (!layout.contains(drop.x() + .5, drop.z() + .5)) return;
            target = separateFromActiveTargets(player.serverLevel().dimension(), layout,
                    new LandingPoint(drop.x() + .5, pad.y(), drop.z() + .5));
            warm(player, target);
        }
        long start = now + (cinematic ? 120L : 1L) + staggerTicks;
        PENDING.put(player.getUUID(), new Entry(layout.missionId(), player.serverLevel().dimension(),
                pad, target, start, start + PAD_READY_TICKS - 1, cinematic, cinematic, staggerTicks, false));
    }

    private static LandingPoint pickTeammateDropTarget(ServerPlayer player, MissionWorldLayout layout, LandingPoint fallback) {
        ServerLevel level = player.serverLevel();
        var runtime = MissionLifeServer.peek(level);
        LandingPoint anchor = fallback;
        for (ServerPlayer mate : level.players()) {
            if (mate.getUUID().equals(player.getUUID()) || !mate.isAlive() || mate.isSpectator()) continue;
            if (runtime != null) {
                PlayerLifeState st = runtime.playerLifeState(mate.getUUID());
                if (st == null || !st.countsLiving()) continue;
            }
            double angle = (player.getUUID().hashCode() & 0xff) * (Math.PI * 2.0 / 256.0);
            double tx = Math.clamp(mate.getX() + Math.cos(angle) * 7.5, -248, 248);
            double tz = Math.clamp(mate.getZ() + Math.sin(angle) * 7.5, -248, 248);
            if (layout.contains(tx, tz)) {
                anchor = new LandingPoint(tx, mate.getY(), tz);
                break;
            }
        }
        return separateFromActiveTargets(level.dimension(), layout, anchor);
    }

    private static LandingPoint separateFromActiveTargets(ResourceKey<Level> world, MissionWorldLayout layout, LandingPoint base) {
        LandingPoint candidate = base;
        int[][] nudges = {{0, 0}, {8, 0}, {-8, 0}, {0, 8}, {0, -8}, {9, 9}, {-9, -9}};
        for (int[] n : nudges) {
            double cx = Math.clamp(base.x() + n[0], -250, 250);
            double cz = Math.clamp(base.z() + n[1], -250, 250);
            if (!layout.contains(cx, cz)) continue;
            if (!tooCloseToOtherPod(world, cx, cz)) {
                candidate = new LandingPoint(cx, base.y(), cz);
                break;
            }
        }
        return candidate;
    }

    private static boolean tooCloseToOtherPod(ResourceKey<Level> world, double x, double z) {
        for (Entry e : PENDING.values()) {
            if (e.world().equals(world) && e.target() != null) {
                double dx = e.target().x() - x, dz = e.target().z() - z;
                if (dx * dx + dz * dz < 25.0) return true;
            }
        }
        for (Claim c : ACTIVE.values()) {
            if (c.entry().world().equals(world) && c.entry().target() != null) {
                double dx = c.entry().target().x() - x, dz = c.entry().target().z() - z;
                if (dx * dx + dz * dz < 25.0) return true;
            }
        }
        return false;
    }

    // Expiring vanilla ticket loads the distant column (and 12-block search margin) before leaving the pad.
    private static void warm(ServerPlayer player, LandingPoint target) {
        var chunk=new net.minecraft.world.level.ChunkPos((int)Math.floor(target.x())>>4,(int)Math.floor(target.z())>>4);
        player.serverLevel().getChunkSource().addRegionTicket(
                net.minecraft.server.level.TicketType.POST_TELEPORT,chunk,4,player.getId());
    }

    static void worldLoaded(ServerPlayer player, UUID mission) {
        var entry = PENDING.get(player.getUUID());
        if (entry == null || !entry.waiting() || !entry.missionId().equals(mission)
                || !entry.world().equals(player.serverLevel().dimension())) return;
        long now = MissionLifeServer.now(player.getServer());
        long readyTick = now + 1L + entry.staggerTicks();
        PENDING.put(player.getUUID(), new Entry(mission, entry.world(), entry.pad(), entry.target(), readyTick,
                readyTick + PAD_READY_TICKS, true, false, entry.staggerTicks(), entry.forceDrop()));
        HD2Mission.logger().info("[Launch] client ready for initial drop {} (stagger={}t)", mission, entry.staggerTicks());
    }

    /** A camera packet sent before the client has the spawn bundle is discarded by vanilla. */
    static void tracked(ServerPlayer viewer, HellpodEntity pod) {
        var claim = ACTIVE.get(viewer.getUUID());
        if (claim == null || !claim.entry().cinematic() || viewer.getCamera()!=pod
                || !viewer.getUUID().equals(pod.occupantUuid())) return;
        viewer.connection.send(new ClientboundSetCameraPacket(pod));
        HD2Mission.logger().info("[Launch] tracked camera {}",pod.getId());
    }

    static void tick(ServerPlayer player) {
        UUID occupant = player.getUUID();
        Entry entry = PENDING.get(occupant);
        if (entry == null) {
            var claim=ACTIVE.get(occupant);
            if (claim != null && claim.entry().cinematic() && player.getCamera() instanceof HellpodEntity pod) {
                long age=MissionLifeServer.now(player.getServer())-claim.launched();
                // Hybrid tracking can begin in addFreshEntity, before setCamera. Bound the retries.
                if (age==3 || age==9) tracked(player,pod);
            }
            return;
        }
        ServerLevel level = player.serverLevel();
        if (!player.isAlive() || !entry.world().equals(level.dimension()) || !livingMember(player)) {
            PENDING.remove(occupant, entry);
            releaseFilm(player, entry);
            return;
        }
        long now = MissionLifeServer.now(level.getServer());
        if (now < entry.ready()) return;

        var runtime = MissionLifeServer.peek(level);
        var config = runtime.config();
        CompoundTag data = persisted(player);
        if (!entry.forceDrop() && entry.missionId().toString().equals(data.getString(MISSION))) {
            if (returnToPad(player, entry) || now >= entry.expires()) {
                recoverPresentation(player);
                PENDING.remove(occupant, entry);
                releaseFilm(player, entry);
            }
            return;
        }

        boolean selected=entry.target()!=null;
        if (selected && now==entry.ready()) warm(player,entry.target());
        var landing = selected
                ? MissionLandingSafety.selectedColumn(level,entry.target(),config.podSpawnAltitude(),!entry.cinematic())
                : MissionLandingSafety.insertionColumn(level,entry.pad(),config.safeLandingAttempts(),config.podSpawnAltitude());

        if (landing.isEmpty() && now < entry.expires()) return;
        if (landing.isEmpty() && selected) {
            // Bounded last-chance load of the player's chosen drop chunk + spiral fallback so
            // entering a mission always drops via Hellpod at (or right beside) the chosen point.
            int cx = (int) Math.floor(entry.target().x()) >> 4;
            int cz = (int) Math.floor(entry.target().z()) >> 4;
            level.getChunk(cx, cz);
            landing = MissionLandingSafety.selectedColumn(level, entry.target(), config.podSpawnAltitude(), !entry.cinematic())
                    .or(() -> MissionLandingSafety.insertionColumn(level, entry.target(), config.safeLandingAttempts(), config.podSpawnAltitude()))
                    .or(() -> MissionLandingSafety.insertionColumn(level, entry.pad(), config.safeLandingAttempts(), config.podSpawnAltitude()));
        }
        PENDING.remove(occupant, entry);
        data.putString(MISSION, entry.missionId().toString());
        if (landing.isEmpty()) {
            signalFirstLanding(level);
            releaseFilm(player, entry);
            HD2Mission.logger().warn("[HD2Mission] no initial drop column in {} for {}",
                    entry.world().location(), occupant);
            return;
        }

        if (selected) HD2Mission.logger().info("[Launch] initial target={} column={}",entry.target(),landing.get());
        UUID podId = UUID.randomUUID();
        Claim claim = new Claim(entry, podId,now);
        ACTIVE.put(occupant, claim);
        data.putBoolean(RECOVERY, true);
        try {
            player.setGameMode(GameType.SPECTATOR);
            if (!player.isSpectator()) throw new IllegalStateException("initial drop camera refused");
            HellpodService.launch(level, podId, occupant, landing.orElseThrow(), config.podSpawnAltitude(),
                    config.safeLandingAttempts(), config.podTimeoutTicks(), InsertionHellpodPayload.descriptor(podId));
        } catch (RuntimeException failure) {
            if (ACTIVE.remove(occupant, claim)) {
                returnToPad(player, entry);
                recoverPresentation(player);
                releaseFilm(player, entry);
            }
            HD2Mission.logger().warn("[HD2Mission] initial drop aborted in {} for {}: {}",
                    entry.world().location(), occupant, failure.toString());
        }
    }

    static ServerPlayer occupant(HellpodContext context) {
        Claim claim = ACTIVE.get(context.callerId());
        if (claim == null || !claim.podId().equals(context.podInstanceId())
                || !claim.podId().equals(context.descriptor().claimId())) return null;
        var server = ServerLifecycleHooks.getCurrentServer();
        if (server == null) return null;
        ServerPlayer player = server.getPlayerList().getPlayer(context.callerId());
        return player != null && player.isAlive() && claim.entry().world().equals(player.serverLevel().dimension())
                && livingMember(player) ? player : null;
    }

    /** D15 cross-API bridge: marks first passenger Hellpod touchdown via world PDC so HD2Game starts post-landing view ramp. */
    static void signalFirstLanding(ServerLevel level) {
        if (level == null) return;
        if (!"1".equals(StarDeckBridge.value(level, StarDeckBridge.Field.DROP_LANDED))) {
            StarDeckBridge.write(level, StarDeckBridge.Field.DROP_LANDED, "1");
        }
    }

    static void deployed(ServerPlayer player, HellpodContext context) {
        Claim claim = ACTIVE.get(player.getUUID());
        if (claim != null && claim.podId().equals(context.podInstanceId())) {
            ACTIVE.remove(player.getUUID(), claim);
            persisted(player).remove(RECOVERY);
            signalFirstLanding(player.serverLevel());
            releaseFilm(player, claim.entry());
        }
    }

    static void abort(HellpodContext context) {
        Claim claim = ACTIVE.get(context.callerId());
        if (claim == null || !claim.podId().equals(context.podInstanceId())) return;
        ServerPlayer player = occupant(context);
        ACTIVE.remove(context.callerId(), claim);
        if (player != null) {
            var pod = HellpodService.findPod(player.serverLevel(), context.podInstanceId());
            if (pod != null) pod.restoreSupport(player.serverLevel());
            returnToPad(player, claim.entry());
            recoverPresentation(player);
            signalFirstLanding(player.serverLevel());
            releaseFilm(player, claim.entry());
        }
    }

    static void leave(ServerPlayer player, ResourceKey<Level> world) {
        UUID occupant = player.getUUID();
        Entry pending = PENDING.get(occupant);
        if (pending != null && pending.world().equals(world)) PENDING.remove(occupant, pending);
        Claim claim = ACTIVE.get(occupant);
        if (claim == null || !claim.entry().world().equals(world)) return;
        ACTIVE.remove(occupant, claim);
        HellpodService.abort(player.getServer(), claim.podId());
        releaseCamera(player);
        // Keep RECOVERY until a subsequent login gets a loaded pad or arrives in another world.
    }

    static void recoverOutsideMission(ServerPlayer player) {
        if (readPersistent(player).getBoolean(RECOVERY)) recoverPresentation(player);
    }

    static void clearLevel(ResourceKey<Level> world) {
        PENDING.values().removeIf(entry -> entry.world().equals(world));
        ACTIVE.values().removeIf(claim -> claim.entry().world().equals(world));
    }

    static void clearAll() {
        PENDING.clear();
        ACTIVE.clear();
    }

    private static boolean livingMember(ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        var runtime = MissionLifeServer.peek(level);
        if (runtime == null || runtime.isSquadWiped()
                || !MissionLifeServer.belongsToMission(player.getUUID(), level.dimension())) return false;
        PlayerLifeState state = runtime.playerLifeState(player.getUUID());
        return state != null && state.countsLiving();
    }

    private static boolean returnToPad(ServerPlayer player, Entry entry) {
        ServerLevel level = player.serverLevel();
        if (!entry.world().equals(level.dimension())) return false;
        var pad = MissionLandingSafety.find(level, entry.pad(), 24, 0.0D);
        if (!pad.found()) return false;
        player.setCamera(player);
        LandingPoint point = pad.point();
        player.teleportTo(point.x(), point.y() + .25, point.z());
        return true;
    }

    private static void recoverPresentation(ServerPlayer player) {
        releaseCamera(player);
        persisted(player).remove(RECOVERY);
    }

    private static void releaseCamera(ServerPlayer player) {
        player.setCamera(player);
        player.setNoGravity(false);
        player.setInvulnerable(false);
        player.setGameMode(GameType.SURVIVAL);
        player.setDeltaMovement(Vec3.ZERO);
        player.fallDistance = 0.0F;
    }

    private static CompoundTag readPersistent(ServerPlayer player) {
        return player.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG);
    }

    static CompoundTag persisted(ServerPlayer player) {
        CompoundTag root = player.getPersistentData();
        if (!root.contains(Player.PERSISTED_NBT_TAG, Tag.TAG_COMPOUND)) {
            root.put(Player.PERSISTED_NBT_TAG, new CompoundTag());
        }
        return root.getCompound(Player.PERSISTED_NBT_TAG);
    }
}
