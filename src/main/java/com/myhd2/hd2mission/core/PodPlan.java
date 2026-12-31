package com.myhd2.hd2mission.core;

import java.util.UUID;

public record PodPlan(
        UUID podInstanceId,
        UUID occupantUuid,
        String missionKey,
        LandingPoint target,
        double spawnAltitude,
        long spawnTick,
        long timeoutTick,
        boolean usedFallback) {

    public PodPlan {
        if (podInstanceId == null || occupantUuid == null || missionKey == null || target == null) {
            throw new IllegalArgumentException("pod plan identifiers/target cannot be null");
        }
        if (spawnAltitude < 1.0 || timeoutTick <= spawnTick) {
            throw new IllegalArgumentException("invalid pod timing/altitude");
        }
    }
}
