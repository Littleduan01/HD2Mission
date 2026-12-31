package com.myhd2.hd2mission.core;

/**
 * Pickup crate variants. The 4-box Resupply Pod continues to use STANDARD behavior;
 * GRENADE, STIM, and AMMO are standalone world/POI pickup crates.
 */
public enum SupplyCrateVariant {
    STANDARD(0, "supply", "补给"),
    GRENADE(1, "supply_grenade", "手雷补给盒"),
    STIM(2, "supply_stim", "治疗针盒"),
    AMMO(3, "supply_ammo", "子弹补给箱");

    public final int id;
    public final String textureName;
    public final String displayName;

    SupplyCrateVariant(int id, String textureName, String displayName) {
        this.id = id;
        this.textureName = textureName;
        this.displayName = displayName;
    }

    public static SupplyCrateVariant fromId(int id) {
        for (SupplyCrateVariant v : values()) {
            if (v.id == id) return v;
        }
        return STANDARD;
    }

    public static SupplyCrateVariant fromName(String name) {
        if (name == null) return STANDARD;
        for (SupplyCrateVariant v : values()) {
            if (v.name().equalsIgnoreCase(name)) return v;
        }
        return STANDARD;
    }

    public static final SupplyCrateVariant[] POI_VARIANTS = {GRENADE, STIM, AMMO};
}
