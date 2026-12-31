package com.myhd2.hd2mission.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The single authority for one mission world's squad life state.
 *
 * <p>Pure JDK by design: no ServerPlayer, ServerLevel, Entity, Chunk or network object is retained.
 * The NeoForge adapter resolves live objects only when it has to present or execute a decision.
 */
public final class MissionSquadRuntime {
    private final String missionKey;
    private final UUID canonicalMissionId;
    private final MissionLifeConfig config;
    private final ReinforcementPool reinforcementPool;
    private final DeadQueue deadQueue = new DeadQueue();
    private final Map<UUID, PlayerLifeState> playerStates = new HashMap<>();
    private final Map<UUID, PlayerLifeState> resumeStates = new HashMap<>();
    private final Map<UUID, Long> graceUntil = new HashMap<>();
    private final Map<UUID, ActivePod> podsByOccupant = new HashMap<>();
    private final Set<UUID> everJoined = new HashSet<>();
    private final MissionLifeMetrics metrics = new MissionLifeMetrics();
    private final long createdTick;

    private MissionLifeState missionLifeState = MissionLifeState.ACTIVE;
    private long allDownSince = -1L;
    private long autoReinforceDue = -1L;
    /**  #7: supply clock due tick, or -1 when idle/cancelled. */
    private long supplyDue = -1L;
    private long wipeConfirmDue = -1L;

    public MissionSquadRuntime(String missionKey, UUID canonicalMissionId,
                               MissionLifeConfig config, long createdTick) {
        if (missionKey == null || missionKey.isBlank()) {
            throw new IllegalArgumentException("missionKey is blank");
        }
        this.missionKey = missionKey;
        this.canonicalMissionId = canonicalMissionId;
        this.config = config == null ? MissionLifeConfig.pocDefaults() : config;
        this.createdTick = createdTick;
        this.reinforcementPool = new ReinforcementPool(this.config.baseReinforcements());
    }

    public String missionKey() { return missionKey; }
    public UUID canonicalMissionId() { return canonicalMissionId; }
    public long createdTick() { return createdTick; }
    public MissionLifeConfig config() { return config; }
    public MissionLifeState missionLifeState() { return missionLifeState; }
    public int reinforcementRemaining() { return reinforcementPool.remaining(); }
    public long supplyReplenishRemainingTicks(long now) { return Math.max(0L, supplyDue - now); }
    public int initialReinforcementPool() { return reinforcementPool.initial(); }
    public int activePodCount() { return podsByOccupant.size(); }
    public int queuedCount() { return deadQueue.size(); }

    /** Debug/acceptance command support. Production gameplay must use claims, never this setter. */
    public void debugSetReinforcements(int value, long now) {
        reinforcementPool.setRemainingDebug(value);
        recomputeMissionState(now);
    }

    public List<ActivePod> activePodsSnapshot() {
        return List.copyOf(podsByOccupant.values());
    }
    public MissionLifeMetrics metrics() { return metrics; }

    /**
     * Registers a player as a member. A UUID contributes its per-player reinforcement allocation
     * only once for this mission, so reconnecting cannot mint extra lives.
     */
    public boolean registerPlayer(UUID playerId, long now) {
        if (!config.enabled() || playerId == null || missionLifeState == MissionLifeState.CLEANUP
                || missionLifeState == MissionLifeState.WIPE_CONFIRMED) {
            return false;
        }
        boolean first = everJoined.add(playerId);
        if (first) {
            reinforcementPool.addInitial(config.reinforcementsPerPlayer());
        }

        PlayerLifeState current = playerStates.get(playerId);
        if (current == null) {
            playerStates.put(playerId, PlayerLifeState.ALIVE);
            recomputeMissionState(now);
            return true;
        }
        if (current == PlayerLifeState.LEFT_MISSION) {
            PlayerLifeState resume = resumeStates.remove(playerId);
            if (resume == null) resume = PlayerLifeState.ALIVE;
            if (resume == PlayerLifeState.POD_INBOUND || resume == PlayerLifeState.DEPLOYING) {
                // A pod is aborted on logout. Rejoining resumes as waiting, never as a free ALIVE.
                resume = PlayerLifeState.DEAD_WAITING;
            }
            if (!transition(playerId, resume)) return false;
            if (resume.waitingForReinforcement()
                    && resume != PlayerLifeState.POD_INBOUND
                    && resume != PlayerLifeState.DEPLOYING) {
                deadQueue.offer(playerId);
            }
            recomputeMissionState(now);
            return true;
        }
        return false;
    }

