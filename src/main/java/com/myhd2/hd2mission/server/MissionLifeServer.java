package com.myhd2.hd2mission.server;

import com.myhd2.hd2core.mission.MissionWorldLayout;
import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.HD2MissionConfig;
import com.myhd2.hd2mission.core.LandingPoint;
import com.myhd2.hd2mission.launch.LaunchManifest;
import com.myhd2.hd2mission.core.MissionLifeConfig;
import com.myhd2.hd2mission.core.MissionLifeSnapshot;
import com.myhd2.hd2mission.core.MissionSquadRuntime;
import com.myhd2.hd2mission.core.PlayerLifeState;
import com.myhd2.hd2mission.core.ReinforcementDecision;

import com.myhd2.hd2weapons.stratagem.ReinforcementPoolEvent;
import com.myhd2.hd2weapons.stratagem.StratagemAvailabilityEvent;
import com.myhd2.hd2weapons.stratagem.StratagemRejectReason;
import com.myhd2.hd2weapons.stratagem.StratagemUtilityLandingEvent;
import com.myhd2.hd2weapons.stratagem.StratagemUtilityResolveEvent;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetCameraPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.portal.DimensionTransition;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * NeoForge/server adapter around the pure-JDK mission life runtime.
 *
 * <p>No long-lived ServerPlayer/ServerLevel/Entity reference is stored here. Runtime ownership is
 * keyed by ResourceKey and UUID; live objects are resolved from the server only at an event/tick.
 */
public final class MissionLifeServer {
    public static final ResourceLocation REINFORCE_ID =
            ResourceLocation.fromNamespaceAndPath("hd2weapons", "reinforce");
    private static final String MISSION_PREFIX = "mission_";

