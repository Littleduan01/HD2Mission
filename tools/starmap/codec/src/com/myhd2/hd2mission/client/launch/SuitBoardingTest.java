package com.myhd2.hd2mission.client.launch;

import com.myhd2.hd2mission.client.armory.SuitActor;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SuitBoardingTest {
    @Test void directRigTakesBothStepsAndRaisesItsHeadBeforeDescent() {
        var rig=new SuitActor();
        var m=rig.model;
        for(double scale:new double[]{1,1.5}) {
            double unit=scale*SuitActor.PLAYER_SCALE/16;
            for(double t:new double[]{0,.46,1.31,2.08,2.62,3.2,3.88,4.94}) {
                var frame=BoardMotion.at(t,.2,0,3.3,unit);
                BoardingScene.applyMotion(m,frame,t,unit);
                assertEquals(frame.left().pitch(),m.leftLeg.xRot,1e-6);
                assertEquals(frame.right().roll(),m.rightLeg.zRot,1e-6);
                assertEquals(frame.left().lift(),(12-m.leftLeg.y)*unit,1e-6);
                assertEquals(frame.right().lift(),(12-m.rightLeg.y)*unit,1e-6);
                if(t==.46)assertTrue(Math.abs(m.leftArm.zRot)>.25);
                if(t==1.31)assertTrue(Math.abs(m.head.yRot)>.4);
                if(t==2.08){assertTrue(m.head.xRot>.9);assertTrue(m.leftLeg.y<m.rightLeg.y);}
                if(t==2.62){assertTrue(m.head.xRot>.9);assertTrue(m.rightLeg.y<m.leftLeg.y);}
                if(t>=3.2)assertEquals(0,m.head.xRot,1e-5);
                if(t==4.94)assertEquals(1,frame.lid());
            }
        }
    }

    @Test void cameraRelativeFeetYawAndScaleAreAppliedOnce() {
        for(float scale:new float[]{1,1.5f}) for(float yaw:new float[]{0,90,-90,180,37}) {
            var stack=new PoseStack();
            SuitActor.transform(stack,new Vec3(2,3,-4),yaw,scale);
            var tx=stack.last().pose();
            var feet=tx.transformPosition(new Vector3f(0,1.501f,0));
            assertTrue(feet.distance(2,3,-4)<1e-5);
            var front=tx.transformDirection(new Vector3f(0,0,-1));
            assertEquals(scale*.9375,front.length(),1e-5);
            assertEquals(-Math.sin(Math.toRadians(yaw)),front.normalize().x,1e-5);
            assertEquals(Math.cos(Math.toRadians(yaw)),front.z,1e-5);
        }
    }
}
