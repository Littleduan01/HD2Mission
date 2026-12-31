package com.myhd2.hd2mission.core;

/**
 * Reusable, pure-JDK pod lifecycle. Guards are set before calling external payload code.
 * Callback failures terminate the pod; cleanup runs once even when abort itself throws.
 * Timings are first-version POC values on the shared server clock.
 */
public final class HellpodLifecycle {
    public static final int IMPACT_SETTLE_TICKS = 6;
    public static final int OPEN_TICKS = 20;
    /** 2026-11-28 实机反馈：2 秒来不及看，改为 60 秒（1200 ticks）后回收空壳。 */
    public static final int CLEANUP_DELAY_TICKS = 1200;
    private final long cleanupDelayTicks;

    private final HellpodPayload payload;
    private final HellpodContext launch;
    private final long timeoutTick;
    private PodState state = PodState.REQUESTED;
    private long stateSince;
    private boolean deployAttempted;
    private boolean validationAttempted;
    private boolean validated;
    private boolean cleaned;
    private String failure = "";
    private LandingPoint impactTarget;
    public void updateImpactTarget(LandingPoint target) {
        if (state.descending() && target != null) impactTarget = target;
    }
    private HellpodContext current(long now) {
        HellpodContext c = launch.at(now);
        return impactTarget == null ? c : new HellpodContext(c.podInstanceId(), c.callerId(),
                c.missionKey(), impactTarget, c.spawnTick(), c.gameTick(), c.descriptor());
    }

    public HellpodLifecycle(HellpodPayload payload, HellpodContext launch, long timeoutTick) {
        this(payload, launch, timeoutTick, CLEANUP_DELAY_TICKS);
    }

    /** @param cleanupDelayTicks ticks a DEPLOYED shell stays before CLEANUP; Long.MAX_VALUE keeps it forever */
    public HellpodLifecycle(HellpodPayload payload, HellpodContext launch, long timeoutTick, long cleanupDelayTicks) {
        this.payload = java.util.Objects.requireNonNull(payload);
        this.launch = java.util.Objects.requireNonNull(launch);
        if (timeoutTick <= launch.spawnTick()) throw new IllegalArgumentException("timeout");
        this.timeoutTick = timeoutTick;
        this.stateSince = launch.spawnTick();
        this.cleanupDelayTicks = cleanupDelayTicks;
    }

    public boolean validate(long now) {
        if (state != PodState.REQUESTED) return false;
        if (validationAttempted) return validated;
        validationAttempted = true;
        try {
            if (payload.validateBeforeLaunch(launch.at(now)) && state == PodState.REQUESTED && !cleaned) {
                validated = true;
                return true;
            }
            failure = "payload validation refused";
        } catch (RuntimeException ex) { failure = ex.toString(); }
        abort(now);
        return false;
    }

    public boolean spawned(long now) {
        if (state != PodState.REQUESTED || !validated) return false;
        setState(PodState.INBOUND, now);
        try { payload.onPodSpawned(current(now)); }
        catch (RuntimeException ex) { fail(now, ex); }
        return !state.terminal();
    }

    public void tick(long now, boolean atGround) {
        if (state.terminal()) return;
        if (state != PodState.DEPLOYED && now >= timeoutTick) {
            failure = "pod timeout";
            abort(now);
            return;
        }
        switch (state) {
            case INBOUND -> setState(PodState.DESCENDING, now);
            case DESCENDING -> {
                if (atGround) {
                    setState(PodState.IMPACT, now);
                    try { payload.onImpact(current(now)); }
                    catch (RuntimeException ex) { fail(now, ex); }
                }
            }
            case IMPACT -> {
                if (now - stateSince >= IMPACT_SETTLE_TICKS) setState(PodState.OPENING, now);
            }
            case OPENING -> {
                if (now - stateSince >= OPEN_TICKS && !deployAttempted) {
                    deployAttempted = true;
                    try {
                        boolean success = payload.deploy(current(now));
                        // A synchronous callback can trigger external unload/removal hooks.
                        if (state != PodState.OPENING || cleaned) return;
                        if (success) setState(PodState.DEPLOYED, now);
                        else { failure = "payload deployment refused"; abort(now); }
                    } catch (RuntimeException ex) { fail(now, ex); }
                }
            }
            case DEPLOYED -> {
                if (now - stateSince >= cleanupDelayTicks) {
                    setState(PodState.CLEANUP, now);
                    cleanup(now);
                }
            }
            default -> { }
        }
    }

    public void abort(long now) {
        if (state.terminal()) return;
        // Deployment is committed; removing the empty shell must not undo its payload.
        if (state == PodState.DEPLOYED) {
            setState(PodState.CLEANUP, now);
            cleanup(now);
            return;
        }
        setState(PodState.ABORTED, now);
        try { payload.abort(current(now)); }
        catch (RuntimeException ex) { failure = ex.toString(); }
        finally { cleanup(now); }
    }

    private void cleanup(long now) {
        if (cleaned) return;
        cleaned = true;
        try { payload.cleanup(current(now)); }
        catch (RuntimeException ex) { failure = ex.toString(); }
    }

    private void fail(long now, RuntimeException ex) { failure = ex.toString(); abort(now); }
    private void setState(PodState next, long now) { state = next; stateSince = now; }
    public PodState state() { return state; }
    public java.util.UUID occupantUuid() { return payload.occupantUuid(launch); }
    public long stateSince() { return stateSince; }
    public String failure() { return failure; }
    public boolean cleaned() { return cleaned; }
}
