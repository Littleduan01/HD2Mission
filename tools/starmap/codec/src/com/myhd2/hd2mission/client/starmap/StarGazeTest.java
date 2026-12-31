package com.myhd2.hd2mission.client.starmap;

import com.myhd2.hd2mission.starmap.DeckGeometry;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import com.mojang.blaze3d.vertex.PoseStack;
import com.myhd2.hd2mission.client.armory.SuitActor;
import org.joml.Vector3f;
import static org.junit.jupiter.api.Assertions.*;

class StarGazeTest {
    @Test void allFiveConsolesLookUpAtGlobeNotAtConsoleOrCamera() {
        for(var panel:DeckGeometry.PANELS)for(double scale:new double[]{1,1.5}) {
            for(double offset:new double[]{-.85,0,.85}) {
                var eyes=DeckGeometry.ROOT.add(panel.outward().scale(5))
                        .add(panel.tangent().scale(offset)).add(0,1.62*scale,0);
                var look=StarCamera.gaze(eyes,-170,172,48,1);
                assertTrue(look.pitch()<-5);
                var ray=Vec3.directionFromRotation(look.pitch(),look.bodyYaw()+look.headYaw());
                var aim=DeckGeometry.CENTER.subtract(eyes).normalize();
                assertTrue(ray.normalize().dot(aim)>.9999999, () -> "direction="+ray+" aim="+aim);
                // Check the actual mask normal after the player and head transforms as well.
                var transforms=new PoseStack();
                SuitActor.transform(transforms,Vec3.ZERO,look.bodyYaw(),(float)scale);
                var helmet=new SuitActor().model.head;
                helmet.setRotation((float)Math.toRadians(look.pitch()),(float)Math.toRadians(look.headYaw()),0);
                helmet.translateAndRotate(transforms);
                var normal=transforms.last().pose().transformDirection(new Vector3f(0,0,-1)).normalize();
                assertTrue(new Vec3(normal).distanceTo(aim)<1e-5);
                assertEquals(0,look.headYaw(),.001);
            }
        }
    }
    @Test void returningRestoresConsolePitchAndTakesShortestTurn() {
        var eyes=DeckGeometry.CENTER.add(0,-1,5);
        float pitch=40;
        for(int step=0;step<=50;step++) {
            var gaze=StarCamera.gaze(eyes,177,-178,40,step/50f);
            assertTrue(Math.abs(gaze.bodyYaw()-177)<=3.01);
            assertTrue(gaze.pitch()<=pitch);
            assertTrue(Math.abs(gaze.headYaw())<=5.01);
            pitch=gaze.pitch();
        }
        assertEquals(40,StarCamera.gaze(eyes,177,-178,40,0).pitch());
    }
}
