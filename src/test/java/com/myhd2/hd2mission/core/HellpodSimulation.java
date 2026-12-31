package com.myhd2.hd2mission.core;

import java.util.*;

/** Exercises the actual shipped pure-JDK life runtime and pod lifecycle, with injected payload failures. */
public final class HellpodSimulation {
    private static final class Payload implements HellpodPayload {
        final MissionSquadRuntime runtime;
        final UUID occupant;
        final int failure;
        int deploys, cleanups;
        Payload(MissionSquadRuntime runtime, UUID occupant, int failure) {
            this.runtime = runtime; this.occupant = occupant; this.failure = failure;
        }
        boolean owns(HellpodContext c) {
            var active = runtime.activePod(occupant);
            return active != null && active.podInstanceId().equals(c.descriptor().claimId());
        }
        void fail(int phase) { if (failure == phase) throw new IllegalStateException("injected " + phase); }
        public boolean validateBeforeLaunch(HellpodContext c) { fail(7); return owns(c); }
        public void onPodSpawned(HellpodContext c) { fail(8); runtime.markPodDescending(occupant); }
        public void onImpact(HellpodContext c) { fail(9); runtime.markPodLanding(occupant); }
        public boolean deploy(HellpodContext c) {
            deploys++; fail(10);
            return failure != 13 && owns(c) && runtime.onPodLanded(occupant, c.gameTick());
        }
        public void abort(HellpodContext c) {
            if (owns(c)) runtime.abortPod(occupant, c.gameTick());
            fail(11);
        }
        public void cleanup(HellpodContext c) { cleanups++; abort(c); fail(12); }
    }
    private record Pod(HellpodLifecycle lifecycle, Payload payload, long groundAt) {}
    public static void main(String[] args) {
        int runs = args.length == 0 ? 100_000 : Integer.parseInt(args[0]);
        long seed = args.length < 2 ? 12001201L : Long.parseLong(args[1]);
        Random random = new Random(seed);
        Map<String, Long> failures = new LinkedHashMap<>();
        for (String name : List.of("negativePool", "doubleReinforce", "aliveAndWaiting", "duplicatePodOccupant",
                "stuckPod", "leakedPlayerState", "wipeWithLivingPlayer", "doubleCleanup")) failures.put(name, 0L);
        long launched = 0, deployed = 0, injectedFailures = 0;
        for (int run = 0; run < runs; run++) {
            MissionLifeConfig cfg = new MissionLifeConfig(true, random.nextInt(9), 0, true,
                    5, 4, 3, 2, 80, 60, 24, 0);
            MissionSquadRuntime rt = new MissionSquadRuntime("test:mission_" + run, null, cfg, 0);
            List<UUID> players = new ArrayList<>();
            for (int p = 0, n = 1 + random.nextInt(4); p < n; p++) {
                UUID id = new UUID(run, p + 1); players.add(id); rt.registerPlayer(id, 0);
            }
            Map<UUID, Pod> pods = new HashMap<>();
            long now = 0;
            for (int step = 0; step < 100; step++) {
                now += 1 + random.nextInt(3);
                UUID chosen = players.get(random.nextInt(players.size()));
                switch (random.nextInt(7)) {
                    case 0 -> rt.onDeath(chosen, now);
                    case 1 -> {
                        rt.onLogout(chosen, now);
                        for (Pod pod : pods.values()) if (pod.payload().occupant.equals(chosen)) pod.lifecycle().abort(now);
                    }
                    case 2 -> rt.registerPlayer(chosen, now);
                    default -> { }
                }
                MissionSquadRuntime.TickDecision decision = rt.tick(now);
                for (UUID timeout : decision.timedOutPods()) {
                    for (Pod pod : pods.values()) if (pod.payload().occupant.equals(timeout)) pod.lifecycle().abort(now);
                }
                if (decision.emergencyReinforceDue() || random.nextInt(5) == 0) {
                    UUID id = new UUID(run + 1L, now * 100 + step);
                    var claim = rt.claimReinforcement(null, id, now, true);
                    if (claim.accepted()) {
                        int failure = random.nextInt(25);
                        Payload payload = new Payload(rt, claim.occupantUuid(), failure);
                        HellpodContext context = new HellpodContext(id, null, rt.missionKey(),
                                new LandingPoint(0, 64, 0), now, now,
                                new HellpodPayloadDescriptor("test:reinforcement", id, Map.of("occupant", claim.occupantUuid().toString())));
                        HellpodLifecycle lifecycle = new HellpodLifecycle(payload, context, now + 80);
                        if (lifecycle.validate(now)) lifecycle.spawned(now);
                        pods.put(id, new Pod(lifecycle, payload, now + random.nextInt(12)));
                        launched++;
                        if (failure >= 7 && failure <= 13) injectedFailures++;
                    }
                }
                for (Pod pod : pods.values()) pod.lifecycle().tick(now, now >= pod.groundAt());
                for (Iterator<Pod> it = pods.values().iterator(); it.hasNext();) {
                    Pod pod = it.next();
                    if (pod.lifecycle().state().terminal()) {
                        checkPayload(pod, failures);
                        if (pod.payload().deploys == 1 && pod.lifecycle().state() == PodState.CLEANUP) deployed++;
                        it.remove();
                    }
                }
                var snapshot = rt.snapshot();
                check(failures, "negativePool", rt.reinforcementRemaining() < 0);
                check(failures, "wipeWithLivingPlayer", snapshot.wiped() && snapshot.livingCount() > 0);
                for (UUID queued : rt.deadQueueSnapshot()) {
                    check(failures, "aliveAndWaiting", rt.playerLifeState(queued).countsLiving());
                }
                Set<UUID> occupants = new HashSet<>();
                for (var active : rt.activePodsSnapshot()) check(failures, "duplicatePodOccupant", !occupants.add(active.occupantUuid()));
            }
            for (Pod pod : pods.values()) {
                pod.lifecycle().tick(now + 1000, true);
                if (!pod.lifecycle().state().terminal()) pod.lifecycle().tick(now + 2000, true);
                check(failures, "stuckPod", !pod.lifecycle().state().terminal());
                pod.lifecycle().abort(now + 2001);
                checkPayload(pod, failures);
            }
            pods.clear(); rt.cleanup();
            check(failures, "leakedPlayerState", !rt.snapshot().players().isEmpty() || rt.activePodCount() != 0 || rt.queuedCount() != 0);
        }
        System.out.println("runs=" + runs + " seed=" + seed + " actualJavaCore=true launched=" + launched
                + " deployed=" + deployed + " injectedFailureSelections=" + injectedFailures);
        failures.forEach((key, value) -> System.out.println(key + "=" + value));
        if (failures.values().stream().anyMatch(value -> value != 0)) throw new AssertionError(failures);
        System.out.println("SIM VERIFIED");
    }
    private static void checkPayload(Pod pod, Map<String, Long> failures) {
        check(failures, "doubleReinforce", pod.payload().deploys > 1);
        check(failures, "doubleCleanup", pod.payload().cleanups != 1 || !pod.lifecycle().cleaned());
    }
    private static void check(Map<String, Long> failures, String name, boolean failed) {
        if (failed) failures.compute(name, (key, value) -> value + 1);
    }
}
