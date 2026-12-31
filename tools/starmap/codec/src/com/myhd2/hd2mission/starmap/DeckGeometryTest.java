package com.myhd2.hd2mission.starmap;

import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Actual 1.21.1 AABB and the same quaternion order as the shoulder picker. */
final class DeckGeometryTest {
    @Test void sightAtFivePhysicalConsoles() {
        assertEquals(5, DeckGeometry.PANELS.size());
        for (var panel : DeckGeometry.PANELS) {
            var feet = new Vec3(42.5,72,26.5).add(panel.outward().scale(5));
            assertTrue(DeckGeometry.standing(feet));
            for (double scale : new double[]{1,1.25,1.5}) {
                Vec3 eye = feet.add(0,1.62*scale,0);
                Vec3 look = panel.center().subtract(eye).normalize();
                assertNotNull(panel.hit(eye,look,true));
                assertNotNull(panel.hit(eye,look.reverse(),false));
                assertNull(panel.hit(eye,look.reverse(),true));
                assertNull(panel.hit(eye.add(panel.outward().scale(4)),look,true));
                assertNull(panel.hit(eye,panel.tangent(),true));
            }
        }
        assertFalse(DeckGeometry.standing(new Vec3(62.38,71,100.5)));
    }

    @Test void dragRevealsOnlyTheOppositeHemisphere() {
        var drag=new StarMath.Drag();
        drag.press(0,0);
        for(int frame=0;frame<=2;frame++) {
            drag.move(100*frame,0,100);
            var rotation=new Quaternionf().rotationX((float)drag.pitch()).rotateY((float)drag.yaw());
            int visible=0;
            int point=0;
            for(double lon:new double[]{0,60,170}) {
                var n=StarMath.normal(9,lon);
                var v=rotation.transform(new Vector3f((float)n.x(),(float)n.y(),(float)n.z()));
                if(StarMath.facing(6.8*v.z(),1.48)) visible |= 1 << point;
                point++;
            }
            if(frame==0) assertEquals(3,visible);
            if(frame==2) assertEquals(4,visible);
        }
        assertFalse(drag.release());
    }
}