    private static final Map<ResourceKey<Level>, MissionSquadRuntime> RUNTIMES = new HashMap<>();
    private static final Map<UUID, ResourceKey<Level>> MEMBERSHIP = new HashMap<>();
    /** Mission deaths waiting for the next server tick's automatic respawn. */
    private static final java.util.Set<java.util.UUID> AUTO_RESPAWN_QUEUE =
            java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<>());
    private static final Map<UUID, LandingPoint> WAITING_ANCHORS = new HashMap<>();
    private static final Map<UUID, UUID> POD_BY_OCCUPANT = new HashMap<>();
    private static final Map<ResourceKey<Level>, Boolean> ORIGINAL_KEEP_INVENTORY = new HashMap<>();

    /** Bounded duplicate-event guard. Utility events are facts, but consumers must still be idempotent. */
    private static final LinkedHashMap<UUID, Boolean> CONSUMED_UTILITY_CALLS =
            new LinkedHashMap<>(128, 0.75F, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<UUID, Boolean> eldest) {
                    return size() > 1024;
                }
            };

    private MissionLifeServer() {}

    public static long now(MinecraftServer server) {
        return server == null ? 0L : server.overworld().getGameTime();
    }

    public static boolean awaitingInitialDrop(ServerPlayer player) {
        return InitialMissionInsertion.locked(player);
    }

    public static boolean isMissionWorld(ServerLevel level) {
        return level != null && level.dimension().location().getPath().startsWith(MISSION_PREFIX);
    }

    /**  #5: key-only variant for the leave-mission notification. */
    private static boolean isMissionWorldKey(ResourceKey<Level> key) {
        return key != null && key.location().getPath().startsWith(MISSION_PREFIX);
    }

    public static String missionKey(ServerLevel level) {
        return level.dimension().location().toString();
    }

    public static MissionSquadRuntime runtimeFor(ServerLevel level) {
        if (!isMissionWorld(level)) return null;
        return RUNTIMES.computeIfAbsent(level.dimension(), key -> {
            boolean oldKeep = level.getGameRules().getBoolean(GameRules.RULE_KEEPINVENTORY);
            ORIGINAL_KEEP_INVENTORY.put(key, oldKeep);
            if (!oldKeep) {
                level.getGameRules().getRule(GameRules.RULE_KEEPINVENTORY)
                        .set(true, level.getServer());
            }
            HD2Mission.logger().info(
                    "[HD2Mission] life runtime created for {} (mission-only keepInventory {} -> true)",
                    level.dimension().location(), oldKeep);
            return new MissionSquadRuntime(missionKey(level), null, HD2MissionConfig.snapshot(), now(level.getServer()));
        });
    }

    public static MissionSquadRuntime peek(ServerLevel level) {
        return level == null ? null : RUNTIMES.get(level.dimension());
    }

    /** Debug worlds and v1 retain their original admission. A v2 roster accepts frozen manifest members
     * plus friends explicitly admitted mid-mission by HD2Proxy/HD2Game via hd2game:mission_members. */
    private static boolean admitted(ServerLevel level, MissionWorldLayout layout, UUID player) {
        String raw = StarDeckBridge.value(level,StarDeckBridge.Field.MANIFEST);
        if (layout == null || layout.operation() == null) return !LaunchManifest.needsOperationLayout(raw);
        var operation = layout.operation();
        if (LaunchManifest.operationMember(raw,layout.missionId(),layout.owner(),player,
                operation.layoutId(),operation.template(),operation.version(),operation.digest()) != null) return true;
        String extra = StarDeckBridge.rawWorld(level, "hd2game:mission_members");
        if (extra != null && !extra.isEmpty()) {
            String target = player.toString();
            for (String token : extra.split(",")) {
                if (target.equals(token)) return true;
            }
        }
        return false;
    }

    public static void onPlayerEntered(ServerPlayer player) {
        if (player == null || !(player.level() instanceof ServerLevel level) || !isMissionWorld(level)) {
            return;
        }
        var layout = MissionWorldLayout.get(level);
        if (!admitted(level,layout,player.getUUID())) return;
        MissionSquadRuntime runtime = runtimeFor(level);
        MEMBERSHIP.put(player.getUUID(), level.dimension());
        runtime.registerPlayer(player.getUUID(), now(level.getServer()));
        PlayerLifeState state = runtime.playerLifeState(player.getUUID());
        if (state != null) MissionStats.enter(player);
        if (state != null && state.waitingForReinforcement()) {
            applyWaitingPresentation(player);
        } else if ((state == PlayerLifeState.ALIVE || state == PlayerLifeState.ALIVE_GRACE)
                && !InitialMissionInsertion.inFlight(player)) {
            // Game mode is otherwise a one-way latch: waiting sets SPECTATOR and only pod deployment
            // sets SURVIVAL again, while the game mode is persisted per backend in playerdata. A
            // player who left a mission while waiting (wipe → extract, logout) therefore re-entered
            // as a spectator while the runtime already counted them ALIVE — able to enter, unable to
            // play. Restore it on entry, which both the login and the dimension-change paths reach.
            player.setGameMode(GameType.SURVIVAL);
        }
        FieldMedic.enter(player, layout);
        LaunchServer.applyManifest(player, layout);
        refreshReinforceAvailability(level, runtime);
        sendHud(level.getServer(), runtime);
        InitialMissionInsertion.request(player, layout);
    }

    public static boolean onDeath(ServerPlayer player) {
        if (player == null || !(player.level() instanceof ServerLevel level) || !isMissionWorld(level)) {
            return false;
        }
        if (!admitted(level,MissionWorldLayout.get(level),player.getUUID())) return false;
        if (InitialMissionInsertion.inFlight(player)) {
            InitialMissionInsertion.leave(player, level.dimension());
            InitialMissionInsertion.recoverOutsideMission(player);
        }
        MissionSquadRuntime runtime = runtimeFor(level);
        MEMBERSHIP.put(player.getUUID(), level.dimension());
        WAITING_ANCHORS.put(player.getUUID(), waitingAnchor(level, player));
        boolean changed = runtime.onDeath(player.getUUID(), now(level.getServer()));
        if (changed) {
            int deathBlood = FieldMedic.bloodLevel(player);
            MissionStats.died(player);
            FieldMedic.died(player);
            EquipmentPodPayload.dropSupportOnDeath(player);
            SableRagdollBridge.spawnCorpse(player, deathBlood);
            // Let die() finish before the normal respawn path enters mission waiting.
            AUTO_RESPAWN_QUEUE.add(player.getUUID());
            refreshReinforceAvailability(level, runtime);
            sendHud(level.getServer(), runtime);
        }
        return changed;
    }

    public static DimensionTransition waitingRespawnTransition(ServerPlayer oldPlayer,
                                                               DimensionTransition original) {
        if (oldPlayer == null || oldPlayer.getServer() == null) return null;
        ResourceKey<Level> key = MEMBERSHIP.get(oldPlayer.getUUID());
        if (key == null) return null;
        ServerLevel level = oldPlayer.getServer().getLevel(key);
        MissionSquadRuntime runtime = level == null ? null : RUNTIMES.get(key);
        if (runtime == null || !isWaitingState(runtime.playerLifeState(oldPlayer.getUUID()))) {
            return null;
        }
        LandingPoint anchor = WAITING_ANCHORS.get(oldPlayer.getUUID());
        if (anchor == null) anchor = sharedSpawn(level);
        return new DimensionTransition(level,
                new Vec3(anchor.x(), anchor.y(), anchor.z()), Vec3.ZERO,
                oldPlayer.getYRot(), oldPlayer.getXRot(),
                original == null ? DimensionTransition.DO_NOTHING
                        : original.postDimensionTransition());
    }

    public static void onRespawn(ServerPlayer player) {
        if (player == null || player.getServer() == null) return;
        ResourceKey<Level> key = MEMBERSHIP.get(player.getUUID());
        if (key == null) return;
        MissionSquadRuntime runtime = RUNTIMES.get(key);
        if (runtime == null) return;
        if (isWaitingState(runtime.playerLifeState(player.getUUID()))) {
            applyWaitingPresentation(player);
        }
        ServerLevel level = player.getServer().getLevel(key);
        if (level != null) {
            refreshReinforceAvailability(level, runtime);
            sendHud(player.getServer(), runtime);
        }
    }

    public static void applyWaitingPresentation(ServerPlayer player) {
        if (player == null) return;
        player.setNoGravity(false);
        player.setInvulnerable(false);
        player.setGameMode(GameType.SPECTATOR);
        player.fallDistance = 0.0F;
        autoSpectateTeammate(player);
    }

    // ------------------------------------------------------------------
    //  #5: waiting players spectate living teammates.
    // A/D steps through them (SpectateSwitchPayload), Space nudges the survivors
    // (SquadNudgePayload -> action bar on the teammates). State flag to the client
    // via WaitingSpectatePayload so the edge listeners only run while waiting.
    // ------------------------------------------------------------------

    private static final Map<UUID, Long> LAST_NUDGE = new HashMap<>();
    private static final long NUDGE_COOLDOWN_TICKS = 40L;

    /** Drops the player into the first living teammate's view, if any teammate is alive. */
    private static void autoSpectateTeammate(ServerPlayer player) {
        MissionSquadRuntime runtime = teammateSpectateRuntime(player);
        if (runtime == null) return;
        ServerLevel level = player.serverLevel();
        java.util.UUID target = firstAliveTeammate(runtime, level, player.getUUID(), null, 1);
        if (target != null) {
            ServerPlayer mate = level.getServer().getPlayerList().getPlayer(target);
            if (mate != null && mate.level() == level) {
                player.setCamera(mate);
                notifyWaitingSpectate(player, true);
                return;
            }
        }
        notifyWaitingSpectate(player, false);
    }

    static void onTeammateTracked(ServerPlayer viewer, ServerPlayer teammate) {
        if (viewer.getCamera() != teammate || teammateSpectateRuntime(viewer) == null) return;
        // The client ignores camera packets for entities it has not received yet. NeoForge
        // fires StartTracking after sending the spawn bundle, so resend the camera packet here.
        viewer.connection.send(new ClientboundSetCameraPacket(teammate));
    }

    /**  #5: A/D while waiting — step through living teammates. */
    public static void spectateSwitch(ServerPlayer player, int direction) {
        MissionSquadRuntime runtime = teammateSpectateRuntime(player);
        if (runtime == null) return;
        ServerLevel level = player.serverLevel();
        Entity current = player.getCamera();
        java.util.UUID currentId = current instanceof net.minecraft.server.level.ServerPlayer mate
                && mate.level() == level ? mate.getUUID() : null;
        java.util.UUID next = firstAliveTeammate(runtime, level, player.getUUID(), currentId, direction);
        if (next == null) return;
        ServerPlayer mate = level.getServer().getPlayerList().getPlayer(next);
        if (mate != null && mate.level() == level) {
            // With only 1 surviving teammate, setCamera(mate) may be a no-op on the server while
            // A/D must still re-attach and confirm the client camera onto that sole teammate.
            player.setCamera(mate);
            player.connection.send(new ClientboundSetCameraPacket(mate));
            notifyWaitingSpectate(player, true);
        }
    }

    /**  #5: Space while waiting — action-bar nudge to every living teammate. */
    public static void squadNudge(ServerPlayer player) {
        MissionSquadRuntime runtime = teammateSpectateRuntime(player);
        if (runtime == null) return;
        MinecraftServer server = player.serverLevel().getServer();
        long now = now(server);
        Long last = LAST_NUDGE.get(player.getUUID());
        if (last != null && now - last < NUDGE_COOLDOWN_TICKS) return;
        LAST_NUDGE.put(player.getUUID(), now);
        String name = player.getName().getString();
        for (MissionLifeSnapshot.Player p : runtime.snapshot().players()) {
            if (!p.state().countsLiving() || !readyForPod(player.serverLevel(), p.playerId())) continue;
            ServerPlayer mate = server.getPlayerList().getPlayer(p.playerId());
            if (mate != null) {
                mate.displayClientMessage(net.minecraft.network.chat.Component.literal(
                        "[HD2] " + name + " 请求增援"), true);
            }
        }
    }

    private static MissionSquadRuntime teammateSpectateRuntime(ServerPlayer player) {
        if (player == null || !player.isSpectator()) return null;
        ServerLevel level = player.serverLevel();
        UUID playerId = player.getUUID();
        if (!belongsToMission(playerId, level.dimension())) return null;
        MissionSquadRuntime runtime = peek(level);
        PlayerLifeState state = runtime == null ? null : runtime.playerLifeState(playerId);
        return state != null && state.canSpectateTeammates() ? runtime : null;
    }

    /**
     * Nearest living teammate in {@code direction} (±1) around {@code excludeId}'s sorted
     * position; {@code null} excludeId picks the first. Deterministic order (sorted by UUID)
     * so A/D cycles the same list on both ends.
     */
    private static java.util.UUID firstAliveTeammate(MissionSquadRuntime runtime,
                                                     ServerLevel level,
                                                     java.util.UUID excludeId,
                                                     java.util.UUID currentId, int direction) {
        java.util.List<java.util.UUID> alive = new java.util.ArrayList<>();
        for (MissionLifeSnapshot.Player p : runtime.snapshot().players()) {
            if (p.state().countsLiving() && !p.playerId().equals(excludeId)
                    && readyForPod(level, p.playerId())) {
                alive.add(p.playerId());
            }
        }
        alive.sort(java.util.Comparator.comparing(java.util.UUID::toString));
        return pickCyclicTarget(alive, currentId, direction);
    }

    /** Pure cyclic target picker: with exactly 1 alive teammate it resolves that teammate for any A/D press. */
    static java.util.UUID pickCyclicTarget(java.util.List<java.util.UUID> sortedAlive,
                                           java.util.UUID currentId, int direction) {
        int size = sortedAlive.size();
        if (size == 0) return null;
        if (currentId == null) {
            return direction < 0 ? sortedAlive.get(size - 1) : sortedAlive.get(0);
        }
        int index = sortedAlive.indexOf(currentId);
        if (index < 0) return direction < 0 ? sortedAlive.get(size - 1) : sortedAlive.get(0);
        return sortedAlive.get((int) Math.floorMod((long) index + direction, (long) size));
    }

    /** Tells the client whether its A/D / Space listeners should be active. */
    private static void notifyWaitingSpectate(ServerPlayer player, boolean active) {
        player.connection.send(new net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket(
                new com.myhd2.hd2mission.network.WaitingSpectatePayload(active)));
    }

    /** Waiting ended (deployed/cleanup/left): release the camera and the client listeners. */
    public static void endWaitingSpectate(ServerPlayer player) {
        if (player == null) return;
        if (player.getCamera() != player && player.getCamera() instanceof ServerPlayer) {
            player.setCamera(player);
        }
        notifyWaitingSpectate(player, false);
        LAST_NUDGE.remove(player.getUUID());
    }

    public static void onLogout(ServerPlayer player) {
        if (player == null || player.getServer() == null) return;
        FieldMedic.leave(player, player.serverLevel().dimension(), true);
        MissionStats.leave(player.serverLevel().dimension(), player.getUUID());
        InitialMissionInsertion.leave(player, player.serverLevel().dimension());
        AUTO_RESPAWN_QUEUE.remove(player.getUUID());
        ResourceKey<Level> key = MEMBERSHIP.get(player.getUUID());
        if (key == null) return;
        MissionSquadRuntime runtime = RUNTIMES.get(key);
        ServerLevel level = player.getServer().getLevel(key);
        if (runtime != null) {
            runtime.onLogout(player.getUUID(), now(player.getServer()));
        }
        abortPhysicalPod(player.getServer(), player.getUUID());
        if (level != null && runtime != null) {
            refreshReinforceAvailability(level, runtime);
        }
        // Keep MEMBERSHIP: a reconnect to the same still-existing mission must not mint ALIVE.
    }

    public static void onChangedDimension(ServerPlayer player, ResourceKey<Level> from,
                                          ResourceKey<Level> to) {
        if (player == null || player.getServer() == null) return;
        MinecraftServer server = player.getServer();
        FieldMedic.leave(player, from, false);
        MissionStats.leave(from, player.getUUID());
        InitialMissionInsertion.leave(player, from);
        //  #5: leaving the mission world ends the waiting-spectate UX.
        if (isMissionWorldKey(from)) {
            endWaitingSpectate(player);
        }
        MissionSquadRuntime old = RUNTIMES.get(from);
        if (old != null) {
            old.onLogout(player.getUUID(), now(server));
            abortPhysicalPod(server, player.getUUID());
            ServerLevel oldLevel = server.getLevel(from);
            if (oldLevel != null) refreshReinforceAvailability(oldLevel, old);
        }
        MEMBERSHIP.remove(player.getUUID());
        WAITING_ANCHORS.remove(player.getUUID());

        ServerLevel destination = server.getLevel(to);
        if (destination != null && isMissionWorld(destination)) {
            onPlayerEntered(player);
        } else {
            InitialMissionInsertion.recoverOutsideMission(player);
        }
    }

    public static void onUtilityLanding(StratagemUtilityLandingEvent event) {
        if (!REINFORCE_ID.equals(event.stratagemId())) return;

        ServerLevel level = event.level();
        MissionSquadRuntime runtime = peek(level);
        // An existing waiter may become ready during call-in, and the pool may refill.
        if (runtime == null || !runtime.hasWaitingPlayer() || !readyForPod(level, event.callerId())) {
            event.reject(StratagemRejectReason.NO_VALID_TARGET);
        }
    }

    public static void onUtilityResolved(StratagemUtilityResolveEvent event) {
        if (event == null || !REINFORCE_ID.equals(event.stratagemId())
                || event.callInstanceId() == null || event.callerId() == null) return;
        if (CONSUMED_UTILITY_CALLS.putIfAbsent(event.callInstanceId(), Boolean.TRUE) != null) {
            return;
        }

        MinecraftServer server = net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer();
        if (server == null) return;
        ResourceLocation dim = ResourceLocation.tryParse(event.dimensionKey());
        if (dim == null) return;
        ResourceKey<Level> key = ResourceKey.create(Registries.DIMENSION, dim);
        ServerLevel level = server.getLevel(key);
        MissionSquadRuntime runtime = peek(level);
        ServerPlayer caller = server.getPlayerList().getPlayer(event.callerId());
        if (level == null || runtime == null || caller == null || caller.level() != level
                || !caller.isAlive() || runtime.playerLifeState(event.callerId()) != PlayerLifeState.ALIVE
                || runtime.reinforcementRemaining() <= 0 || !runtime.hasWaitingPlayer()) {
            event.reject(StratagemRejectReason.NO_VALID_TARGET);
            return;
        }

        LandingPoint beacon = new LandingPoint(event.x(), event.y(), event.z());
        LandingPoint launchAnchor = new LandingPoint(caller.getX(), caller.getY(), caller.getZ());
        boolean launched = false;
        for (UUID target : runtime.deadQueueSnapshot()) {
            if (runtime.reinforcementRemaining() == 0
                    || runtime.activePodCount() >= runtime.config().maxPendingReinforces()) break;
            if (!readyForPod(level, target)) continue;

            UUID podId = UUID.randomUUID();
            ReinforcementDecision decision = runtime.claimWaitingReinforcement(
                    event.callerId(), podId, event.gameTick(), target, id -> readyForPod(level, id));
            if (decision.accepted() && spawnClaimedPod(level, runtime, target, podId,
                    event.callerId(), beacon, launchAnchor, event.gameTick())) {
                launched = true;
            }
        }
        if (!launched) {
            event.reject(StratagemRejectReason.NO_VALID_TARGET);
        }
        reinforcementChanged(level, runtime);
    }

    private static boolean spawnClaimedPod(ServerLevel level, MissionSquadRuntime runtime,
                                           UUID occupant, UUID podId, UUID caller, LandingPoint anchor,
                                           LandingPoint launchAnchor, long now) {
        try {
            var pod = HellpodService.launch(level, podId, caller, anchor, runtime.config().podSpawnAltitude(),
                    runtime.config().safeLandingAttempts(), runtime.config().podTimeoutTicks(),
                    ReinforcementHellpodPayload.descriptor(occupant, podId), launchAnchor);
            HD2Mission.logger().info(
                    "[HD2Mission] reinforcement payload claim={} occupant={} launched from {} toward {}",
                    podId, occupant, pod.position(), anchor);
            return true;
        } catch (RuntimeException ex) {
            runtime.abortPod(occupant, now);
            HD2Mission.logger().error("[HD2Mission] pod launch failed claim={}: {}", podId, ex.toString());
            return false;
        }
    }

    public static boolean belongsToMission(UUID player, ResourceKey<Level> dimension) {
        return dimension.equals(MEMBERSHIP.get(player));
    }
    private static boolean readyForPod(ServerLevel level, UUID target) {
        ServerPlayer player = level.getServer().getPlayerList().getPlayer(target);
        return player != null && player.isAlive() && player.level() == level
                && belongsToMission(target, level.dimension());
    }
    public static void trackReinforcementPod(UUID occupant, UUID podId) {
        POD_BY_OCCUPANT.put(occupant, podId);
    }
    public static void forgetReinforcementPod(UUID occupant, UUID podId) {
        POD_BY_OCCUPANT.remove(occupant, podId);
    }
    public static void clearWaitingAnchor(UUID occupant) { WAITING_ANCHORS.remove(occupant); }
    public static void reinforcementChanged(ServerLevel level, MissionSquadRuntime runtime) {
        refreshReinforceAvailability(level, runtime);
        sendHud(level.getServer(), runtime);
    }

    public static void tick(MinecraftServer server) {
        if (server == null || RUNTIMES.isEmpty()) return;
        long now = now(server);

        // Automatic mission respawn runs once, after the normal death processing finishes.
        if (!AUTO_RESPAWN_QUEUE.isEmpty()) {
            for (java.util.UUID uuid : java.util.List.copyOf(AUTO_RESPAWN_QUEUE)) {
                AUTO_RESPAWN_QUEUE.remove(uuid);
                ServerPlayer pending = server.getPlayerList().getPlayer(uuid);
                if (pending == null || !pending.isDeadOrDying()) continue;
                ServerLevel level = pending.serverLevel();
                MissionSquadRuntime runtime = peek(level);
                PlayerLifeState state = runtime == null ? null : runtime.playerLifeState(uuid);
                if (belongsToMission(uuid, level.dimension())
                        && state != null && state.canSpectateTeammates()) {
                    pending.connection.handleClientCommand(
                            new net.minecraft.network.protocol.game.ServerboundClientCommandPacket(
                                    net.minecraft.network.protocol.game.ServerboundClientCommandPacket.Action.PERFORM_RESPAWN));
                }
            }
        }

        for (Map.Entry<ResourceKey<Level>, MissionSquadRuntime> entry :
                List.copyOf(RUNTIMES.entrySet())) {
            ServerLevel level = server.getLevel(entry.getKey());
            MissionSquadRuntime runtime = entry.getValue();
            if (level == null) {
                // The mission world is gone. On this hybrid a world deleted through Bukkit's
                // unloadWorld does not fire LevelEvent.Unload, so this tick check is the backstop -
                // the same one HD2Objectives and HD2Enemies already carry. Without it the runtime
                // would hold its squad, pool and keepInventory record for the life of the server.
                cleanupOrphanedRuntime(server, entry.getKey());
                continue;
            }

            boolean previouslyWiped = runtime.isSquadWiped();
            MissionSquadRuntime.TickDecision decision = runtime.tick(now);
            if (decision.wipeConfirmed() && !previouslyWiped) ExtractionServer.squadWiped(level, now);
            for (UUID timedOut : decision.timedOutPods()) {
                abortPhysicalPod(server, timedOut);
            }
            if (decision.supplyReplenished()) {
                //  #7: broadcast the replenished pool (availability + HUD).
                reinforcementChanged(level, runtime);
            }
            if (decision.emergencyReinforceDue()) {
                UUID podId = UUID.randomUUID();
                ReinforcementDecision claim =
                        runtime.claimReinforcement(null, podId, now, true,
                                target -> readyForPod(level, target));
                if (claim.accepted()) {
                    LandingPoint deathAnchor = WAITING_ANCHORS.getOrDefault(claim.occupantUuid(),
                            sharedSpawn(level));
                    LandingPoint anchor = nearbyDeathDrop(level, deathAnchor,
                            runtime.config().podSpawnAltitude());
                    spawnClaimedPod(level, runtime, claim.occupantUuid(), podId, null, anchor, null, now);
                    reinforcementChanged(level, runtime);
                }
            }
            if (now % 20L == 0L) {
                // Availability does not only change on events: a player moves ALIVE_GRACE -> ALIVE
                // inside runtime.tick() above, and a living teammate has to learn that Reinforce
                // became callable at that moment. Without this refresh the rescued player could never
                // call it again for whoever is still waiting (found in live play 2026-10-05).
                refreshReinforceAvailability(level, runtime);
                sendHud(server, runtime);
            }
        }
    }

    public static boolean hasSpawnProtection(UUID playerId) {
        if (playerId == null) return false;
        ResourceKey<Level> key = MEMBERSHIP.get(playerId);
        MissionSquadRuntime runtime = key == null ? null : RUNTIMES.get(key);
        return runtime != null && runtime.playerLifeState(playerId) == PlayerLifeState.ALIVE_GRACE;
    }

    public static void cleanupLevel(ServerLevel level) {
        if (level == null) return;
        ResourceKey<Level> key = level.dimension();
        FieldMedic.cleanup(level);
        MissionStats.cleanup(key);
        HellpodService.cleanupLevel(level);
        InitialMissionInsertion.clearLevel(key);
        EquipmentPodPayload.clearLevelMarkers(key);
        MissionSquadRuntime runtime = RUNTIMES.remove(key);
        if (runtime == null) return;

        for (MissionLifeSnapshot.Player player : runtime.snapshot().players()) {
            UUID id = player.playerId();
            abortPhysicalPod(level.getServer(), id);
            MEMBERSHIP.remove(id);
            WAITING_ANCHORS.remove(id);
            NeoForge.EVENT_BUS.post(new StratagemAvailabilityEvent(id, REINFORCE_ID, false));
        }
        Boolean original = ORIGINAL_KEEP_INVENTORY.remove(key);
        if (original != null) {
            level.getGameRules().getRule(GameRules.RULE_KEEPINVENTORY)
                    .set(original, level.getServer());
        }
        runtime.cleanup();
        HD2Mission.logger().info("[HD2Mission] cleaned mission life runtime for {}",
                key.location());
    }

    /**
     * Backstop for a mission world deleted without ever firing {@code LevelEvent.Unload}.
     *
     * <p>No {@link ServerLevel} exists here, so nothing can be restored on it: the keepInventory
     * original is dropped rather than applied (the level that stored the rule is gone), and pods are
     * dropped from the registry instead of aborted (their entities died with the level). Everything
     * keyed by the dead dimension or by its players is released and REINFORCE availability is
     * withdrawn. The remaining-runtime count is logged so cleanup zero is checkable from the log.
     */
    public static void cleanupOrphanedRuntime(MinecraftServer server, ResourceKey<Level> key) {
        if (key == null) return;
        HellpodService.dropLevel(key);
        MissionStats.cleanup(key);
        InitialMissionInsertion.clearLevel(key);
        EquipmentPodPayload.clearLevelMarkers(key);
        MissionSquadRuntime runtime = RUNTIMES.remove(key);
        ORIGINAL_KEEP_INVENTORY.remove(key);
        if (runtime == null) return;

        for (MissionLifeSnapshot.Player player : runtime.snapshot().players()) {
            UUID id = player.playerId();
            POD_BY_OCCUPANT.remove(id);
            MEMBERSHIP.remove(id);
            WAITING_ANCHORS.remove(id);
            NeoForge.EVENT_BUS.post(new StratagemAvailabilityEvent(id, REINFORCE_ID, false));
        }
        runtime.cleanup();
        HD2Mission.logger().info(
                "[HD2Mission] released orphaned mission life runtime for {} (level gone; {} runtime(s) left)",
                key.location(), RUNTIMES.size());
    }

    public static void clearAll(MinecraftServer server) {
        FieldMedic.reset();
        MissionStats.reset();
        HellpodService.clearAll(server);
        InitialMissionInsertion.clearAll();
        EquipmentPodPayload.clearAllMarkers();
        if (server != null) {
            for (ResourceKey<Level> key : List.copyOf(RUNTIMES.keySet())) {
                ServerLevel level = server.getLevel(key);
                if (level != null) cleanupLevel(level);
            }
        }
        RUNTIMES.clear();
        MEMBERSHIP.clear();
        AUTO_RESPAWN_QUEUE.clear();
        WAITING_ANCHORS.clear();
        POD_BY_OCCUPANT.clear();
        ORIGINAL_KEEP_INVENTORY.clear();
        CONSUMED_UTILITY_CALLS.clear();
    }

    public static MissionSquadRuntime runtimeForPlayer(UUID playerId) {
        ResourceKey<Level> key = MEMBERSHIP.get(playerId);
        return key == null ? null : RUNTIMES.get(key);
    }

    public static ReinforcementDecision debugAutoReinforce(ServerLevel level) {
        MissionSquadRuntime runtime = peek(level);
        if (runtime == null) {
            return new ReinforcementDecision(ReinforcementDecision.Status.INVALID_STATE, null, 0);
        }
        long now = now(level.getServer());
        UUID podId = UUID.randomUUID();
        ReinforcementDecision claim = runtime.claimReinforcement(null, podId, now, true,
                target -> readyForPod(level, target));
        if (claim.accepted()) {
            LandingPoint anchor = WAITING_ANCHORS.getOrDefault(claim.occupantUuid(),
                    sharedSpawn(level));
            spawnClaimedPod(level, runtime, claim.occupantUuid(), podId, null, anchor, null, now);
            reinforcementChanged(level, runtime);
        }
        return claim;
    }

    public static boolean debugAbortPod(ServerLevel level, UUID podId) {
        return podId != null && HellpodService.abortInLevel(level, podId);
    }

    public static String statusLine(MissionSquadRuntime runtime) {
        if (runtime == null) return "no mission runtime";
        MissionLifeSnapshot s = runtime.snapshot();
        return "mission=" + s.missionKey() + " life=" + s.missionLifeState()
                + " reinforcements=" + s.reinforcementRemaining()
                + " living=" + s.livingCount() + " waiting=" + s.waitingCount()
                + " pods=" + s.podInboundCount();
    }

    private static void refreshReinforceAvailability(ServerLevel level,
                                                     MissionSquadRuntime runtime) {
        MissionLifeSnapshot snapshot = runtime.snapshot();
        long now = now(level.getServer());
        long supplyRemaining = runtime.supplyReplenishRemainingTicks(now);
        long supplyDueTick = supplyRemaining > 0L ? now + supplyRemaining : -1L;
        for (MissionLifeSnapshot.Player p : snapshot.players()) {
            //  #2/#3: reinforce is always listed while on a mission (the player
            // may dial and throw it even while everyone is alive; an invalid throw is answered
            // by the HUD's reject feedback). ReinforcementPoolEvent supplies the count and supply
            // deadline for the stratagem panel.
            NeoForge.EVENT_BUS.post(
                    new StratagemAvailabilityEvent(p.playerId(), REINFORCE_ID, true));
            NeoForge.EVENT_BUS.post(new ReinforcementPoolEvent(p.playerId(),
                    snapshot.reinforcementRemaining(), runtime.reinforcementInitial(), supplyDueTick));
        }
    }

    private static void sendHud(MinecraftServer server, MissionSquadRuntime runtime) {
        MissionLifeSnapshot s = runtime.snapshot();
        for (MissionLifeSnapshot.Player p : s.players()) {
            if (p.state() == PlayerLifeState.LEFT_MISSION) continue;
            ServerPlayer player = server.getPlayerList().getPlayer(p.playerId());
            if (player == null) continue;
            ResourceKey<Level> key = MEMBERSHIP.get(p.playerId());
            if (key == null || !missionKey(player.serverLevel()).equals(s.missionKey())) continue;

            boolean spectating = false;
            if (!s.wiped() && p.state().canSpectateTeammates()
                    && player.isAlive() && player.isSpectator()) {
                if (!hasTeammateCamera(player, runtime) && s.livingCount() > 0) {
                    autoSpectateTeammate(player);
                }
                spectating = hasTeammateCamera(player, runtime);
                // sendHud runs once per second per runtime: keep client MissionSpectateClient.active
                // self-healing (e.g. WaitingSpectatePayload(true) dropped during cross-world switch).
                if (spectating) notifyWaitingSpectate(player, true);
            }
            String status = s.wiped() ? "SQUAD WIPED" : switch (p.state()) {
                case DEAD_WAITING, REINFORCE_QUEUED -> spectating
                        ? "A/D 切换队友 · 空格催促增援" : "等待增援";
                case POD_INBOUND, DEPLOYING -> "Hellpod inbound";
                case ALIVE, ALIVE_GRACE, LEFT_MISSION -> "";
            };
            if (!status.isEmpty()) {
                player.displayClientMessage(Component.literal(status)
                        .withStyle(s.wiped() ? ChatFormatting.RED
                                : spectating ? ChatFormatting.GRAY : ChatFormatting.YELLOW), true);
            }
        }
    }

    private static boolean hasTeammateCamera(ServerPlayer viewer, MissionSquadRuntime runtime) {
        if (!(viewer.getCamera() instanceof ServerPlayer teammate) || teammate == viewer) return false;
        UUID teammateId = teammate.getUUID();
        PlayerLifeState state = runtime.playerLifeState(teammateId);
        return state != null && state.countsLiving() && readyForPod(viewer.serverLevel(), teammateId);
    }

    private static void abortPhysicalPod(MinecraftServer server, UUID occupant) {
        UUID podId = POD_BY_OCCUPANT.remove(occupant);
        if (podId != null) HellpodService.abort(server, podId);
    }

    private static boolean isWaitingState(PlayerLifeState state) {
        return state != null && state.waitingForReinforcement();
    }

    /**
     * 等待增援的锚点（重生位置 / 增援舱落点）。死在边界外时回落到世界出生点 —— 否则
     * 重生与增援舱都落在界外，玩家被释放后立刻再次触发越界倒计时被判叛徒。
     */
    private static LandingPoint waitingAnchor(ServerLevel level, ServerPlayer player) {
        var layout = MissionWorldLayout.get(level);
        if (layout == null || layout.contains(player.getX(), player.getZ())) {
            return new LandingPoint(player.getX(), player.getY(), player.getZ());
        }
        return sharedSpawn(level);
    }

    /**
     * Solo/emergency respawn drops around the death spot (6–12 blocks away) instead of directly
     * on the exact tile/enemy that killed the player, keeping dropped slot-3 gear nearby.
     */
    private static LandingPoint nearbyDeathDrop(ServerLevel level, LandingPoint death, double altitude) {
        var layout = MissionWorldLayout.get(level);
        double baseAngle = level.random.nextDouble() * Math.PI * 2.0D;
        int[] radii = {8, 12, 6};
        for (int r : radii) {
            for (int i = 0; i < 12; i++) {
                double angle = baseAngle + i * (Math.PI * 2.0D / 12.0D);
                double x = death.x() + Math.cos(angle) * r;
                double z = death.z() + Math.sin(angle) * r;
                if (layout != null && !layout.contains(x, z)) continue;
                try {
                    LandingPoint surface = MissionLandingSafety.directSurface(
                            level, new LandingPoint(x, death.y(), z));
                    if (MissionLandingSafety.isSafe(level, surface, altitude)) {
                        return surface;
                    }
                } catch (RuntimeException ignored) {
                    // Chunk unavailable or column unsafe — try next angle.
                }
            }
        }
        return death;
    }

    private static LandingPoint sharedSpawn(ServerLevel level) {
        var pos = level.getSharedSpawnPos();
        return new LandingPoint(pos.getX() + 0.5D, pos.getY() + 1.0D, pos.getZ() + 0.5D);
    }
}
