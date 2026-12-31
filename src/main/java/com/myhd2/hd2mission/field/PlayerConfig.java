package com.myhd2.hd2mission.field;

import net.neoforged.neoforge.common.ModConfigSpec;

/** All durations are server ticks. Capture one immutable policy per attempt. */
public final class PlayerConfig {
    private PlayerConfig(){}
    private static ModConfigSpec.BooleanValue enabled,diveCancels,diveEnabled;
    private static ModConfigSpec.IntValue capacity,windup,duration,recovery,cooldown,refill;

    public static void define(ModConfigSpec.Builder b) {
        b.comment("-B/C. New settings apply to the next mission.").push("fieldMedic");
        enabled=b.define("enabled",true);
        capacity=b.defineInRange("capacity",4,1,64);
        windup=b.defineInRange("windupTicks",8,1,200);
        duration=b.defineInRange("effectTicks",70,1,600);
        recovery=b.defineInRange("recoveryTicks",6,1,200);
        cooldown=b.defineInRange("cooldownTicks",60,0,3600);
        refill=b.defineInRange("reinforceCount",4,0,64);
        diveCancels=b.define("diveCancelsWindup",true);
        b.pop();
        diveEnabled=b.define("enableDive",true);
    }

    public static boolean diveEnabled(){return diveEnabled.get();}

    public static FieldKit.Rules snapshot() {
        return new FieldKit.Rules(enabled.get(),capacity.get(),windup.get(),
            duration.get(),recovery.get(),cooldown.get(),refill.get(),diveCancels.get());
    }
}
