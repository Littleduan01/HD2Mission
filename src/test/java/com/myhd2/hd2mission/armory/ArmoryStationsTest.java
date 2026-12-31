package com.myhd2.hd2mission.armory;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ArmoryStationsTest {
    @Test void allFourTerminalsAcceptScreensAndKeyboardsAtDeckScale() {
        double[] z = {55.5, 57.5, 61.5, 63.5};
        for (int i=0; i<z.length; i++) {
            for (double height : new double[]{74.62,75.43}) {
                for (double shift : new double[]{-.7,0,.7}) {
                    // Normal and 1.5x deck player looking from the clear approach.
                    assertTrue(ArmoryStations.near(37.5,height,z[i]+shift));
                    for (double aimY : new double[]{74.5,74.72,74.995}) {
                        assertEquals(i,ArmoryStations.target(37.5,height,z[i]+shift,
                                -2.13,aimY-height,-shift));
                    }
                    assertEquals(i,ArmoryStations.target(37.5,height,z[i]+shift,-1.7,74.29-height,-shift));
                }
            }
        }
    }

    @Test void rejectsPanelGapsUpperRackRearSideAndInvalidRays() {
        for (double z : new double[]{54.5,56.5,59.5,62.5,64.5}) {
            assertEquals(-1,ArmoryStations.target(37.5,75.43,z,-2,-.7,0));
        }
        assertEquals(-1,ArmoryStations.target(37.5,75.43,55.5,-1,0,0));
        assertEquals(-1,ArmoryStations.target(37.5,75.43,55.5,1,-.5,0));
        assertEquals(-1,ArmoryStations.target(34,74.7,55.5,1,0,0));
        assertEquals(-1,ArmoryStations.target(39,74.7,55.5,-1,0,0));
        assertEquals(-1,ArmoryStations.target(37.5,74.7,55.5,-1,Double.NaN,0));
        assertEquals(-1,ArmoryStations.target(37.5,74.7,55.5,0,0,0));
        assertFalse(ArmoryStations.near(42.5,74.7,59.5));
    }
}
