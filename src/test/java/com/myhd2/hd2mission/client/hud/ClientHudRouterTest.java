package com.myhd2.hd2mission.client.hud;

import com.myhd2.hd2mission.field.FieldHud;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ClientHudRouterTest {
    private static final class RecordingPen implements FieldHud.Pen {
        final List<Integer> boxYs = new ArrayList<>();
        final List<Integer> textYs = new ArrayList<>();

        @Override public void box(int x, int y, int w, int h, int argb) { boxYs.add(y); }
        @Override public void text(String value, int x, int y, int maxWidth, int color) { textYs.add(y); }
        @Override public int width(String value) { return value.length() * 6; }
        @Override public void weaponIcon(int x, int y) {}
        @Override public void reinforcementIcon(int x, int y, boolean empty) {}
    }

    @Test
    void objectiveHudScreenTopStaysBelowSocialPillOrLegacySix() {
        assertEquals(6, ClientHudRouter.objectiveTopRightY(0));
        assertEquals(6, ClientHudRouter.objectiveTopRightY(-1));
        assertEquals(21, ClientHudRouter.objectiveTopRightY(17));
        assertTrue(ClientHudRouter.objectiveTopRightY(17) >= 17 + 4);
    }

    @Test
    void fieldHudObjectiveNeverOverlapsSocialPillAcrossScales() {
        int socialBottom = 17;
        for (float scale : new float[]{0.5f, 0.75f, 1.0f, 1.5f, 2.0f}) {
            var l = new FieldHud.Layout(1000, 800, scale, 20, 700);

            RecordingPen legacyPen = new RecordingPen();
            FieldHud.objective(legacyPen, l, 0, "主线  启动雷达站", "详情", 40, true, false);
            int minLegacyBox = legacyPen.boxYs.stream().mapToInt(Integer::intValue).min().orElseThrow();
            int minLegacyText = legacyPen.textYs.stream().mapToInt(Integer::intValue).min().orElseThrow();
            assertEquals(14, minLegacyBox, "Legacy bracket top must stay layout y=14 when social pill absent");
            assertEquals(17, minLegacyText, "Legacy text y must stay layout y=17 when social pill absent");
            assertEquals(14 * scale, ClientHudRouter.fieldObjectiveScreenTop(0f, scale), 1e-4f);

            int topY = ClientHudRouter.fieldObjectiveMinLayoutY(socialBottom, scale);
            assertEquals(17, ClientHudRouter.fieldObjectiveMinLayoutY(0f, scale));

            RecordingPen pen = new RecordingPen();
            FieldHud.objective(pen, l, 0, "主线  启动雷达站", "详情", 40, true, false, topY);
            int minBoxScreen = Math.round(pen.boxYs.stream().mapToInt(Integer::intValue).min().orElseThrow() * scale);
            int minTextScreen = Math.round(pen.textYs.stream().mapToInt(Integer::intValue).min().orElseThrow() * scale);
            assertTrue(minBoxScreen >= socialBottom + 4,
                    "FieldHud bracket screen top " + minBoxScreen + " must be >= " + (socialBottom + 4) + " at scale " + scale);
            assertTrue(minTextScreen >= socialBottom + 4);
            assertTrue(ClientHudRouter.fieldObjectiveScreenTop(socialBottom, scale) >= socialBottom + 4f);
        }
    }

    @Test
    void staminaBarVisibilityAndValueStoreMatchLegacyPredicate() {
        StaminaBarHud.reset();
        assertEquals(100, StaminaBarHud.stamina());
        assertFalse(StaminaBarHud.visible(false, true, false), "stamina==100 hides bar");

        StaminaBarHud.onReserve(80);
        assertEquals(80, StaminaBarHud.stamina());
        assertTrue(StaminaBarHud.visible(false, true, false));
        assertFalse(StaminaBarHud.visible(true, true, false), "onDeck hides bar");
        assertFalse(StaminaBarHud.visible(false, false, false), "self()==null hides bar");
        assertFalse(StaminaBarHud.visible(false, true, true), "TacticalClient.active() hides bar");

        StaminaBarHud.onReserve(150);
        assertEquals(150, StaminaBarHud.stamina());
        assertTrue(StaminaBarHud.visible(false, true, false));
        StaminaBarHud.reset();
    }

    @Test
    void compassLayoutMatchesLegacyFormulas() {
        for (int guiW : new int[]{200, 320, 427, 640, 1280, 1920}) {
            assertEquals(Math.clamp(Math.round(guiW * 0.34F), 140, Math.max(140, guiW - 160)), CompassLayout.barWidth(guiW));
        }
        for (int guiH : new int[]{150, 240, 270, 360, 1080}) {
            assertEquals(Math.max(4, Math.round(guiH * 0.025F)), CompassLayout.topY(guiH));
            assertEquals(Math.clamp(Math.round(guiH * 0.032F), 10, 12), CompassLayout.barHeight(guiH));
        }
    }
}
