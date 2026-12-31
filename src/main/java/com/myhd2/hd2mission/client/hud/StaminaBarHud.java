package com.myhd2.hd2mission.client.hud;

import com.myhd2.hd2mission.client.TacticalClient;
import com.myhd2.hd2mission.client.armory.ArmoryClient;
import net.minecraft.client.gui.GuiGraphics;

/**
 * Extracted reserve/stamina bar formerly rendered inside ArmoryClient.prompt.
 * Storage, visibility predicate, position, dimensions and colours are 100% unchanged.
 */
public final class StaminaBarHud {
    private static int stamina = 100;

    private StaminaBarHud() {
    }

    public static void onReserve(int n) {
        stamina = n;
    }

    public static void reserve(int n) {
        onReserve(n);
    }

    public static int stamina() {
        return stamina;
    }

    public static void reset() {
        stamina = 100;
    }

    public static boolean visible(boolean onDeck, boolean hasSelf, boolean tacticalActive) {
        return !onDeck && stamina != 100 && hasSelf && !tacticalActive;
    }

    public static void render(GuiGraphics g) {
        if (!visible(ArmoryClient.onDeck(), ArmoryClient.self() != null, TacticalClient.active())) return;
        int left = g.guiWidth() / 2 - 50, top = g.guiHeight() - 61;
        g.fill(left - 1, top - 1, left + 101, top + 3, 0x99101921);
        g.fill(left, top, left + stamina % 101, top + 2, stamina > 100 ? 0xffff7a49 : 0xffffd650);
    }
}
