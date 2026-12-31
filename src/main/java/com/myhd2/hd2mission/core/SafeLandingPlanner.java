package com.myhd2.hd2mission.core;

import java.util.Optional;

/**
 * Bounded safe-landing selector. World/chunk/block checks stay in the server adapter.
 */
public final class SafeLandingPlanner {
    @FunctionalInterface
    public interface Probe {
        Optional<LandingPoint> probe(int attempt);
    }

    private SafeLandingPlanner() {}

    public static Result find(int maxAttempts, Probe probe, LandingPoint fallback) {
        if (maxAttempts < 1) throw new IllegalArgumentException("maxAttempts < 1");
        for (int i = 0; i < maxAttempts; i++) {
            Optional<LandingPoint> point = probe.probe(i);
            if (point != null && point.isPresent()) {
                return new Result(point.get(), i + 1, false);
            }
        }
        return new Result(fallback, maxAttempts, true);
    }

    /** Both the primary candidates and final fallback are verified by the same world adapter. */
    public static Result findChecked(int maxAttempts, Probe primary, Probe fallback) {
        if (maxAttempts < 1) throw new IllegalArgumentException("maxAttempts < 1");
        for (int i = 0; i < maxAttempts; i++) {
            boolean last = i == maxAttempts - 1;
            Optional<LandingPoint> point = (last ? fallback : primary).probe(i);
            if (point != null && point.isPresent()) return new Result(point.get(), i + 1, last);
        }
        return new Result(null, maxAttempts, true);
    }

    public record Result(LandingPoint point, int attempts, boolean fallback) {
        public boolean found() { return point != null; }
    }
}
