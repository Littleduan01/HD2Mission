package com.myhd2.hd2mission;

import com.myhd2.hd2mission.core.MissionLifeConfig;
import net.neoforged.neoforge.common.ModConfigSpec;

/** Server/common config. Gameplay values are POC until backed by traceable HD2 data. */
public final class HD2MissionConfig {
    public static final ModConfigSpec SPEC;

    private static final ModConfigSpec.BooleanValue ENABLED;
    private static final ModConfigSpec.IntValue BASE_REINFORCEMENTS;
    private static final ModConfigSpec.IntValue REINFORCEMENTS_PER_PLAYER;
    private static final ModConfigSpec.BooleanValue EMERGENCY_AUTO;
    private static final ModConfigSpec.IntValue AUTO_DELAY;
    private static final ModConfigSpec.IntValue MAX_PENDING;
    private static final ModConfigSpec.IntValue SPAWN_PROTECTION;
    private static final ModConfigSpec.IntValue WIPE_CONFIRM_DELAY;
    private static final ModConfigSpec.IntValue POD_TIMEOUT;
    private static final ModConfigSpec.DoubleValue POD_ALTITUDE;
    private static final ModConfigSpec.IntValue SAFE_LANDING_ATTEMPTS;
    private static final ModConfigSpec.IntValue SUPPLY_REPLENISH_DELAY;
    private static final ModConfigSpec.DoubleValue ORBIT_NEARBY_KM;
    private static final ModConfigSpec.IntValue ORBIT_CRUISE_MIN_MS;
    private static final ModConfigSpec.IntValue ORBIT_CRUISE_MAX_MS;
    private static final ModConfigSpec.IntValue ORBIT_WARP_MS;
    private static final ModConfigSpec.DoubleValue ORBIT_SHAKE_SCALE;
    private static final ModConfigSpec.BooleanValue ORBIT_LEGACY_BOARDING_COPY;

    static {
        ModConfigSpec.Builder b = new ModConfigSpec.Builder();
        b.comment(" mission life. Values are POC unless documented otherwise.")
                .push("life");
        ENABLED = b.define("enabled", true);
        BASE_REINFORCEMENTS = b.defineInRange("baseReinforcements", 5, 0, 1000);
        REINFORCEMENTS_PER_PLAYER = b.defineInRange("reinforcementsPerPlayer", 1, 0, 100);
        EMERGENCY_AUTO = b.define("emergencyAutoReinforce", true);
        AUTO_DELAY = b.defineInRange("autoReinforceDelayTicks", 60, 0, 20 * 60);
        MAX_PENDING = b.defineInRange("maxPendingReinforces", 4, 1, 16);
        SPAWN_PROTECTION = b.defineInRange("spawnProtectionTicks", 60, 0, 20 * 30);
        WIPE_CONFIRM_DELAY = b.defineInRange("wipeConfirmDelayTicks", 40, 0, 20 * 30);
        POD_TIMEOUT = b.defineInRange("podTimeoutTicks", 20 * 30, 20, 20 * 180);
        POD_ALTITUDE = b.defineInRange("podSpawnAltitude", 60.0D, 8.0D, 512.0D);
        SAFE_LANDING_ATTEMPTS = b.defineInRange("safeLandingAttempts", 24, 1, 128);
        //  #7: 90s supply clock (20 * 90 ticks) after the pool hits zero.
        SUPPLY_REPLENISH_DELAY = b.defineInRange("supplyReplenishDelayTicks", 20 * 90, 0, 20 * 180);
        b.pop();
        b.comment(" orbital bridge, cruise and FTL warp parameters.")
                .push("orbit");
        ORBIT_NEARBY_KM = b.defineInRange("nearbyThresholdKm", 50.0D, 0.0D, 2000.0D);
        ORBIT_CRUISE_MIN_MS = b.defineInRange("samePlanetMinMs", 4500, 2000, 12000);
        ORBIT_CRUISE_MAX_MS = b.defineInRange("samePlanetMaxMs", 11500, 4000, 20000);
        ORBIT_WARP_MS = b.defineInRange("warpDurationMs", 9000, 4000, 18000);
        ORBIT_SHAKE_SCALE = b.defineInRange("cameraShakeScale", 1.0D, 0.0D, 1.0D);
        ORBIT_LEGACY_BOARDING_COPY = b.define("useLegacyBoardingCopy", false);
        b.pop();
        com.myhd2.hd2mission.field.PlayerConfig.define(b);
        SPEC = b.build();
    }

    private HD2MissionConfig() {}

    public static MissionLifeConfig snapshot() {
        return new MissionLifeConfig(
                ENABLED.get(),
                BASE_REINFORCEMENTS.get(),
                REINFORCEMENTS_PER_PLAYER.get(),
                EMERGENCY_AUTO.get(),
                AUTO_DELAY.get(),
                MAX_PENDING.get(),
                SPAWN_PROTECTION.get(),
                WIPE_CONFIRM_DELAY.get(),
                POD_TIMEOUT.get(),
                POD_ALTITUDE.get(),
                SAFE_LANDING_ATTEMPTS.get(),
                SUPPLY_REPLENISH_DELAY.get());
    }

    public static com.myhd2.hd2mission.starmap.OrbitNav.Config orbitConfig() {
        try {
            return new com.myhd2.hd2mission.starmap.OrbitNav.Config(
                    ORBIT_NEARBY_KM.get(),
                    ORBIT_CRUISE_MIN_MS.get(),
                    ORBIT_CRUISE_MAX_MS.get(),
                    ORBIT_WARP_MS.get());
        } catch (IllegalStateException unloaded) {
            return com.myhd2.hd2mission.starmap.OrbitNav.Config.DEFAULT;
        }
    }

    public static double orbitShakeScale() {
        try { return ORBIT_SHAKE_SCALE.get(); }
        catch (IllegalStateException unloaded) { return 1.0D; }
    }

    public static boolean legacyBoardingCopy() {
        try { return ORBIT_LEGACY_BOARDING_COPY.get(); }
        catch (IllegalStateException unloaded) { return false; }
    }
}
