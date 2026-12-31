package com.myhd2.hd2mission.core;

/** POC gameplay values. None are claimed as canonical Helldivers 2 numbers. */
public record MissionLifeConfig(
        boolean enabled,
        int baseReinforcements,
        int reinforcementsPerPlayer,
        boolean emergencyAutoReinforce,
        long autoReinforceDelayTicks,
        int maxPendingReinforces,
        long spawnProtectionTicks,
        long wipeConfirmDelayTicks,
        long podTimeoutTicks,
        double podSpawnAltitude,
        int safeLandingAttempts,
        long supplyReplenishDelayTicks) {

    public MissionLifeConfig {
        if (baseReinforcements < 0 || reinforcementsPerPlayer < 0) {
            throw new IllegalArgumentException("reinforcements cannot be negative");
        }
        if (autoReinforceDelayTicks < 0 || maxPendingReinforces < 1
                || spawnProtectionTicks < 0 || wipeConfirmDelayTicks < 0
                || podTimeoutTicks < 1 || podSpawnAltitude < 1.0 || safeLandingAttempts < 1
                || supplyReplenishDelayTicks < 0) {
            throw new IllegalArgumentException("invalid mission-life bounds");
        }
    }

    public static MissionLifeConfig pocDefaults() {
        return new MissionLifeConfig(true, 5, 1, true,
                60L, 4, 60L, 40L, 20L * 30L, 60.0D, 24, 20L * 90L);
    }
}