    /**
     * Records a real Minecraft death. Duplicate death notifications do not duplicate the queue.
     */
    public boolean onDeath(UUID playerId, long now) {
        PlayerLifeState current = playerStates.get(playerId);
        if (current == null || current == PlayerLifeState.LEFT_MISSION) return false;
        if (current == PlayerLifeState.DEAD_WAITING || current == PlayerLifeState.REINFORCE_QUEUED
                || current == PlayerLifeState.POD_INBOUND || current == PlayerLifeState.DEPLOYING) {
            return false;
        }
        if (!transition(playerId, PlayerLifeState.DEAD_WAITING)) return false;
        graceUntil.remove(playerId);
        deadQueue.offer(playerId);
        metrics.death();
        metrics.waiting();
        recomputeMissionState(now);
        return true;
    }

    /**
     * Tries to claim exactly one FIFO dead diver and exactly one reinforcement.
     *
     * <p>The caller identity is checked here for manual calls. For emergency auto-reinforce,
     * callerId is null and {@code automatic=true}. The pod id is the idempotence anchor: if the
     * target already owns a pod, the request is refused before the pool is touched.
     */
    public ReinforcementDecision claimReinforcement(UUID callerId, UUID podId,
                                                     long now, boolean automatic) {
        return claimReinforcement(callerId, podId, now, automatic, target -> true);
    }

    /** Online/respawn readiness is evaluated before transition or resource claim. */
    public ReinforcementDecision claimReinforcement(UUID callerId, UUID podId,
                                                     long now, boolean automatic,
                                                     java.util.function.Predicate<UUID> targetReady) {
        return claimReinforcement(callerId, podId, now, automatic, deadQueue.peek(), targetReady, false);
    }

    /** Reserves one charge for a specific ready member of a thrown beacon's FIFO queue. */
    public ReinforcementDecision claimWaitingReinforcement(UUID callerId, UUID podId, long now,
                                                          UUID target,
                                                          java.util.function.Predicate<UUID> targetReady) {
        return claimReinforcement(callerId, podId, now, false, target, targetReady, true);
    }

    private ReinforcementDecision claimReinforcement(UUID callerId, UUID podId, long now,
                                                     boolean automatic, UUID target,
                                                     java.util.function.Predicate<UUID> targetReady,
                                                     boolean refundOnAbort) {
        metrics.request();
        if (podId == null) return refuse(ReinforcementDecision.Status.INVALID_STATE);
        if (!automatic) {
            PlayerLifeState caller = playerStates.get(callerId);
            if (caller == null || !caller.countsLiving()) {
                return refuse(ReinforcementDecision.Status.INVALID_STATE);
            }
        }
        if (podsByOccupant.size() >= config.maxPendingReinforces()) {
            return refuse(ReinforcementDecision.Status.MAX_PENDING);
        }

        if (target == null || !deadQueue.contains(target)) {
            return refuse(ReinforcementDecision.Status.NO_WAITING_PLAYER);
        }
        PlayerLifeState targetState = playerStates.get(target);
        if (targetState != PlayerLifeState.DEAD_WAITING
                && targetState != PlayerLifeState.REINFORCE_QUEUED) {
            deadQueue.remove(target);
            return refuse(ReinforcementDecision.Status.INVALID_STATE);
        }
        if (podsByOccupant.containsKey(target)) {
            return refuse(ReinforcementDecision.Status.DUPLICATE);
        }
        if (!targetReady.test(target)) return refuse(ReinforcementDecision.Status.INVALID_STATE);

        if (targetState == PlayerLifeState.DEAD_WAITING
                && !transition(target, PlayerLifeState.REINFORCE_QUEUED)) {
            return refuse(ReinforcementDecision.Status.INVALID_STATE);
        }

        // The authoritative resource is touched only after all state/idempotence gates pass.
        if (!reinforcementPool.tryClaim()) {
            transition(target, PlayerLifeState.DEAD_WAITING);
            recomputeMissionState(now);
            return refuse(ReinforcementDecision.Status.NO_REINFORCEMENTS);
        }

        deadQueue.remove(target);
        if (!transition(target, PlayerLifeState.POD_INBOUND)) {
            // Main-thread runtime makes this unreachable; do not silently continue if corrupted.
            throw new IllegalStateException("claim succeeded but target could not enter POD_INBOUND");
        }
        podsByOccupant.put(target, new ActivePod(podId, target, now,
                now + config.podTimeoutTicks(), PodState.INBOUND, refundOnAbort));
        metrics.claim();
        metrics.podSpawned();
        if (automatic) metrics.autoReinforce();
        recomputeMissionState(now);
        return new ReinforcementDecision(ReinforcementDecision.Status.ACCEPTED, target,
                reinforcementPool.remaining());
    }

