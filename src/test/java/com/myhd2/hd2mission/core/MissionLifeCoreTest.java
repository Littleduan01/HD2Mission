package com.myhd2.hd2mission.core;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

final class MissionLifeCoreTest {

    private static MissionLifeConfig cfg(int base, int perPlayer, boolean auto) {
        return cfg(base, perPlayer, auto, 0L);
    }

    private static MissionLifeConfig cfg(int base, int perPlayer, boolean auto, long supplyDelay) {
        return new MissionLifeConfig(true, base, perPlayer, auto,
                5L, 4, 3L, 2L, 20L, 60.0D, 4, supplyDelay);
    }

    @Test
    void legalAndIllegalLifeTransitions() {
        assertTrue(PlayerLifeState.ALIVE.canTransitionTo(PlayerLifeState.DEAD_WAITING));
        assertTrue(PlayerLifeState.DEAD_WAITING.canTransitionTo(PlayerLifeState.REINFORCE_QUEUED));
        assertTrue(PlayerLifeState.REINFORCE_QUEUED.canTransitionTo(PlayerLifeState.POD_INBOUND));
        assertTrue(PlayerLifeState.POD_INBOUND.canTransitionTo(PlayerLifeState.DEPLOYING));
        assertTrue(PlayerLifeState.DEPLOYING.canTransitionTo(PlayerLifeState.ALIVE_GRACE));
        assertTrue(PlayerLifeState.ALIVE_GRACE.canTransitionTo(PlayerLifeState.ALIVE));

        assertFalse(PlayerLifeState.ALIVE.canTransitionTo(PlayerLifeState.POD_INBOUND));
        assertFalse(PlayerLifeState.DEAD_WAITING.canTransitionTo(PlayerLifeState.ALIVE));
        assertFalse(PlayerLifeState.POD_INBOUND.canTransitionTo(PlayerLifeState.ALIVE));
    }

    @Test
    void onlyReadyToWaitStatesAllowTeammateCameraControl() {
        assertTrue(PlayerLifeState.DEAD_WAITING.canSpectateTeammates());
        assertTrue(PlayerLifeState.REINFORCE_QUEUED.canSpectateTeammates());
        assertFalse(PlayerLifeState.POD_INBOUND.canSpectateTeammates());
        assertFalse(PlayerLifeState.DEPLOYING.canSpectateTeammates());
        assertFalse(PlayerLifeState.ALIVE_GRACE.canSpectateTeammates());
    }

    @Test
    void duplicateDeathAndQueueAreIdempotent() {
        MissionSquadRuntime rt = new MissionSquadRuntime("test:mission_a", null, cfg(2, 0, true), 0L);
        UUID p = UUID.randomUUID();
        assertTrue(rt.registerPlayer(p, 0L));
        assertTrue(rt.onDeath(p, 1L));
        assertFalse(rt.onDeath(p, 2L));
        assertEquals(1, rt.deadQueueSnapshot().size());
        assertEquals(PlayerLifeState.DEAD_WAITING, rt.playerLifeState(p));
    }

    @Test
    void poolNeverNegativeAndClaimOnce() {
        MissionSquadRuntime rt = new MissionSquadRuntime("test:mission_b", null, cfg(1, 0, false), 0L);
        UUID caller = UUID.randomUUID();
        UUID dead = UUID.randomUUID();
        rt.registerPlayer(caller, 0L);
        rt.registerPlayer(dead, 0L);
        rt.onDeath(dead, 1L);

        ReinforcementDecision first = rt.claimReinforcement(caller, UUID.randomUUID(), 2L, false);
        assertTrue(first.accepted());
        assertEquals(0, rt.reinforcementRemaining());

        ReinforcementDecision duplicate = rt.claimReinforcement(caller, UUID.randomUUID(), 2L, false);
        assertFalse(duplicate.accepted());
        assertEquals(0, rt.reinforcementRemaining());
        assertEquals(1, rt.activePodCount());
    }

