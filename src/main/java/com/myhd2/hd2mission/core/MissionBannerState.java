package com.myhd2.hd2mission.core;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Pure-JDK state machine for the Helldivers 2 death banner ("阵亡") and
 * objective/mission completion banner ("目标达成").
 * Tracks independent timelines and a bounded FIFO queue for consecutive objective completions.
 */
public final class MissionBannerState {
    public static final long DEATH_DURATION_MS = 5000L;
    public static final long DEATH_FADE_IN_MS = 220L;
    public static final long DEATH_FADE_OUT_MS = 550L;

    public static final long OBJECTIVE_DURATION_MS = 4600L;
    public static final long OBJECTIVE_FADE_IN_MS = 260L;
    public static final long OBJECTIVE_FADE_OUT_MS = 550L;

    public static final int MAX_OBJECTIVE_QUEUE = 8;
    public static final int MAX_TEXT_LENGTH = 64;

    public record DeathView(String cause, long elapsedMs, float alpha, float enterProgress) {}

    public record ObjectiveView(String title, String subtitle, int requisition, int xp,
                                long elapsedMs, float alpha, float enterProgress) {}

    private record QueuedObjective(String title, String subtitle, int requisition, int xp) {}

    private String deathCause;
    private long deathStartMs;
    private long deathEndMs;

    private QueuedObjective activeObjective;
    private long objectiveStartMs;
    private final Deque<QueuedObjective> objectiveQueue = new ArrayDeque<>();

    public void showDeath(String cause, long nowMs) {
        String safe = sanitize(cause, "敌方火力");
        this.deathCause = safe;
        this.deathStartMs = nowMs;
        this.deathEndMs = nowMs + DEATH_DURATION_MS;
    }

    /** Smoothly dismisses an active death banner early (e.g. player reinforced back alive). */
    public void fadeDeathEarly(long nowMs) {
        if (deathCause == null) return;
        long earlyEnd = nowMs + DEATH_FADE_OUT_MS;
        if (earlyEnd < deathEndMs) {
            deathEndMs = earlyEnd;
        }
    }

    public void enqueueObjective(String title, String subtitle, int requisition, int xp, long nowMs) {
        String safeTitle = sanitize(title, "目标达成");
        String safeSub = sanitize(subtitle, "");
        int safeReq = Math.max(0, requisition);
        int safeXp = Math.max(0, xp);
        QueuedObjective entry = new QueuedObjective(safeTitle, safeSub, safeReq, safeXp);
        if (activeObjective == null) {
            activeObjective = entry;
            objectiveStartMs = nowMs;
            return;
        }
        if (objectiveQueue.size() >= MAX_OBJECTIVE_QUEUE) {
            objectiveQueue.pollFirst();
        }
        objectiveQueue.addLast(entry);
    }

    public DeathView currentDeath(long nowMs) {
        if (deathCause == null) return null;
        if (nowMs >= deathEndMs) {
            deathCause = null;
            return null;
        }
        long elapsed = Math.max(0L, nowMs - deathStartMs);
        long remain = Math.max(0L, deathEndMs - nowMs);
        float enter = Math.clamp(elapsed / (float) DEATH_FADE_IN_MS, 0.0F, 1.0F);
        float exit = Math.clamp(remain / (float) DEATH_FADE_OUT_MS, 0.0F, 1.0F);
        float alpha = easeOut(enter) * exit;
        return new DeathView(deathCause, elapsed, alpha, easeOut(enter));
    }

    public ObjectiveView currentObjective(long nowMs) {
        while (activeObjective != null && nowMs >= objectiveStartMs + OBJECTIVE_DURATION_MS) {
            activeObjective = objectiveQueue.pollFirst();
            objectiveStartMs = nowMs;
        }
        if (activeObjective == null) return null;
        long elapsed = Math.max(0L, nowMs - objectiveStartMs);
        long remain = Math.max(0L, (objectiveStartMs + OBJECTIVE_DURATION_MS) - nowMs);
        float enter = Math.clamp(elapsed / (float) OBJECTIVE_FADE_IN_MS, 0.0F, 1.0F);
        float exit = Math.clamp(remain / (float) OBJECTIVE_FADE_OUT_MS, 0.0F, 1.0F);
        float alpha = easeOut(enter) * exit;
        return new ObjectiveView(
                activeObjective.title(),
                activeObjective.subtitle(),
                activeObjective.requisition(),
                activeObjective.xp(),
                elapsed,
                alpha,
                easeOut(enter));
    }

    public int queuedObjectives() {
        return objectiveQueue.size();
    }

    public void clearAll() {
        deathCause = null;
        deathStartMs = 0L;
        deathEndMs = 0L;
        activeObjective = null;
        objectiveStartMs = 0L;
        objectiveQueue.clear();
    }

    private static float easeOut(float t) {
        float inv = 1.0F - Math.clamp(t, 0.0F, 1.0F);
        return 1.0F - inv * inv;
    }

    public static String sanitize(String raw, String fallback) {
        if (raw == null) return fallback;
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return fallback;
        StringBuilder sb = new StringBuilder(Math.min(trimmed.length(), MAX_TEXT_LENGTH));
        for (int i = 0; i < trimmed.length() && sb.length() < MAX_TEXT_LENGTH; i++) {
            char c = trimmed.charAt(i);
            if (!Character.isISOControl(c)) sb.append(c);
        }
        return sb.isEmpty() ? fallback : sb.toString();
    }
}