    public boolean markPodDescending(UUID occupant) {
        return updatePodState(occupant, PodState.DESCENDING);
    }

    public boolean markPodLanding(UUID occupant) {
        return updatePodState(occupant, PodState.IMPACT);
    }

    /**
     * Server-authoritative landing. The adapter performs the physical safe teleport first, then
     * calls this method to commit life state.
     */
    public boolean onPodLanded(UUID occupant, long now) {
        ActivePod pod = podsByOccupant.remove(occupant);
        if (pod == null || playerStates.get(occupant) != PlayerLifeState.POD_INBOUND) return false;
        if (!transition(occupant, PlayerLifeState.DEPLOYING)) return false;
        if (!transition(occupant, PlayerLifeState.ALIVE_GRACE)) return false;
        graceUntil.put(occupant, now + config.spawnProtectionTicks());
        metrics.podLanded();
        metrics.reinserted();
        recomputeMissionState(now);
        return true;
    }

    /** Returns a thrown beacon's reservation if the occupant never deployed. */
    public boolean abortPod(UUID occupant, long now) {
        ActivePod pod = podsByOccupant.remove(occupant);
        if (pod == null) return false;
        if (playerStates.get(occupant) == PlayerLifeState.POD_INBOUND) {
            transition(occupant, PlayerLifeState.DEAD_WAITING);
            deadQueue.offer(occupant);
        }
        if (pod.refundOnAbort()) reinforcementPool.replenish();
        metrics.podAborted();
        recomputeMissionState(now);
        return true;
    }

    /**
     * Removes a player from active participation without erasing whether they were dead.
     * POD_INBOUND is aborted before LEFT_MISSION is recorded.
     */
    public boolean onLogout(UUID playerId, long now) {
        PlayerLifeState state = playerStates.get(playerId);
        if (state == null || state == PlayerLifeState.LEFT_MISSION) return false;
        if (state == PlayerLifeState.POD_INBOUND) {
            abortPod(playerId, now);
            state = playerStates.get(playerId);
        }
        deadQueue.remove(playerId);
        graceUntil.remove(playerId);
        resumeStates.put(playerId, state);
        if (!transition(playerId, PlayerLifeState.LEFT_MISSION)) return false;
        recomputeMissionState(now);
        return true;
    }

