package com.myhd2.hd2mission.core;

import org.junit.jupiter.api.Test;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

final class HellpodFoundationTest {
    private static HellpodContext context() {
        UUID id = UUID.randomUUID();
        return new HellpodContext(id, null, "test:mission_pod", new LandingPoint(1, 64, 1), 0, 0,
                new HellpodPayloadDescriptor("test:support_weapon", id, Map.of("weapon", "test:gun")));
    }
    private static HellpodLifecycle lifecycle(CountingPayload payload) {
        return new HellpodLifecycle(payload, context(), 600);
    }
    private static void open(HellpodLifecycle pod) {
        assertTrue(pod.validate(0));
        assertTrue(pod.spawned(0));
        pod.tick(1, false);
        pod.tick(2, true);
        pod.tick(8, true);
    }
    @Test void supportPayloadNeedsOnlyClassAndRegistration() {
        HellpodPayloadRegistry registry = new HellpodPayloadRegistry();
        CountingPayload payload = new CountingPayload();
        registry.register("test:support_weapon", () -> payload);
        HellpodLifecycle pod = new HellpodLifecycle(registry.create("test:support_weapon"), context(), 600);
        open(pod);
        assertEquals(PodState.OPENING, pod.state());
        assertEquals(0, payload.deploy);
        pod.tick(28, true);
        assertEquals(PodState.DEPLOYED, pod.state());
        for (int i = 0; i < 10; i++) pod.tick(28, true);
        pod.tick(68, true);
        pod.abort(69);
        assertEquals(PodState.CLEANUP, pod.state());
        assertEquals(1, payload.validate);
        assertEquals(1, payload.spawn);
        assertEquals(1, payload.impact);
        assertEquals(1, payload.deploy);
        assertEquals(0, payload.abort);
        assertEquals(1, payload.cleanup);
    }
    @Test void repeatedLaunchValidationAndSpawnAreIdempotent() {
        CountingPayload payload = new CountingPayload();
        HellpodLifecycle pod = lifecycle(payload);
        assertFalse(pod.spawned(0));
        assertTrue(pod.validate(0));
        assertTrue(pod.validate(0));
        assertTrue(pod.spawned(0));
        assertFalse(pod.spawned(0));
        assertEquals(1, payload.validate);
        assertEquals(1, payload.spawn);
    }
    @Test void validationRefusalAndFailureAlwaysReleasePayload() {
        for (boolean throwing : new boolean[]{false, true}) {
            CountingPayload payload = new CountingPayload();
            payload.valid = false;
            if (throwing) payload.failure = "validate";
            HellpodLifecycle pod = lifecycle(payload);
            assertFalse(pod.validate(0));
            assertFalse(pod.validate(0));
            assertEquals(PodState.ABORTED, pod.state());
            assertEquals(1, payload.abort);
            assertEquals(1, payload.cleanup);
        }
    }
    @Test void spawnCallbackFailureCannotLeaveInboundPod() {
        CountingPayload payload = new CountingPayload(); payload.failure = "spawn";
        HellpodLifecycle pod = lifecycle(payload);
        pod.validate(0);
        assertFalse(pod.spawned(0));
        assertEquals(PodState.ABORTED, pod.state());
        assertEquals(1, payload.cleanup);
    }
    @Test void impactFailureCannotBeOverwrittenByOpening() {
        CountingPayload payload = new CountingPayload(); payload.failure = "impact";
        HellpodLifecycle pod = lifecycle(payload);
        pod.validate(0); pod.spawned(0); pod.tick(1, false); pod.tick(2, true); pod.tick(100, true);
        assertEquals(PodState.ABORTED, pod.state());
        assertEquals(0, payload.deploy);
        assertEquals(1, payload.cleanup);
    }
    @Test void deployRefusalAndFailureHaveOneAttemptThenAbort() {
        for (boolean throwing : new boolean[]{false, true}) {
            CountingPayload payload = new CountingPayload(); payload.success = false;
            if (throwing) payload.failure = "deploy";
            HellpodLifecycle pod = lifecycle(payload); open(pod);
            pod.tick(28, true); pod.tick(29, true); pod.abort(30);
            assertEquals(PodState.ABORTED, pod.state());
            assertEquals(1, payload.deploy);
            assertEquals(1, payload.abort);
            assertEquals(1, payload.cleanup);
        }
    }
    @Test void abortAndCleanupExceptionsCannotPreventTerminalState() {
        for (String failure : new String[]{"abort", "cleanup"}) {
            CountingPayload payload = new CountingPayload(); payload.failure = failure;
            HellpodLifecycle pod = lifecycle(payload); open(pod);
            pod.abort(10); pod.abort(11); pod.tick(100, true);
            assertEquals(PodState.ABORTED, pod.state());
            assertTrue(pod.cleaned());
            assertEquals(1, payload.cleanup);
        }
    }
    @Test void timeoutBeforeDeployAbortsExactlyOnce() {
        CountingPayload payload = new CountingPayload(); HellpodLifecycle pod = lifecycle(payload);
        open(pod); pod.tick(600, true); pod.tick(601, true);
        assertEquals(PodState.ABORTED, pod.state());
        assertEquals(0, payload.deploy);
        assertEquals(1, payload.abort);
        assertEquals(1, payload.cleanup);
    }
    @Test void removingDeployedShellDoesNotUndoDeployment() {
        CountingPayload payload = new CountingPayload(); HellpodLifecycle pod = lifecycle(payload);
        open(pod); pod.tick(28, true); pod.abort(29);
        assertEquals(PodState.CLEANUP, pod.state());
        assertEquals(0, payload.abort);
        assertEquals(1, payload.cleanup);
    }
    @Test void synchronousAbortDuringDeployCannotResurrectTerminalPod() {
        HellpodLifecycle[] ref = new HellpodLifecycle[1];
        CountingPayload payload = new CountingPayload() {
            @Override public boolean deploy(HellpodContext c) {
                super.deploy(c);
                ref[0].abort(c.gameTick());
                return true;
            }
        };
        ref[0] = lifecycle(payload); open(ref[0]);
        ref[0].tick(28, true); ref[0].tick(29, true);
        assertEquals(PodState.ABORTED, ref[0].state());
        assertEquals(1, payload.deploy);
        assertEquals(1, payload.abort);
        assertEquals(1, payload.cleanup);
    }
    @Test void abortEveryPhaseWorksWithoutOnlinePlayer() {
        for (int phase = 0; phase < 5; phase++) {
            CountingPayload payload = new CountingPayload(); HellpodLifecycle pod = lifecycle(payload);
            if (phase >= 1) { pod.validate(0); pod.spawned(0); }
            if (phase >= 2) pod.tick(1, false);
            if (phase >= 3) pod.tick(2, true);
            if (phase >= 4) pod.tick(8, true);
            pod.abort(10);
            assertEquals(PodState.ABORTED, pod.state());
            assertEquals(0, payload.deploy);
            assertEquals(1, payload.cleanup);
        }
    }
    @Test void fallbackMustBeVerifiedAndAllUnsafeCandidatesFail() {
        int[] attempts = {0};
        var result = SafeLandingPlanner.findChecked(4,
                i -> { attempts[0]++; return Optional.empty(); },
                i -> { attempts[0]++; return Optional.empty(); });
        assertFalse(result.found()); assertEquals(4, attempts[0]);
        LandingPoint safe = new LandingPoint(0, 64, 0);
        result = SafeLandingPlanner.findChecked(4, i -> Optional.empty(), i -> Optional.of(safe));
        assertTrue(result.found()); assertTrue(result.fallback()); assertEquals(safe, result.point());
    }
    @Test void registryAndDescriptorRejectDuplicateUnknownAndUnboundedInputs() {
        HellpodPayloadRegistry registry = new HellpodPayloadRegistry();
        registry.register("test:payload", CountingPayload::new);
        assertThrows(IllegalArgumentException.class, () -> registry.register("test:payload", CountingPayload::new));
        assertThrows(IllegalArgumentException.class, () -> registry.create("test:unknown"));
        assertThrows(IllegalArgumentException.class, () -> new HellpodPayloadDescriptor("invalid", UUID.randomUUID(), Map.of()));
        assertThrows(IllegalArgumentException.class, () -> new HellpodPayloadDescriptor("test:payload", UUID.randomUUID(), Map.of("x", "a".repeat(257))));
    }
    @Test void deathScreenTargetDoesNotBurnClaimsBeforeRespawn() {
        MissionSquadRuntime runtime = new MissionSquadRuntime("test:mission_respawn", null,
                MissionLifeConfig.pocDefaults(), 0);
        UUID player = UUID.randomUUID();
        runtime.registerPlayer(player, 0); runtime.onDeath(player, 1);
        int pool = runtime.reinforcementRemaining();
        for (int i = 0; i < 100; i++) {
            assertFalse(runtime.claimReinforcement(null, UUID.randomUUID(), i + 2, true, target -> false).accepted());
        }
        assertEquals(pool, runtime.reinforcementRemaining());
        assertEquals(0, runtime.activePodCount());
        assertEquals(java.util.List.of(player), runtime.deadQueueSnapshot());
        assertTrue(runtime.claimReinforcement(null, UUID.randomUUID(), 200, true, target -> true).accepted());
        assertEquals(pool - 1, runtime.reinforcementRemaining());
    }
    @Test void movingImpactPointIsDeliveredToPayloadWithoutMutatingOriginalLaunch() {
        final LandingPoint intended = new LandingPoint(9.5, 73, -4.5);
        final LandingPoint[] impacted = new LandingPoint[1];
        CountingPayload payload = new CountingPayload() {
            @Override public void onImpact(HellpodContext context) {
                super.onImpact(context);
                impacted[0] = context.target();
            }
        };
        HellpodLifecycle pod = lifecycle(payload);
        assertTrue(pod.validate(0));
        assertTrue(pod.spawned(0));
        pod.tick(1, false);
        pod.updateImpactTarget(intended);
        pod.tick(2, true);
        assertEquals(intended, impacted[0]);
    }

    @Test void phase3ModelRimStaysNearGroundAfterInsertion() {
        assertTrue(HellpodGeometry.visibleRimY(64) > 64);
        assertTrue(HellpodGeometry.visibleRimY(64) < 64.5);
        assertEquals(60.75, HellpodGeometry.plantedBaseY(64), 0.0001);
    }

    static class CountingPayload implements HellpodPayload {
        int validate, spawn, impact, deploy, abort, cleanup;
        boolean valid = true, success = true;
        String failure = "";
        private void fail(String phase) { if (failure.equals(phase)) throw new IllegalStateException("test " + phase); }
        public boolean validateBeforeLaunch(HellpodContext c) { validate++; fail("validate"); return valid; }
        public void onPodSpawned(HellpodContext c) { spawn++; fail("spawn"); }
        public void onImpact(HellpodContext c) { impact++; fail("impact"); }
        public boolean deploy(HellpodContext c) { deploy++; fail("deploy"); return success; }
        public void abort(HellpodContext c) { abort++; fail("abort"); }
        public void cleanup(HellpodContext c) { cleanup++; fail("cleanup"); }
    }
}
