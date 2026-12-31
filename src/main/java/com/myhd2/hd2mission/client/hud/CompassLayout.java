package com.myhd2.hd2mission.client.hud;

/**
 * Single source of truth for top-compass bar geometry.
 * Pure math only — safe for offline JUnit verification without a client instance.
 */
public final class CompassLayout {

    private CompassLayout() {
    }

    public static int barWidth(int guiWidth) {
        return Math.clamp(Math.round(guiWidth * 0.34F), 140, Math.max(140, guiWidth - 160));
    }

    public static int centerX(int guiWidth) {
        return guiWidth / 2;
    }

    public static int topY(int guiHeight) {
        return Math.max(4, Math.round(guiHeight * 0.025F));
    }

    public static int barHeight(int guiHeight) {
        return Math.clamp(Math.round(guiHeight * 0.032F), 10, 12);
    }
}