    /**
     * One-clock maintenance. Returns an emergency occupant candidate when a claim should be
     * attempted by the server adapter. It does not itself create a pod id or choose a world target.
     */
    public TickDecision tick(long now) {
        List<UUID> timedOut = new ArrayList<>();
        for (ActivePod pod : podsByOccupant.values()) {
            if (now >= pod.timeoutTick()) timedOut.add(pod.occupantUuid());
        }
        for (UUID occupant : timedOut) abortPod(occupant, now);

        List<UUID> graceDone = new ArrayList<>();
        for (Map.Entry<UUID, Long> entry : graceUntil.entrySet()) {
            if (now >= entry.getValue()) graceDone.add(entry.getKey());
        }
        for (UUID playerId : graceDone) {
            graceUntil.remove(playerId);
            if (playerStates.get(playerId) == PlayerLifeState.ALIVE_GRACE) {
                transition(playerId, PlayerLifeState.ALIVE);
            }
        }

        recomputeMissionState(now);

        boolean supplyReplenished = false;
        if (supplyDue >= 0L && now >= supplyDue) {
            supplyDue = -1L;
            supplyReplenished = reinforcementPool.replenish();
        }

        boolean emergencyDue = missionLifeState == MissionLifeState.ALL_DIVERS_DOWN
                && config.emergencyAutoReinforce()
                && reinforcementPool.remaining() > 0
                && autoReinforceDue >= 0L && now >= autoReinforceDue
                && !deadQueue.isEmpty()
                && podsByOccupant.size() < config.maxPendingReinforces();

        if (missionLifeState == MissionLifeState.WIPE_PENDING
                && wipeConfirmDue >= 0L && now >= wipeConfirmDue) {
            missionLifeState = MissionLifeState.WIPE_CONFIRMED;
            metrics.wipe();
        }

        return new TickDecision(emergencyDue ? deadQueue.peek() : null,
                missionLifeState == MissionLifeState.WIPE_CONFIRMED,
                List.copyOf(timedOut), supplyReplenished);
    }

    public PlayerLifeState playerLifeState(UUID id) {
        return id == null ? null : playerStates.get(id);
    }

    public boolean isSquadWiped() {
        return missionLifeState == MissionLifeState.WIPE_CONFIRMED;
    }

    public boolean hasWaitingPlayer() {
        return !deadQueue.isEmpty();
    }

    /**  #4: members still on the squad (LEFT_MISSION excluded). */
    public int activeMemberCount() {
        int count = 0;
        for (PlayerLifeState state : playerStates.values()) {
            if (state != PlayerLifeState.LEFT_MISSION) count++;
        }
        return count;
    }

    public List<UUID> deadQueueSnapshot() {
        return deadQueue.snapshot();
    }

    public ActivePod activePod(UUID occupant) {
        return podsByOccupant.get(occupant);
    }

    /**  #2: the recorded initial pool, for the HUD's x/y charges display. */
    public int reinforcementInitial() { return reinforcementPool.initial(); }

    public MissionLifeSnapshot snapshot() {
        List<MissionLifeSnapshot.Player> players = new ArrayList<>();
        int living = 0;
        int waiting = 0;
        for (Map.Entry<UUID, PlayerLifeState> entry : playerStates.entrySet()) {
            PlayerLifeState state = entry.getValue();
            if (state.countsLiving()) living++;
            if (state.waitingForReinforcement()) waiting++;
            players.add(new MissionLifeSnapshot.Player(entry.getKey(), state,
                    graceUntil.getOrDefault(entry.getKey(), -1L)));
        }
        players.sort(java.util.Comparator.comparing(p -> p.playerId().toString()));
        return new MissionLifeSnapshot(missionKey, reinforcementPool.remaining(), living, waiting,
                podsByOccupant.size(), isSquadWiped(), missionLifeState, players);
    }

    public void cleanup() {
        missionLifeState = MissionLifeState.CLEANUP;
        supplyDue = -1L;
        deadQueue.clear();
        podsByOccupant.clear();
        graceUntil.clear();
        resumeStates.clear();
        playerStates.clear();
        everJoined.clear();
    }

    private ReinforcementDecision refuse(ReinforcementDecision.Status status) {
        metrics.refused();
        return new ReinforcementDecision(status, null, reinforcementPool.remaining());
    }

    private boolean updatePodState(UUID occupant, PodState next) {
        ActivePod pod = podsByOccupant.get(occupant);
        if (pod == null) return false;
        if (!validPodTransition(pod.state(), next)) return false;
        podsByOccupant.put(occupant, pod.withState(next));
        return true;
    }

