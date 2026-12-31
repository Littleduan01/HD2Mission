package com.myhd2.hd2mission.core;

/**
 * Pure logical drop, deployment, and retraction timeline for the evacuation beacon.
 * Advances independently of whether the landing pad chunk is loaded on the server.
 */
public final class EvacBeaconTimeline {
    public static final int STOWED_MODEL = 230013;
    public static final int DEPLOYED_MODEL = 230014;
    public static final int LANDED_MODEL = 230015;
    public static final int RETRACTED_MODEL = 230016;
    public static final int LID_HIDDEN_TICKS = 16;
    public static final int BEAM_MODEL = 230019;
    public static final int DEPLOY_FRAME_MODEL_BASE = 230020;
    public static final int FALL_FRAME_MODEL_BASE = 230060;
    public static final int RETRACT_FRAME_MODEL_BASE = 230080;
    public static final int SEAL_FRAME_MODEL_BASE = 230090;

    public static final int MIN_TRANSIT_TICKS = 20;
    public static final int MAX_TRANSIT_TICKS = 80;
    public static final int FALL_TICKS = 32;
    public static final int DEPLOY_TICKS = 48;
    public static final int SEAL_TICKS = 12;
    public static final int RETRACT_HOLD_TICKS = 8;
    public static final int TOTAL_RETRACT_TICKS = DEPLOY_TICKS + SEAL_TICKS + RETRACT_HOLD_TICKS;

    public static final double EMBED_DEPTH = 3.25D;
    public static final double MAX_DROP_HEIGHT = 32.0D;
    public static final double HEIGHT = 5.5D;

    public enum Stage {
        PENDING,
        IN_TRANSIT,
        DROPPING,
        DEPLOYING,
        DEPLOYED,
        RETRACTING,
        RETRACTED
    }

    private long launchedAt = -1L;
    private long retractingAt = -1L;
    private boolean retracted;
    private boolean impactConsumed;
    private boolean readyAnnounced;
    private int transitTicks;
    private double dropHeight;

    public boolean launch(long now, double distanceToDropStart, double dropHeight) {
        if (launchedAt >= 0L || retracted || now < 0L
                || !Double.isFinite(distanceToDropStart) || distanceToDropStart < 0.0D
                || !Double.isFinite(dropHeight) || dropHeight < 8.0D) {
            return false;
        }
        this.transitTicks = Math.clamp((int) Math.ceil(distanceToDropStart / 6.0D),
                MIN_TRANSIT_TICKS, MAX_TRANSIT_TICKS);
        this.dropHeight = dropHeight;
        this.launchedAt = now;
        this.impactConsumed = false;
        this.readyAnnounced = false;
        return true;
    }

    public boolean active() {
        return launchedAt >= 0L;
    }

    public boolean retracting() {
        return retractingAt >= 0L && !retracted;
    }

    public boolean retracted() {
        return retracted;
    }

    public int transitTicks() {
        return transitTicks;
    }

    public double dropHeight() {
        return dropHeight;
    }

    public long ageAt(long now) {
        return launchedAt < 0L ? -1L : Math.max(0L, now - launchedAt);
    }

    public Stage stageAt(long now) {
        if (retracted) return Stage.RETRACTED;
        if (retractingAt >= 0L) {
            return Math.max(0L, now - retractingAt) >= TOTAL_RETRACT_TICKS
                    ? Stage.RETRACTED : Stage.RETRACTING;
        }
        if (launchedAt < 0L) return Stage.PENDING;
        long age = Math.max(0L, now - launchedAt);
        if (age < transitTicks) return Stage.IN_TRANSIT;
        long fallAge = age - transitTicks;
        if (fallAge <= FALL_TICKS) return Stage.DROPPING;
        long deployAge = fallAge - FALL_TICKS;
        return deployAge < DEPLOY_TICKS ? Stage.DEPLOYING : Stage.DEPLOYED;
    }

    public double fallY(double padY, long fallAge) {
        long clamped = Math.clamp(fallAge, 0L, FALL_TICKS);
        double progress = (double) clamped / FALL_TICKS;
        return padY + dropHeight - (dropHeight + EMBED_DEPTH) * progress * progress;
    }

