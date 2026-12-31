package com.myhd2.hd2mission.client.armory;

import com.mojang.blaze3d.vertex.PoseStack;
import com.myhd2.hd2mission.client.armory.ArmorStandModel.Joint;
import net.minecraft.client.model.geom.ModelPart;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ArmorStandModelTest {
    // Loading the portrait mesh now initializes the blood RenderTypes, including Minecraft item registries.
    @org.junit.jupiter.api.BeforeAll static void bootstrap() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        net.neoforged.fml.ModList.of(List.of(),List.of());
        net.minecraft.server.Bootstrap.bootStrap();
    }

    private static ArmorStandModel.Mesh model(String name) throws IOException {
        var path = Path.of("src/main/resources/assets/hd2mission/armory", name + ".json");
        try (var reader = Files.newBufferedReader(path)) {
            return ArmorStandModel.bake(reader);
        }
    }

    private static ModelPart part(float x, float y) {
        var part = new ModelPart(List.of(), Map.of());
        part.setPos(x, y, 0);
        return part;
    }

    private static PoseStack playerSpace(Joint joint, ModelPart part) {
        var pose = new PoseStack();
        pose.scale(-1,-1,1);
        pose.translate(0,-1.501,0);
        joint.align(pose,part);
        return pose;
    }

    @Test void playerBindPoseRestoresDisplayVerticesAndHandedness() throws IOException {
        var joints = Map.of(Joint.HEAD,part(0,0), Joint.BODY,part(0,0),
                Joint.LEFT_ARM,part(5,2), Joint.LEFT_FOREARM,part(5,2), Joint.RIGHT_ARM,part(-5,2),
                Joint.LEFT_LEG,part(1.9f,12), Joint.RIGHT_LEG,part(-1.9f,12));
        for (var mesh : List.of(model("basic"),model("scout"))) {
            assertEquals(7,mesh.parts().size());
            int count = 0;
            for (var joint : Joint.values()) {
                var pose = playerSpace(joint,joints.get(joint)).last();
                var vertices = mesh.parts().get(joint);
                if (joint == Joint.LEFT_ARM) assertEquals(4*24,vertices.length);
                else if (joint == Joint.LEFT_FOREARM) assertEquals(15*24,vertices.length);
                else if (joint != Joint.HEAD && joint != Joint.BODY) assertEquals(8*24,vertices.length);
                float sumX = 0;
                for (var v : vertices) {
                    var pos = new Vector3f(v.x(),v.y(),v.z()).mulPosition(pose.pose());
                    assertEquals(v.x(),pos.x,1e-6);
                    assertEquals(v.y()+.001,pos.y,1e-6);
                    assertEquals(v.z(),pos.z,1e-6);
                    sumX += pos.x;
                    count++;
                }
                if (joint == Joint.LEFT_ARM || joint == Joint.LEFT_FOREARM || joint == Joint.LEFT_LEG) assertTrue(sumX < 0);
                if (joint == Joint.RIGHT_ARM || joint == Joint.RIGHT_LEG) assertTrue(sumX > 0);
            }
            assertEquals(mesh.body().length+mesh.helmet().length,count);
        }
    }

    @Test void mapReadingMaintainsElbowAndAimsAtTheVisibleGlass() {
        var rig = new SuitActor().model;
        for(int i=0;i<=20;i++){
            float lift=i/20f;
            WristActor.stance(rig,lift,.29f,.45f,-.08f);
            var forearm=playerSpace(Joint.LEFT_FOREARM,rig.leftArm);
            var pivot=new Vector3f(-6/16f,17.5f/16,0);
            var before=new Vector3f(pivot).mulPosition(forearm.last().pose());
            WristActor.bend(forearm,lift);
            var after=new Vector3f(pivot).mulPosition(forearm.last().pose());
            assertTrue(after.distance(before)<1e-5);
            assertEquals(1,forearm.last().pose().determinant3x3(),1e-5);
            if(i<20)continue;
            var helmet=playerSpace(Joint.HEAD,rig.head);
            var eyes=new Vector3f(0,27.8f/16,0).mulPosition(helmet.last().pose());
            var gaze=new Vector3f(0,0,-1).mul(helmet.last().normal()).normalize();
            var screen=new Vector3f(-6/16f,15.35f/16,-2.8f/16).mulPosition(forearm.last().pose());
            var normal=new Vector3f(0,0,-1).mul(forearm.last().normal()).normalize();
            var line=screen.sub(eyes,new Vector3f()).normalize();
            assertTrue(line.dot(gaze)>.999f,"visor aim "+line.dot(gaze));
            assertTrue(line.dot(normal)<-.75f,"glass faces visor "+line.dot(normal));
            assertTrue(screen.x<0 && screen.z<0);
        }
    }

    @Test void firstPersonShowsTheScreenBelowAndLeftOfTheCursor() {
        var pose=new PoseStack();
        WristActor.firstPerson(pose,1);
        var centre=new Vector3f(-6/16f,15.35f/16,-2.8f/16).mulPosition(pose.last().pose());
        var normal=new Vector3f(0,0,-1).mul(pose.last().normal()).normalize();
        assertTrue(centre.distance(-.24f,-.24f,-.58f)<1e-5);
        assertTrue(normal.dot(centre.normalize())<-.9);
    }

    @Test void boardingGlanceSwingAndIndependentFootLift() {
        var head = part(0,0);
        head.xRot = .92f;
        var neck = playerSpace(Joint.HEAD,head).last();
        var visor = new Vector3f(0,0,-1).mul(neck.normal());
        assertEquals(-Math.sin(.92),visor.y,1e-6);
        assertEquals(-Math.cos(.92),visor.z,1e-6);
        var left = part(1.9f, 9);
        var right = part(-1.9f, 12);
        var lifted = new Vector3f(-1.9f/16,0,0).mulPosition(playerSpace(Joint.LEFT_LEG,left).last().pose());
        var planted = new Vector3f(1.9f/16,0,0).mulPosition(playerSpace(Joint.RIGHT_LEG,right).last().pose());
        assertEquals(3f/16,lifted.y-planted.y,1e-6);
        left.setRotation(-.31f,0,-.23f);
        var centre = new Vector3f(-1.9f/16,0,0).mulPosition(playerSpace(Joint.LEFT_LEG,left).last().pose());
        assertEquals(-1.9/16+.75*Math.cos(.31)*Math.sin(-.23),centre.x,1e-6);
        assertEquals(1.501-9./16-.75*Math.cos(.31)*Math.cos(.23),centre.y,1e-6);
        assertEquals(-.75*Math.sin(.31),centre.z,1e-6);
        var arm = part(-5,2);
        arm.xRot = .41f;
        var hand = new Vector3f(6f/16,12f/16,0).mulPosition(playerSpace(Joint.RIGHT_ARM,arm).last().pose());
        assertEquals(10./16*Math.sin(.41),hand.z,1e-6);
    }

    @Test void restPosePreservesHelmetSplitAndAtlas() throws IOException {
        var basic = model("basic");
        var scout = model("scout");
        assertEquals(25 * 24, basic.helmet().length);
        assertEquals(63 * 24, basic.body().length);
        assertEquals(27 * 24, scout.helmet().length);
        assertEquals(64 * 24, scout.body().length);
        for (var mesh : new ArmorStandModel.Mesh[]{basic, scout}) {
            for (var part : new ArmorStandModel.Vertex[][]{mesh.helmet(), mesh.body()}) {
                for (var v : part) {
                    assertTrue(Math.abs(v.x()) < .65 && Math.abs(v.z()) < .40);
                    assertTrue(v.y() >= -.01 && v.y() < 2.1);
                    assertTrue(v.u() >= 0 && v.u() <= 1 && v.v() >= 0 && v.v() <= 1);
                    assertEquals(1, v.nx()*v.nx()+v.ny()*v.ny()+v.nz()*v.nz(), 1e-5);
                }
            }
        }
        var glass = basic.helmet()[4*24];
        assertEquals(-4.5/16, glass.z(), 1e-5);
        assertEquals(-1, glass.nz(), 1e-5);
        assertEquals(112.1/128, glass.u(), 1e-5);
        // Blockbench's brow is pitched -8 degrees in the editable model.
        var brow = basic.helmet()[6*24];
        assertEquals(-Math.sin(Math.toRadians(8)), brow.ny(), 1e-5);
        assertEquals(-Math.cos(Math.toRadians(8)), brow.nz(), 1e-5);
        // Left/right chevrons lean in opposite directions, reflected only once.
        var cheek = basic.helmet()[12*24+16];
        assertTrue(cheek.x() < 0);
        assertEquals(Math.sin(Math.toRadians(25)), cheek.nx(), 1e-5);
        assertEquals(Math.cos(Math.toRadians(25)), cheek.ny(), 1e-5);
    }
}