    @Test
    void thrownBeaconCanReserveForTwoReadyMembersBehindAnUnreadyMember() {
        MissionSquadRuntime rt = new MissionSquadRuntime("test:mission_batch", null,
                cfg(3, 0, false), 0L);
        UUID caller = UUID.randomUUID();
        UUID unready = UUID.randomUUID();
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        for (UUID player : java.util.List.of(caller, unready, first, second)) {
            rt.registerPlayer(player, 0L);
        }
        rt.onDeath(unready, 1L);
        rt.onDeath(first, 2L);
        rt.onDeath(second, 3L);

        assertFalse(rt.claimWaitingReinforcement(caller, UUID.randomUUID(), 4L,
                unready, target -> false).accepted());
        UUID firstPod = UUID.randomUUID();
        UUID secondPod = UUID.randomUUID();
        assertTrue(rt.claimWaitingReinforcement(caller, firstPod, 4L, first, target -> true).accepted());
        assertTrue(rt.claimWaitingReinforcement(caller, secondPod, 4L, second, target -> true).accepted());
        assertEquals(firstPod, rt.activePod(first).podInstanceId());
        assertEquals(secondPod, rt.activePod(second).podInstanceId());
        assertEquals(1, rt.reinforcementRemaining());
        assertEquals(java.util.List.of(unready), rt.deadQueueSnapshot());
        assertFalse(rt.claimWaitingReinforcement(caller, UUID.randomUUID(), 4L,
                first, target -> true).accepted());

        assertTrue(rt.onPodLanded(first, 5L));
        assertTrue(rt.abortPod(second, 6L));
        assertFalse(rt.abortPod(second, 7L));
        assertEquals(2, rt.reinforcementRemaining());
        assertEquals(java.util.List.of(unready, second), rt.deadQueueSnapshot());
    }

    @Test
    void thrownBeaconLeavesAnUnfundedWaiterInTheQueue() {
        MissionSquadRuntime rt = new MissionSquadRuntime("test:mission_batch", null,
                cfg(1, 0, false), 0L);
        UUID caller = UUID.randomUUID();
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        for (UUID player : java.util.List.of(caller, first, second)) {
            rt.registerPlayer(player, 0L);
        }
        rt.onDeath(first, 1L);
        rt.onDeath(second, 2L);

        assertTrue(rt.claimWaitingReinforcement(caller, UUID.randomUUID(), 3L,
                first, target -> true).accepted());
        assertEquals(ReinforcementDecision.Status.NO_REINFORCEMENTS,
                rt.claimWaitingReinforcement(caller, UUID.randomUUID(), 3L,
                        second, target -> true).status());
        assertEquals(java.util.List.of(second), rt.deadQueueSnapshot());
        assertEquals(0, rt.reinforcementRemaining());
    }

    @Test
    void fifoDeadQueue() {
        DeadQueue q = new DeadQueue();
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        assertTrue(q.offer(a));
        assertFalse(q.offer(a));
        assertTrue(q.offer(b));
        assertEquals(a, q.poll());
        assertEquals(b, q.poll());
        assertTrue(q.isEmpty());
    }

    @Test
    void logoutRemovesFromQueueAndRejoinDoesNotGiveFreeAlive() {
        MissionSquadRuntime rt = new MissionSquadRuntime("test:mission_c", null, cfg(2, 0, true), 0L);
        UUID p = UUID.randomUUID();
        rt.registerPlayer(p, 0L);
        rt.onDeath(p, 1L);
        assertTrue(rt.onLogout(p, 2L));
        assertEquals(PlayerLifeState.LEFT_MISSION, rt.playerLifeState(p));
        assertTrue(rt.deadQueueSnapshot().isEmpty());

        assertTrue(rt.registerPlayer(p, 3L));
        assertEquals(PlayerLifeState.DEAD_WAITING, rt.playerLifeState(p));
        assertEquals(1, rt.deadQueueSnapshot().size());
    }

