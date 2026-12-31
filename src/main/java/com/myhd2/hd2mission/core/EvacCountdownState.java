package com.myhd2.hd2mission.core;

import java.util.Locale;
import java.util.Objects;

/**
 * Authoritative extraction countdown state synchronized between the top-of-screen HUD
 * and the evacuation beacon's physical 3D screen.
 */
public record EvacCountdownState(Mode mode, int remainingTicks, int totalTicks,
                                 int secondaryTicks, boolean paused) {
    public static final int ABORT_BANNER_TICKS = 70;
    public static final int ABSENCE_LIMIT_TICKS = 400;
    public static final int BOARDED_LIMIT_TICKS = 400;
    public static final EvacCountdownState HIDDEN =
            new EvacCountdownState(Mode.HIDDEN, 0, 1, 0, true);

    public enum Mode {
        HIDDEN,
        ARRIVAL,
        HOVERING,
        SUPPORTING,
        LANDING,
        BOARDING_READY,
        BOARDING_COUNTDOWN,
        DEPARTING,
        ABSENCE_WARNING,
        ABORTED
    }

    public EvacCountdownState {
        Objects.requireNonNull(mode, "mode");
        remainingTicks = Math.max(0, remainingTicks);
        totalTicks = Math.max(1, totalTicks);
        secondaryTicks = Math.max(0, secondaryTicks);
    }

    public boolean visible() {
        return mode != Mode.HIDDEN;
    }

    public boolean hasPrimaryClock() {
        return switch (mode) {
            case ARRIVAL, HOVERING, BOARDING_COUNTDOWN, ABSENCE_WARNING -> true;
            default -> false;
        };
    }

    public float progress(int ticks) {
        if (!hasPrimaryClock() && mode != Mode.LANDING && mode != Mode.DEPARTING && mode != Mode.ABORTED) {
            return 1.0F;
        }
        return Math.clamp(Math.max(0, ticks) / (float) totalTicks, 0.0F, 1.0F);
    }

    public String title() {
        return switch (mode) {
            case HIDDEN -> "";
            case ARRIVAL -> "鹈鹕-1 抵达倒计时";
            case HOVERING -> "鹈鹕-1 悬停火力掩护";
            case SUPPORTING -> "鹈鹕-1 空中支援待命";
            case LANDING -> "鹈鹕-1 正在着陆";
            case BOARDING_READY -> "鹈鹕-1 已着陆 · 登上尾舱坡道";
            case BOARDING_COUNTDOWN -> "鹈鹕-1 起飞倒计时";
            case DEPARTING -> "鹈鹕-1 正在升空撤离";
            case ABSENCE_WARNING -> "警告 · 返回撤离区域";
            case ABORTED -> "撤离呼叫已取消";
        };
    }

    public String secondaryLabel() {
        if (mode == Mode.ABSENCE_WARNING && secondaryTicks > 0) {
            return "抵达暂停 " + formatClock(secondaryTicks);
        }
        return "";
    }

    /** Compact status header sized for the physical 3D screen on the evacuation beacon. */
    public String screenTitle() {
        return switch (mode) {
            case HIDDEN -> "";
            case ARRIVAL -> "鹈鹕-1 抵达";
            case HOVERING -> "悬停掩护";
            case SUPPORTING -> "空中支援";
            case LANDING -> "正在着陆";
            case BOARDING_READY -> "请登机";
            case BOARDING_COUNTDOWN -> "起飞倒计时";
            case DEPARTING -> "正在离场";
            case ABSENCE_WARNING -> "返回撤离区";
            case ABORTED -> "撤离已取消";
        };
    }

    public String screenSecondaryLabel() {
        return secondaryLabel();
    }

    public static int displaySeconds(int ticks) {
        return Math.max(0, (ticks + 19) / 20);
    }

    public static String formatClock(int ticks) {
        int totalSeconds = displaySeconds(ticks);
        return String.format(Locale.ROOT, "%02d:%02d", totalSeconds / 60, totalSeconds % 60);
    }

    public static EvacCountdownState fromRun(ExtractionRun run, long now, int totalArrivalTicks, int diveTicks) {
        if (run == null) return HIDDEN;
        int remaining = run.remaining(now);
        int absence = run.absenceRemaining();
        int safeDive = Math.max(0, diveTicks);
        int safeArrival = Math.max(1, totalArrivalTicks);
        int etaTicks = switch (run.phase()) {
            case WAITING -> remaining + safeDive;
            case APPROACH -> remaining;
            default -> 0;
        };
        if (!run.isTerminal() && absence > 0) {
            return new EvacCountdownState(Mode.ABSENCE_WARNING, absence, ABSENCE_LIMIT_TICKS, etaTicks, false);
        }
        return switch (run.phase()) {
            case WAITING, APPROACH -> new EvacCountdownState(Mode.ARRIVAL, etaTicks, safeArrival, 0, false);
            case HOVERING -> new EvacCountdownState(Mode.HOVERING, remaining, PelicanFlight.HOVER_TICKS, 0, false);
            case SUPPORTING -> new EvacCountdownState(Mode.SUPPORTING, 0, 1, 0, true);
            case LANDING -> new EvacCountdownState(Mode.LANDING, remaining, PelicanFlight.LANDING_TICKS, 0, false);
            case BOARDING -> run.hasBoarded()
                    ? new EvacCountdownState(Mode.BOARDING_COUNTDOWN, remaining, BOARDED_LIMIT_TICKS, 0, false)
                    : new EvacCountdownState(Mode.BOARDING_READY, 1, 1, 0, true);
            case DEPARTING -> new EvacCountdownState(Mode.DEPARTING, remaining,
                    PelicanFlight.TAKEOFF_TICKS + PelicanFlight.EXIT_TICKS, 0, false);
            case COMPLETE -> HIDDEN;
            case ABORTED -> new EvacCountdownState(Mode.ABORTED, ABORT_BANNER_TICKS, ABORT_BANNER_TICKS, 0, false);
        };
    }
}
