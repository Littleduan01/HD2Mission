package com.myhd2.hd2mission.client.audio;

import com.myhd2.hd2mission.client.MissionScore;
import com.myhd2.hd2mission.client.armory.YsmCompatFacade;
import com.myhd2.hd2mission.client.hud.CompassLayout;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Headless contract checks for  and YsmCompatFacade shared constants. */
final class D9AudioAndYsmContractTest {
    @Test void duckClampsToZeroHundredAndKeepsOriginal18() {
        try {
            MusicDuck.set(18);
            assertEquals(18, MusicDuck.get());
            MusicDuck.set(0);
            assertEquals(0, MusicDuck.get());
            MusicDuck.set(500);
            assertEquals(100, MusicDuck.get());
            MusicDuck.set(-5);
            assertEquals(0, MusicDuck.get());
        } finally {
            MusicDuck.set(0);
        }
    }

    @Test void compassLayoutMatchesLegacyBreachBannerFormulas() {
        for (int guiW = 120; guiW <= 1920; guiW += 37) {
            for (int guiH = 100; guiH <= 1200; guiH += 31) {
                assertEquals(Math.clamp(Math.round(guiW * 0.34F), 140, Math.max(140, guiW - 160)),
                        CompassLayout.barWidth(guiW));
                assertEquals(guiW / 2, CompassLayout.centerX(guiW));
                assertEquals(Math.max(4, Math.round(guiH * 0.025F)), CompassLayout.topY(guiH));
                assertEquals(Math.clamp(Math.round(guiH * 0.032F), 10, 12), CompassLayout.barHeight(guiH));
            }
        }
    }

    @Test void ysmFacadePreCachesBoneArraysAndDegradesQuietlyWithoutYsm() {
        assertEquals(List.of("Root", "MAllBody", "AllBody", "UpBody", "UpperBody"),
                List.of(YsmCompatFacade.SHOULDER_CHAIN));
        assertEquals(18, YsmCompatFacade.BLOOD_BONES.length);
        assertEquals("Root", YsmCompatFacade.BLOOD_BONES[0]);
        assertEquals("UpperBody", YsmCompatFacade.BLOOD_BONES[4]);
        assertEquals("Head", YsmCompatFacade.BLOOD_BONES[7]);
        assertEquals("RightLowerLeg", YsmCompatFacade.BLOOD_BONES[17]);
        assertDoesNotThrow(() -> {
            YsmCompatFacade.available();
            YsmCompatFacade.hideHudPaperDoll();
        });
    }
}