    @Test
    void allDeadWithPoolSchedulesEmergencyAndReinserts() {
        MissionSquadRuntime rt = new MissionSquadRuntime("test:mission_d", null, cfg(2, 0, true), 0L);
        UUID p = UUID.randomUUID();
        rt.registerPlayer(p, 0L);
        rt.onDeath(p, 1L);
        assertEquals(MissionLifeState.ALL_DIVERS_DOWN, rt.missionLifeState());

        assertFalse(rt.tick(5L).emergencyReinforceDue());
        MissionSquadRuntime.TickDecision due = rt.tick(6L);
        assertTrue(due.emergencyReinforceDue());
        assertEquals(p, due.emergencyCandidate());

        ReinforcementDecision claim = rt.claimReinforcement(null, UUID.randomUUID(), 6L, true);
        assertTrue(claim.accepted());
        assertEquals(PlayerLifeState.POD_INBOUND, rt.playerLifeState(p));
        assertEquals(1, rt.reinforcementRemaining());

        assertTrue(rt.onPodLanded(p, 10L));
        assertEquals(PlayerLifeState.ALIVE_GRACE, rt.playerLifeState(p));
        rt.tick(13L);
        assertEquals(PlayerLifeState.ALIVE, rt.playerLifeState(p));
        assertEquals(MissionLifeState.ACTIVE, rt.missionLifeState());
    }

    @Test
    void allDeadWithZeroPoolConfirmsWipe() {
        MissionSquadRuntime rt = new MissionSquadRuntime("test:mission_e", null, cfg(0, 0, true), 0L);
        UUID p = UUID.randomUUID();
        rt.registerPlayer(p, 0L);
        rt.onDeath(p, 1L);
        assertEquals(MissionLifeState.WIPE_PENDING, rt.missionLifeState());
        assertFalse(rt.tick(2L).wipeConfirmed());
        assertTrue(rt.tick(3L).wipeConfirmed());
        assertTrue(rt.isSquadWiped());
        assertEquals(0, rt.activePodCount());
    }

    @Test
    void emptyPoolReplenishesOnlyAfterFullDelayAndRearmsOnNextClaim() {
        MissionSquadRuntime rt = new MissionSquadRuntime("test:mission_supply", null,
                cfg(1, 0, true, 1_800L), 0L);
        UUID caller = UUID.randomUUID();
        UUID occupant = UUID.randomUUID();
        rt.registerPlayer(caller, 0L);
        rt.registerPlayer(occupant, 0L);

        long firstClaim = 2L;
        for (int cycle = 0; cycle < 2; cycle++) {
            long claimTick = firstClaim + cycle * 1_802L;
            assertTrue(rt.onDeath(occupant, claimTick - 1L));
            assertTrue(rt.claimReinforcement(caller, UUID.randomUUID(), claimTick, false).accepted());
            assertEquals(0, rt.reinforcementRemaining());
            assertEquals(1_800L, rt.supplyReplenishRemainingTicks(claimTick));
            assertTrue(rt.onPodLanded(occupant, claimTick + 1L));

            long dueTick = claimTick + 1_800L;
            for (long tick = claimTick + 1L; tick < dueTick; tick++) {
                assertFalse(rt.tick(tick).supplyReplenished());
                assertEquals(dueTick - tick, rt.supplyReplenishRemainingTicks(tick));
            }
            assertTrue(rt.tick(dueTick).supplyReplenished());
            assertEquals(1, rt.reinforcementRemaining());
            assertEquals(0L, rt.supplyReplenishRemainingTicks(dueTick));
        }

        assertFalse(rt.tick(firstClaim + 6_000L).supplyReplenished());
        assertEquals(rt.initialReinforcementPool(), rt.reinforcementRemaining());
    }

