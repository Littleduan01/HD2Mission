package com.myhd2.hd2mission.core;

import com.myhd2.hd2mission.core.DropWheelState.Slot;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DropWheelStateTest {
    @Test
    void centerDeadzoneCancelsSelectionAndLeftRightSelectGear() {
        var wheel = new DropWheelState();
        assertEquals(Slot.NONE, wheel.selection());

        // Tiny jitter inside deadzone stays NONE
        wheel.move(0.10D, 0.08D);
        assertEquals(Slot.NONE, wheel.selection());

        // Move left past deadzone -> BACKPACK
        wheel.move(-0.55D, 0.05D);
        assertEquals(Slot.BACKPACK, wheel.selection());

        // Sweep right past deadzone -> SUPPORT_WEAPON
        wheel.move(0.95D, -0.10D);
        assertEquals(Slot.SUPPORT_WEAPON, wheel.selection());

        // Extreme movement clamps to unit radius without NaN
        wheel.move(50.0D, 50.0D);
        assertEquals(1.0D, Math.hypot(wheel.cursorX(), wheel.cursorY()), 1e-6);
        assertEquals(Slot.SUPPORT_WEAPON, wheel.selection());

        // Non-finite inputs are ignored safely
        double prevX = wheel.cursorX(), prevY = wheel.cursorY();
        wheel.move(Double.NaN, Double.POSITIVE_INFINITY);
        assertEquals(prevX, wheel.cursorX());
        assertEquals(prevY, wheel.cursorY());

        wheel.reset();
        assertEquals(Slot.NONE, wheel.selection());
        assertEquals(0.0D, wheel.cursorX());
        assertEquals(0.0D, wheel.cursorY());
    }

    @Test
    void supplyPackPartialBoxesConstructorClampsBounds() {
        assertEquals(0, new SupplyPack(-5).boxes());
        assertEquals(3, new SupplyPack(3).boxes());
        assertEquals(SupplyPack.CAPACITY, new SupplyPack(99).boxes());
    }
}
