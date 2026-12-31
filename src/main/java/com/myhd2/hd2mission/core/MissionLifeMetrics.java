package com.myhd2.hd2mission.core;

/** Bounded counters only; no event history. */
public final class MissionLifeMetrics {
    private long deaths, waiting, reinforceRequests, reinforceClaims, reinforceRefused;
    private long autoReinforces, podsSpawned, podsLanded, podsAborted, reinserted, wipes;
    private long invalidTransitions, invalidPackets;

    public void death() { deaths++; }
    public void waiting() { waiting++; }
    public void request() { reinforceRequests++; }
    public void claim() { reinforceClaims++; }
    public void refused() { reinforceRefused++; }
    public void autoReinforce() { autoReinforces++; }
    public void podSpawned() { podsSpawned++; }
    public void podLanded() { podsLanded++; }
    public void podAborted() { podsAborted++; }
    public void reinserted() { reinserted++; }
    public void wipe() { wipes++; }
    public void invalidTransition() { invalidTransitions++; }
    public void invalidPacket() { invalidPackets++; }

    public Snapshot snapshot(int activePods) {
        return new Snapshot(deaths, waiting, reinforceRequests, reinforceClaims, reinforceRefused,
                autoReinforces, podsSpawned, podsLanded, podsAborted, reinserted, wipes,
                invalidTransitions, invalidPackets, activePods);
    }

    public record Snapshot(long deaths, long waiting, long reinforceRequests, long reinforceClaims,
                           long reinforceRefused, long autoReinforces, long podsSpawned,
                           long podsLanded, long podsAborted, long reinserted, long wipes,
                           long invalidTransitions, long invalidPackets, int activePods) {}
}
