package com.myhd2.hd2mission;

import net.neoforged.neoforge.common.ModConfigSpec;

/** Configurable POC values. Shared supply orders do not use reinforcement charges or timers. */
public final class SupplyConfig {
    private SupplyConfig() {}
    public static final ModConfigSpec SPEC;
    public static final ModConfigSpec.BooleanValue ENABLED;
    public static final ModConfigSpec.BooleanValue REFUND;
    public static final ModConfigSpec.IntValue COOLDOWN;
    public static final ModConfigSpec.IntValue MEDICINE;
    /** 2026-12-19: supply pod health. Incoming damage is reduced by POD_ARMOR, then subtracted. */
    public static final ModConfigSpec.IntValue POD_HEALTH;
    /** Fraction of incoming damage absorbed by the pod's armour (0 = none, 0.9 = 90%). */
    public static final ModConfigSpec.DoubleValue POD_ARMOR;
    static {
        var builder = new ModConfigSpec.Builder();
        builder.push("supply");
        ENABLED=builder.define("enabled",true);
        REFUND=builder.define("refundFailedDelivery",true);
        COOLDOWN=builder.defineInRange("teamCooldownTicks",1600,0,72000);
        MEDICINE=builder.defineInRange("stimChargesPerBox",2,0,64);
        POD_HEALTH=builder.defineInRange("podHealth",300,1,100000);
        POD_ARMOR=builder.defineInRange("podArmor",0.5,0.0,0.9);
        builder.pop();
        SPEC=builder.build();
    }
}