    @Test
    void wipeCancelsAnArmedReinforcementSupplyEvenAtTheDeadline() {
        MissionSquadRuntime rt = new MissionSquadRuntime("test:mission_wipe_before_supply", null,
                cfg(1, 0, true, 1_800L), 0L);
        UUID player = UUID.randomUUID();
        rt.registerPlayer(player, 0L);
        rt.debugSetReinforcements(0, 1L);
        assertEquals(1_800L, rt.supplyReplenishRemainingTicks(1L));
        rt.tick(1_800L);
        assertEquals(1L, rt.supplyReplenishRemainingTicks(1_800L));

        rt.onDeath(player, 1_801L);
        assertEquals(MissionLifeState.WIPE_PENDING, rt.missionLifeState());
        assertFalse(rt.tick(1_801L).supplyReplenished());
        assertEquals(0L, rt.supplyReplenishRemainingTicks(1_801L));
        assertTrue(rt.tick(1_803L).wipeConfirmed());
        assertEquals(0, rt.reinforcementRemaining());
    }

    @Test
    void podTimeoutReturnsOccupantToQueueWithoutRefund() {
        MissionSquadRuntime rt = new MissionSquadRuntime("test:mission_f", null, cfg(1, 0, true), 0L);
        UUID p = UUID.randomUUID();
        rt.registerPlayer(p, 0L);
        rt.onDeath(p, 1L);
        rt.claimReinforcement(null, UUID.randomUUID(), 2L, true);
        assertEquals(0, rt.reinforcementRemaining());
        MissionSquadRuntime.TickDecision tick = rt.tick(22L);
        assertTrue(tick.timedOutPods().contains(p));
        assertEquals(PlayerLifeState.DEAD_WAITING, rt.playerLifeState(p));
        assertEquals(1, rt.deadQueueSnapshot().size());
        assertEquals(0, rt.reinforcementRemaining());
    }

    @Test
    void safeLandingIsBoundedAndFallsBack() {
        LandingPoint fallback = new LandingPoint(1, 64, 1);
        SafeLandingPlanner.Result result = SafeLandingPlanner.find(4,
                attempt -> Optional.empty(), fallback);
        assertTrue(result.fallback());
        assertEquals(4, result.attempts());
        assertEquals(fallback, result.point());

        LandingPoint safe = new LandingPoint(3, 70, 4);
        SafeLandingPlanner.Result found = SafeLandingPlanner.find(4,
                attempt -> attempt == 2 ? Optional.of(safe) : Optional.empty(), fallback);
        assertFalse(found.fallback());
        assertEquals(3, found.attempts());
        assertEquals(safe, found.point());
    }

    @Test
    void confirmedWipeIsTerminalAndCannotRejoinAlive() {
        MissionSquadRuntime rt = new MissionSquadRuntime("test:mission_terminal", null,
                cfg(0, 0, true), 0L);
        UUID p = UUID.randomUUID();
        rt.registerPlayer(p, 0L);
        rt.onDeath(p, 1L);
        rt.tick(3L);
        assertTrue(rt.isSquadWiped());
        assertFalse(rt.registerPlayer(p, 4L));
        assertEquals(PlayerLifeState.DEAD_WAITING, rt.playerLifeState(p));
    }

    @Test
    void zeroPoolDoesNotWipeWhileClaimedPodIsInbound() {
        MissionSquadRuntime rt = new MissionSquadRuntime("test:mission_last_claim", null,
                cfg(1, 0, true), 0L);
        UUID p = UUID.randomUUID();
        rt.registerPlayer(p, 0L);
        rt.onDeath(p, 1L);
        assertTrue(rt.claimReinforcement(null, UUID.randomUUID(), 2L, true).accepted());
        assertEquals(0, rt.reinforcementRemaining());
        assertEquals(MissionLifeState.ALL_DIVERS_DOWN, rt.missionLifeState());
        rt.tick(100L);
        assertEquals(MissionLifeState.WIPE_PENDING, rt.missionLifeState());
    }

    @Test
    void perPlayerPoolAllocationHappensOnceAcrossRejoin() {
        MissionSquadRuntime rt = new MissionSquadRuntime("test:mission_g", null, cfg(5, 2, true), 0L);
        UUID p = UUID.randomUUID();
        rt.registerPlayer(p, 0L);
        assertEquals(7, rt.initialReinforcementPool());
        rt.onLogout(p, 1L);
        rt.registerPlayer(p, 2L);
        assertEquals(7, rt.initialReinforcementPool());
    }
}
