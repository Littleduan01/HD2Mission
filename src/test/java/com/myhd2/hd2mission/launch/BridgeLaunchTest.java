package com.myhd2.hd2mission.launch;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BridgeLaunchTest {
    private static final Equipment GEAR = new Equipment("test:first","test:second");
    private static final String GRENADE = LaunchManifest.DEFAULT_GRENADE;
    @Test void undoDoesNotSendOrLoseTheNextSelection() {
        for(int delay:new int[]{0,25,250,475,499}) {
            var r=new ReadyWindow();
            r.press(1000,LaunchManifest.BLANK,GEAR,GRENADE);
            assertTrue(r.active());
            r.press(1000+delay,LaunchManifest.BLANK,GEAR,GRENADE);
            assertFalse(r.active());
            assertNull(r.take(1600));
            var changed=List.of("-","-",LaunchManifest.OPTIONS.getFirst(),"-");
            var replacement=new Equipment("test:other","test:second");
            r.press(2000,changed,replacement,"impact");
            assertNull(r.take(2499));
            assertEquals(new ReadyWindow.Selection(changed,replacement,"impact"),r.take(2500));
            assertNull(r.take(2501));
            assertTrue(r.submitted());
        }
    }

    @Test void deadlineIsMeasuredAtPressEvenWhenTickIsLate() {
        var r=new ReadyWindow();
        r.press(100, LaunchManifest.BLANK,GEAR,GRENADE);
        r.press(600, List.of(),GEAR,GRENADE);
        assertEquals(new ReadyWindow.Selection(LaunchManifest.BLANK,GEAR,GRENADE),r.take(643));
        r.press(672,LaunchManifest.BLANK,GEAR,GRENADE);
        assertNull(r.take(700));
        assertTrue(r.timedOut(10601));
        r.reset();
        assertFalse(r.active());
    }

    @Test void allFourClosedCoversStayInFrameAndClearTheLoadoutPanel() {
        for (int width:new int[]{320,356,427,512,640,854,1024}) {
            double aspect=width/240.;
            int card=Math.clamp(width/3,144,192)+Math.clamp(width/42,7,20);
            double reserve=(card+4.)/width;
            double prev=100;
            for (int tick=-1;tick<=180;tick++) {
                var pose=DeckShot.at(tick/60.,aspect,reserve);
                assertTrue(pose.z()<=prev);
                prev=pose.z();
                double angle=Math.toRadians(pose.pitch()),sy=Math.tan(Math.toRadians(pose.verticalFov()/2));
                for (double[] b : List.of(new double[]{30.466,16.428},new double[]{35.492,12.910},
                        new double[]{49.534,12.890},new double[]{54.570,16.416})) {
                    for (int k=0;k<16;k++) {
                        double a=k*Math.PI/8;
                        double x=b[0]+2.12*Math.sin(a)-42.5,z=pose.z()-b[1]-2.12*Math.cos(a);
                        double dy=pose.y()-75.57;
                        double depth=z*Math.cos(angle)+dy*Math.sin(angle);
                        double u=.5*(1+pose.shift()+x/(depth*sy*aspect));
                        double v=.5*(1+(dy*Math.cos(angle)-z*Math.sin(angle))/(depth*sy));
                        assertTrue(u>=0 && u<=1 && v>=0 && v<=1);
                        if(tick<0) assertTrue(u*width>=card);
                    }
                }
            }
        }
    }
}