    private static boolean validPodTransition(PodState from, PodState to) {
        return switch (from) {
            case REQUESTED -> to == PodState.INBOUND || to == PodState.ABORTED;
            case INBOUND -> to == PodState.DESCENDING || to == PodState.ABORTED;
            case DESCENDING -> to == PodState.IMPACT || to == PodState.ABORTED;
            case IMPACT -> to == PodState.OPENING || to == PodState.DEPLOYED || to == PodState.ABORTED;
            case OPENING -> to == PodState.DEPLOYED || to == PodState.ABORTED;
            case DEPLOYED -> to == PodState.CLEANUP;
            case CLEANUP, ABORTED -> false;
        };
    }

    private boolean transition(UUID playerId, PlayerLifeState next) {
        PlayerLifeState current = playerStates.get(playerId);
        if (current == null) {
            metrics.invalidTransition();
            return false;
        }
        if (!current.canTransitionTo(next)) {
            metrics.invalidTransition();
            return false;
        }
        playerStates.put(playerId, next);
        return true;
    }

    /**
     * The only source of the all-down/wipe decision.
     */
    private void recomputeMissionState(long now) {
        if (missionLifeState == MissionLifeState.CLEANUP
                || missionLifeState == MissionLifeState.WIPE_CONFIRMED) {
            return;
        }
        int living = 0;
        int waiting = 0;
        for (PlayerLifeState state : playerStates.values()) {
            if (state.countsLiving()) living++;
            if (state.waitingForReinforcement()) waiting++;
        }

        if (living > 0 || waiting == 0) {
            missionLifeState = MissionLifeState.ACTIVE;
            allDownSince = -1L;
            autoReinforceDue = -1L;
            wipeConfirmDue = -1L;
            // Keep the original deadline while a living squad has exhausted its pool.
            if (living == 0 || reinforcementPool.remaining() > 0 || reinforcementPool.initial() == 0
                    || config.supplyReplenishDelayTicks() == 0L) {
                supplyDue = -1L;
            } else if (supplyDue < 0L) {
                supplyDue = now + config.supplyReplenishDelayTicks();
            }
            return;
        }

        supplyDue = -1L;
        if (allDownSince < 0L) allDownSince = now;
        if (!podsByOccupant.isEmpty()) {
            // A claimed reinforcement is already on the way. Pool may now be zero, but that is
            // not a wipe until the pod either lands or aborts/timeouts.
            missionLifeState = MissionLifeState.ALL_DIVERS_DOWN;
            autoReinforceDue = -1L;
            wipeConfirmDue = -1L;
        } else if (reinforcementPool.remaining() > 0 && config.emergencyAutoReinforce()) {
            missionLifeState = MissionLifeState.ALL_DIVERS_DOWN;
            if (autoReinforceDue < 0L) {
                autoReinforceDue = now + config.autoReinforceDelayTicks();
            }
            wipeConfirmDue = -1L;
        } else if (reinforcementPool.remaining() == 0) {
            missionLifeState = MissionLifeState.WIPE_PENDING;
            autoReinforceDue = -1L;
            if (wipeConfirmDue < 0L) {
                wipeConfirmDue = now + config.wipeConfirmDelayTicks();
            }
        } else {
            // emergency auto is disabled: remain visibly all-down until an external/manual policy acts.
            missionLifeState = MissionLifeState.ALL_DIVERS_DOWN;
            autoReinforceDue = -1L;
            wipeConfirmDue = -1L;
        }
    }

    public record ActivePod(UUID podInstanceId, UUID occupantUuid,
                            long spawnTick, long timeoutTick, PodState state, boolean refundOnAbort) {
        public ActivePod withState(PodState next) {
            return new ActivePod(podInstanceId, occupantUuid, spawnTick, timeoutTick, next, refundOnAbort);
        }
    }

    public record TickDecision(UUID emergencyCandidate, boolean wipeConfirmed,
                               List<UUID> timedOutPods, boolean supplyReplenished) {
        public TickDecision {
            timedOutPods = List.copyOf(timedOutPods);
        }
        public boolean emergencyReinforceDue() { return emergencyCandidate != null; }
    }
}