    public double bodyYAt(double padY, long now) {
        Stage stage = stageAt(now);
        if (stage == Stage.DROPPING) {
            long fallAge = Math.max(0L, now - launchedAt) - transitTicks;
            return fallY(padY, fallAge);
        }
        return padY - EMBED_DEPTH;
    }

    public double previousFallClearanceHeight(long now) {
        if (launchedAt < 0L) return 0.0D;
        long fallAge = Math.max(0L, now - launchedAt) - transitTicks;
        return Math.max(0.0D, fallY(0.0D, Math.max(0L, fallAge - 1L)));
    }

    public int modelAt(long now) {
        return switch (stageAt(now)) {
            case PENDING, IN_TRANSIT -> STOWED_MODEL;
            case DROPPING -> {
                long fallAge = Math.max(0L, now - launchedAt) - transitTicks;
                yield fallAge == FALL_TICKS ? LANDED_MODEL
                        : fallAge < 2 ? STOWED_MODEL : FALL_FRAME_MODEL_BASE + (int) (fallAge / 2);
            }
            case DEPLOYING -> {
                long deployAge = Math.max(0L, now - launchedAt) - transitTicks - FALL_TICKS;
                yield deployModel(deployAge);
            }
            case DEPLOYED -> DEPLOYED_MODEL;
            case RETRACTING -> retractModel(Math.max(0L, now - retractingAt));
            case RETRACTED -> RETRACTED_MODEL;
        };
    }

    /**
     * Marks touchdown impact as handled once {@code fallAge >= FALL_TICKS}.
     * Only returns {@code true} when the pad chunk was actively loaded at the exact touchdown tick,
     * preventing retroactive crush damage or landing SFX when players approach an already-landed beacon later.
     */
    public boolean consumeTouchdownImpact(long now, boolean padLoaded) {
        if (launchedAt < 0L || impactConsumed) return false;
        long fallAge = Math.max(0L, now - launchedAt) - transitTicks;
        if (fallAge < FALL_TICKS) return false;
        impactConsumed = true;
        return padLoaded && fallAge == FALL_TICKS;
    }

    /** True only when deployment just finished within the live animation window (for audible door-open SFX). */
    public boolean deployedJustNow(long now) {
        if (launchedAt < 0L) return false;
        long deployDoneAge = (long) transitTicks + FALL_TICKS + DEPLOY_TICKS;
        long age = Math.max(0L, now - launchedAt);
        return age >= deployDoneAge && age <= deployDoneAge + 2L;
    }

    public boolean consumeReadyAnnouncement(long now, boolean materialized) {
        if (readyAnnounced || !materialized || stageAt(now) != Stage.DEPLOYED) return false;
        readyAnnounced = true;
        return true;
    }

    public boolean beginRetract(long now, boolean hadMaterializedTerminal) {
        if (launchedAt < 0L || retractingAt >= 0L || retracted) return false;
        if (!hadMaterializedTerminal) {
            finishRetract();
            return false;
        }
        retractingAt = now;
        return true;
    }

    public boolean shouldFinishRetract(long now, boolean hasDisplay) {
        return retractingAt >= 0L && (!hasDisplay || Math.max(0L, now - retractingAt) >= TOTAL_RETRACT_TICKS);
    }

    public void finishRetract() {
        reset();
        retracted = true;
    }

    public void reset() {
        launchedAt = -1L;
        retractingAt = -1L;
        retracted = false;
        impactConsumed = false;
        readyAnnounced = false;
        transitTicks = 0;
        dropHeight = 0.0D;
    }

    public static int deployModel(long age) {
        return age >= DEPLOY_TICKS ? DEPLOYED_MODEL
                : age < 2 ? LANDED_MODEL : DEPLOY_FRAME_MODEL_BASE + (int) (age / 2);
    }

    public static int retractModel(long age) {
        if (age < DEPLOY_TICKS) {
            long remain = DEPLOY_TICKS - age;
            return remain >= LID_HIDDEN_TICKS ? deployModel(remain)
                    : RETRACT_FRAME_MODEL_BASE + (int) (remain / 2);
        }
        if (age < DEPLOY_TICKS + SEAL_TICKS) {
            int closeFrame = (int) ((age - DEPLOY_TICKS) / 2);
            return closeFrame == 0 ? RETRACT_FRAME_MODEL_BASE : SEAL_FRAME_MODEL_BASE + closeFrame;
        }
        return RETRACTED_MODEL;
    }
}
