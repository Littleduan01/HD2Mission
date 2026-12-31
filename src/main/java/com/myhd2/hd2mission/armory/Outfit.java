package com.myhd2.hd2mission.armory;

import com.myhd2.hd2mission.grenade.GrenadeType;
import com.myhd2.hd2mission.launch.Equipment;
import java.util.List;
import java.util.Set;

/** Persistent cosmetic selection and deck-only equipment defaults. */
public record Outfit(String helmet, String armor, String cape, String primary, String secondary, String grenade) {
    public static final int MAX_RAW = 200;
    public static final Outfit DEFAULT = new Outfit("basic","basic","gold","-","-",GrenadeType.FRAG.token());

    public Outfit(String helmet, String armor, String cape, String primary, String secondary) {
        this(helmet,armor,cape,primary,secondary,GrenadeType.FRAG.token());
    }

    /** v1 rows predate the carried grenade and stay frag. */
    public static Outfit read(String raw) {
        if (raw == null || raw.length() > MAX_RAW) return null;
        var f=raw.split("[|]",-1);
        boolean v1=f.length==6 && f[0].equals("v1");
        boolean v2=f.length==7 && f[0].equals("v2");
        if ((!v1 && !v2) || !piece(f[1]) || !piece(f[2])
                || !Set.of("gold","green","none").contains(f[3])
                || !item(f[4]) || !item(f[5]) || (!f[4].equals("-") && f[4].equals(f[5]))) return null;
        String carried=v2 ? f[6] : GrenadeType.FRAG.token();
        if (GrenadeType.parse(carried)==null) return null;
        return new Outfit(f[1],f[2],f[3],f[4],f[5],carried);
    }
    private static boolean item(String s) { return s.equals("-") || Equipment.validId(s); }
    private static boolean piece(String s) { return s.equals("basic") || s.equals("scout"); }
    public String encode() { return String.join("|","v2",helmet,armor,cape,primary,secondary,grenade); }
    public String model() { return "hd2_"+helmet+"_"+armor; }
    public boolean scout() { return armor.equals("scout"); }
    public boolean available(List<Equipment.Choice> choices) {
        return (primary.equals("-") || choices.stream().anyMatch(c -> c.primary() && primary.equals(c.id())))
            && (secondary.equals("-") || choices.stream().anyMatch(c -> !c.primary() && secondary.equals(c.id())));
    }
}
