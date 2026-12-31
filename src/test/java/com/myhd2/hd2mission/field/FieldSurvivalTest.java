package com.myhd2.hd2mission.field;

import com.myhd2.hd2mission.armory.Endurance;
import com.myhd2.hd2mission.core.SupplyCrateVariant;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FieldSurvivalTest {

    @Test
    void limbBreaksScaleModifiersAndStimClearsAll() {
        PlayerBodyState body = new PlayerBodyState();
        body.reset(200.0F);
        assertTrue(body.canSprint());
        assertTrue(body.canClimb());
        assertEquals(1.0F, body.recoilMultiplier());
        assertEquals(1.0F, body.ergonomicsMultiplier());

        // Break one arm (35% of 200 = 70 HP)
        assertFalse(body.applyDamage(PlayerBodyState.Part.LEFT_ARM, 40.0F, 200.0F));
        assertTrue(body.applyDamage(PlayerBodyState.Part.LEFT_ARM, 35.0F, 200.0F));
        assertEquals(1.35F, body.recoilMultiplier());
        assertEquals(0.70F, body.ergonomicsMultiplier());
        assertFalse(body.canClimb(), "Any broken limb blocks climbing");
        assertTrue(body.canSprint());

        // Break second arm
        assertTrue(body.applyDamage(PlayerBodyState.Part.RIGHT_ARM, 70.0F, 200.0F));
        assertEquals(1.60F, body.recoilMultiplier());
        assertEquals(0.50F, body.ergonomicsMultiplier());

        // Break leg
        assertTrue(body.applyDamage(PlayerBodyState.Part.LEFT_LEG, 70.0F, 200.0F));
        assertFalse(body.canSprint());
        assertEquals(0.85F, body.moveSpeedMultiplier());

        // Break chest (50% of 200 = 100 HP) -> lethal bleed every 40 ticks
        assertTrue(body.applyDamage(PlayerBodyState.Part.CHEST, 100.0F, 200.0F));
        assertTrue(body.chestBleeding());
        int triggers = 0;
        for (int t = 0; t < 80; t++) {
            if (body.tickBleed()) triggers++;
        }
        assertEquals(2, triggers);

        // Stim heal restores everything
        body.healAll(200.0F);
        assertEquals(0, body.brokenMask());
        assertTrue(body.canSprint());
        assertTrue(body.canClimb());
        assertFalse(body.chestBleeding());
        assertEquals(1.0F, body.recoilMultiplier());
        assertEquals(1.0F, body.ergonomicsMultiplier());
        assertEquals(1.0F, body.moveSpeedMultiplier());
    }

    @Test
    void directionalAndExplosionHitResolution() {
        assertEquals(PlayerBodyState.Part.RIGHT_LEG, PlayerBodyState.resolvePart(0.2, 0.8, false, 0.1));
        assertEquals(PlayerBodyState.Part.LEFT_LEG, PlayerBodyState.resolvePart(0.2, -0.8, false, 0.9));
        assertEquals(PlayerBodyState.Part.CHEST, PlayerBodyState.resolvePart(0.6, 0.0, false, 0.2));
        assertEquals(PlayerBodyState.Part.RIGHT_ARM, PlayerBodyState.resolvePart(0.6, 0.7, false, 0.8));
        assertEquals(PlayerBodyState.Part.CHEST, PlayerBodyState.resolvePart(0.5, 0.0, true, 0.1));
        assertEquals(PlayerBodyState.Part.RIGHT_LEG, PlayerBodyState.resolvePart(0.5, 0.0, true, 0.9));
    }

    @Test
    void lowHealthThresholdMatchesTenPercent() {
        assertFalse(PlayerBodyState.isLowHealth(20.0F, 200.0F));
        assertTrue(PlayerBodyState.isLowHealth(19.9F, 200.0F));
        assertFalse(PlayerBodyState.isLowHealth(0.0F, 200.0F));
    }

    @Test
    void hitFlinchBiasesDownwardAndScalesWithDamage() {
        var light = HitFlinch.compute(10.0F, 200.0F, 0.10, 0.9, 0.5);
        var heavy = HitFlinch.compute(90.0F, 200.0F, 0.10, 0.1, 0.5);
        assertTrue(light.pitchDelta() > 0.0F, "55% downward bias uses positive pitch in MC");
        assertTrue(heavy.pitchDelta() > light.pitchDelta());
        assertTrue(heavy.pitchDelta() <= 14.0F);
        assertTrue(heavy.yawDelta() < 0.0F);
        assertEquals(HitFlinch.Kick.NONE, HitFlinch.compute(0.0F, 200.0F, 0.5, 0.5, 0.5));
    }

    @Test
    void bloodStainTiersAndDistances() {
        BloodStain stain = new BloodStain();
        assertEquals(0, stain.level());
        assertEquals(0, BloodStain.splatterAmount(36.0, true, false));
        assertTrue(BloodStain.splatterAmount(64.0, true, true) > 0, "Heavy kill splatters up to 10 blocks");
        assertTrue(stain.addCharge(22));
        assertEquals(1, stain.level());
        assertTrue(stain.addCharge(25));
        assertEquals(2, stain.level());
        assertTrue(stain.addCharge(40));
        assertEquals(3, stain.level());
        assertTrue(stain.clear());
        assertEquals(0, stain.level());
    }

    @Test
    void climbGeometryAndTimeline() {
        assertNull(ClimbState.classifyLedge(64.0, 65.0, 2.0), "1-block step is normal jump");
        assertNull(ClimbState.classifyLedge(64.0, 67.0, 2.0), "3-block wall is too tall");
        assertEquals(ClimbState.Finish.STAND, ClimbState.classifyLedge(64.0, 66.0, 2.0));
        assertEquals(ClimbState.Finish.PRONE, ClimbState.classifyLedge(64.0, 66.2, 1.1));
        assertNull(ClimbState.classifyLedge(64.0, 66.0, 0.5), "No clearance");

        ClimbState climb = new ClimbState();
        var target = new ClimbState.Target(0, 64, 0, 1, 66, 0, 1, 0, ClimbState.Finish.PRONE, true);
        assertTrue(climb.start(100, target));
        assertEquals(ClimbState.Phase.HOOK, climb.phase());
        double[] hookMid = climb.samplePosition(103);
        assertTrue(hookMid[1] > 64.5 && hookMid[1] < 66.0);
        assertFalse(climb.step(106));
        assertEquals(ClimbState.Phase.VAULT, climb.phase());
        assertTrue(climb.step(114));
        assertEquals(ClimbState.Finish.PRONE, climb.consumeFinish());
        assertFalse(climb.active());

        Endurance e = new Endurance();
        assertTrue(e.spendClimb());
        assertEquals(85, e.percent());
    }

    @Test
    void supplyCrateVariants() {
        assertEquals(SupplyCrateVariant.GRENADE, SupplyCrateVariant.fromId(1));
        assertEquals(SupplyCrateVariant.STIM, SupplyCrateVariant.fromName("stim"));
        assertEquals(SupplyCrateVariant.AMMO, SupplyCrateVariant.fromId(3));
        assertEquals(3, SupplyCrateVariant.POI_VARIANTS.length);
        for (var v : SupplyCrateVariant.POI_VARIANTS) {
            assertNotEquals(SupplyCrateVariant.STANDARD, v);
        }
    }
}
