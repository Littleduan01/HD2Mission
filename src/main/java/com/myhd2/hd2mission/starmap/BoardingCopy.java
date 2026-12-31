package com.myhd2.hd2mission.starmap;

/**
 * Centralized boarding banner and drop-bay prompt copy.
 * Defaults to "进入喷射舱"; set -Dhd2mission.starmap.legacyBoardingCopy=true
 * (or HD2MissionConfig orbit.useLegacyBoardingCopy) to restore "请进入空降舱".
 */
public final class BoardingCopy {
    public static final String JET_PHRASE = "进入喷射舱";
    public static final String LEGACY_PHRASE = "请进入空降舱";
    public static final String READY_PHRASE = "准备出击";
    private static volatile boolean legacyConfig;

    private BoardingCopy() {}

    public static void setLegacy(boolean legacy) { legacyConfig = legacy; }

    public static boolean legacy() {
        String prop = System.getProperty("hd2mission.starmap.legacyBoardingCopy");
        if (prop != null) return Boolean.parseBoolean(prop);
        return legacyConfig;
    }

    public static String phrase() { return legacy() ? LEGACY_PHRASE : JET_PHRASE; }

    public static String podNoun() { return legacy() ? "空降舱" : "喷射舱"; }

    public static String beltTextureKey() { return legacy() ? "boarding_legacy" : "boarding"; }

    public static String bayPrompt(int bayIndex) {
        return bayPrompt(bayIndex, "E");
    }

    public static String bayPrompt(int bayIndex, String interactLabel) {
        return interactLabel + "   " + phrase() + "   0" + (bayIndex + 1);
    }

    public static String bayLocking() { return "正在锁定舱位…"; }

    public static String bayNeedMission() { return "请先在星图确认任务"; }

    public static String bayInTransit() { return "航行中，请等待抵达任务区"; }

    public static String serverDenyNoMission() { return "请先确认任务，再靠近" + podNoun(); }

    public static String serverDenyNotArrived() { return "驱逐舰尚未抵达任务区，请等待航行完成"; }

    public static String serverDenyInTransit() { return "驱逐舰航行中，请等待抵达后再操作"; }

    public static String nearbyReady() { return "已就位"; }
}
