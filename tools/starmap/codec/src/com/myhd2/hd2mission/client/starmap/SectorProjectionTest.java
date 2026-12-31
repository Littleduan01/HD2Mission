package com.myhd2.hd2mission.client.starmap;

import com.myhd2.hd2mission.starmap.DeckGeometry;
import com.myhd2.hd2mission.starmap.StarCatalog.Mission;
import com.myhd2.hd2mission.starmap.StarMath;
import com.myhd2.hd2mission.client.armory.SuitActor;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;

import static com.myhd2.hd2mission.starmap.DeckGeometry.CENTER;
import static com.myhd2.hd2mission.starmap.DeckGeometry.GLOBE_RADIUS;
import static org.junit.jupiter.api.Assertions.*;

class SectorProjectionTest {
    private static final int[][] SIZES = {{320,240},{360,264},{412,240},{480,270},{640,360},
            {960,540},{1280,720},{1920,1080},{1024,768},{1280,540},
            {320,480},{320,720},{540,960},{720,1280},{480,480}};
    private static final int[][] ZONES = {{9,0},{-19,60},{26,170},{-8,0},{22,60},{-26,170},{90,-180},{-90,180}};
    private static final Vec3 UP = new Vec3(0,1,0);

    static SectorGlobe zone(int latitude, int longitude) {
        return new SectorGlobe(new Mission("cinder_rift","灰烬岭","测试",latitude,longitude,"open","SECTOR"));
    }

    @Test void approachReversesWithoutChangingTheOverview() {
        var start = new Quaternionf().rotationX(.42f).rotateY(-2.3f);
        for (var z : ZONES) {
            SectorGlobe g = zone(z[0],z[1]);
            int steps = 96;
            var poses = new ArrayList<Quaternionf>();
            double previous = 0;
            for (int step=0;step<=steps;step++) {
                poses.add(g.rotate(start));
                assertTrue(g.zoom() >= previous);
                if (step < 20) assertEquals(0, g.zoom(), .00001);
                previous = g.zoom();
                g.advance((double)SectorGlobe.IN_MS/steps);
            }
            assertTrue(g.ready());
            assertEquals(1,g.zoom(),1e-6);
            g.back();
            assertFalse(g.ready());
            for (int step=steps;step>=0;step--) {
                assertEquals(1,Math.abs(poses.get(step).dot(g.rotate(start))),1e-5);
                g.advance((double)SectorGlobe.OUT_MS/steps);
            }
            assertTrue(g.gone());
            assertEquals(1,Math.abs(start.dot(g.rotate(start))),1e-6);
        }
    }

    @Test void curvedMeshNeverCutsIntoTheGlobe() {
        for (var z : ZONES) {
            var globe = zone(z[0],z[1]);
            assertEquals(40,globe.edge.size());
            for (var tile : globe.tiles) {
                Vec3[] corners = {tile.a(),tile.b(),tile.c(),tile.d()};
                for (int i=0;i<4;i++) for(int j=i+1;j<4;j++) {
                    assertEquals(1,corners[i].length(),1e-6);
                    assertTrue(corners[i].lerp(corners[j],.5).length()*SectorGlobe.RADIUS > GLOBE_RADIUS);
                }
            }
            // Check every icon actually falls inside the irregular boundary.
            Quaternionf front = SectorGlobe.centered(globe.entry);
            for (var job : globe.jobs) {
                Vector3f p=front.transform(job.toVector3f());
                int crossings=0;
                for(var line:globe.edge) {
                    var a=front.transform(line.a().toVector3f());
                    var b=front.transform(line.b().toVector3f());
                    if ((a.y>p.y)!=(b.y>p.y) && p.x<a.x+(b.x-a.x)*(p.y-a.y)/(b.y-a.y)) crossings++;
                }
                assertEquals(1,crossings%2);
            }
        }
    }

    @Test void allThreePinsStayBetweenCardsAndOutOfThePilotsBox() {
        int count=0;
        var testZones = new ArrayList<SectorGlobe>();
        for (var z:ZONES) testZones.add(zone(z[0],z[1]));
        for (var dim:SIZES) {
            int w = dim[0], h = dim[1];
            var layout = MissionCardLayout.of(w,h);
            var prompt = new SectorOverlay.Prompt(w,h);
            var choose = layout.button();
            assertTrue(choose.y()*layout.scale() >= prompt.bottom()-10
                    || choose.x()*layout.scale() >= prompt.right()-10);
            assertEquals(SectorChoice.SWITCH,prompt.button(prompt.right()-20,prompt.bottom()-20));
            assertEquals(SectorChoice.CANCEL,prompt.button(prompt.left()+20,prompt.bottom()-20));
            int corridor = layout.centerWidth();
            int diameter = SectorGlobe.iconDiameter(corridor,h);
            for (var panel:DeckGeometry.PANELS) for (float scale:new float[]{1,1.5f}) {
                for (double distance:new double[]{4,5,6.2}) for (double lateral:new double[]{-.8,0,.8}) {
                    Vec3 foot = DeckGeometry.ROOT.add(panel.outward().scale(distance)).add(panel.tangent().scale(lateral));
                    Vec3 eyes = foot.add(0,1.62*scale,0);
                    var body = new AABB(foot,foot.add(0,1.8*scale,0)).inflate(.30*scale,0,.30*scale);
                    Vec3 camera = eyes.add(StarCamera.offset(eyes,scale,(double)w/h,SectorGlobe.fill(w,h,corridor),1));
                    double d = camera.distanceTo(CENTER);
                    float fov=(float)Math.toRadians(SectorGlobe.fov(d,w,h,corridor,1));
                    assertTrue((h/2d)*GLOBE_RADIUS/(Math.sqrt(d*d-GLOBE_RADIUS*GLOBE_RADIUS)*Math.tan(fov/2))>Math.min(w,h)/2d);
                    double fovOpen=Math.toRadians(SectorGlobe.fov(d,w,h,corridor,0));
                    assertTrue((h/2d)*GLOBE_RADIUS/(Math.sqrt(d*d-GLOBE_RADIUS*GLOBE_RADIUS)*Math.tan(fovOpen/2))<Math.min(w,h)/2d);
                    var view = new Quaternionf().lookAlong(CENTER.subtract(camera).toVector3f(),UP.toVector3f());
                    var vp = new Matrix4f().perspective(fov,(float)w/h,.05f,100).rotate(view).get(new float[16]);
                    for (var g:testZones) {
                        var q = new Quaternionf(view).conjugate().mul(SectorGlobe.centered(g.entry));
                        var pins=new ArrayList<StarProjection.Point>();
                        for (int i=0;i<3;i++) {
                            var pin = StarProjection.pin(g.entry,i,g.jobs[i],q,camera,vp,w,h,diameter*.58);
                            assertNotNull(pin);
                            double x=pin.pixel().x(), y=pin.pixel().y();
                            double radius=diameter*.575+5;
                            assertTrue(x-radius>w*.5-corridor*.5 && x+radius<w*.5+corridor*.5,
                                    () -> "GUI "+w+"x"+h+" x="+x+" radius="+radius);
                            assertTrue(y-radius>26 && y+radius<h-36);
                            assertFalse(layout.contains(x,y,true));
                            assertFalse(layout.contains(x,y,false));
                            assertTrue(y+pin.pixel().r()<prompt.bottom()-32 || y-pin.pixel().r()>=prompt.bottom()-10
                                    || x+pin.pixel().r()<w/2+prompt.gutter() || x-pin.pixel().r()>=prompt.right()-10,
                                    "a double click on a pin must not accept a sector switch");
                            assertTrue(body.clip(camera,pin.position()).isEmpty(),
                                    () -> "pilot covers pin "+pin+" at "+foot+", scale "+scale);
                            pins.add(pin);
                            count++;
                        }
                        for (var pin:pins) {
                            double x=pin.pixel().x(), y=pin.pixel().y();
                            assertSame(pin,StarProjection.hit(pins,x,y));
                            assertSame(pin,StarProjection.hit(pins,Math.round(x),Math.round(y)));
                        }
                        assertNull(StarProjection.hit(pins,w*.5,h*.5));
                        // A rear point can project to the same pixels as a front point.
                        // The finite-distance horizon is checked before creating a hit disc.
                        for (var job:g.jobs)
                            assertNull(StarProjection.pin(g.entry,0,job.reverse(),q,camera,vp,w,h,diameter));
                    }
                }
            }
        }
        System.out.println("Sector projected pins and rear controls = "+count);
        assertEquals(32_400,count);
    }

    @Test void currentSlotMovesOnlyTheNeckAndReleasesAtTheCentre() {
        var model = new SuitActor().model;
        for (var panel:DeckGeometry.PANELS) for(float scale:new float[]{1,1.5f}) {
            Vec3 eyes = DeckGeometry.ROOT.add(panel.outward().scale(5)).add(0,1.62*scale,0);
            var tracking = new StarCamera.Tracking();
            var body = StarCamera.gaze(eyes,-178,176,42,1);
            var g = zone(9,0);
            var q = new Quaternionf().lookAlong(CENTER.subtract(eyes).toVector3f(),UP.toVector3f())
                    .conjugate().mul(SectorGlobe.centered(g.entry));
            for (var anchor:new Vec3[]{g.jobs[0],g.jobs[1],g.jobs[2],g.center}) {
                var target = CENTER.add(new Vec3(q.transform(anchor.toVector3f())).scale(SectorGlobe.RADIUS));
                var previous = tracking.sample(eyes,-178,176,42,1);
                for (int frame=0;frame<85;frame++) {
                    tracking.update(eyes,target,16);
                    var pose=tracking.sample(eyes,-178,176,42,1);
                    assertEquals(body.bodyYaw(),pose.bodyYaw());
                    assertTrue(Math.abs(pose.headYaw()-previous.headYaw())<3.5);
                    assertTrue(Math.abs(pose.pitch()-previous.pitch())<3.5);
                    previous=pose;
                }
                var rig=new PoseStack();
                SuitActor.transform(rig,Vec3.ZERO,previous.bodyYaw(),scale);
                model.head.setRotation((float)Math.toRadians(previous.pitch()),(float)Math.toRadians(previous.headYaw()),0);
                model.head.translateAndRotate(rig);
                var normal = rig.last().pose().transformDirection(new Vector3f(0,0,-1)).normalize();
                assertTrue(new Vec3(normal).distanceTo(target.subtract(eyes).normalize()) < 1e-5);
            }
            for(int frame=0;frame<80;frame++) tracking.update(eyes,eyes.add(0,-10,10),16);
            var clamped = tracking.sample(eyes,-178,176,42,1);
            assertTrue(Math.abs(clamped.headYaw())<=42.001 && clamped.pitch()<=40.001);
            assertEquals(StarCamera.gaze(eyes,-178,176,42,0),tracking.sample(eyes,-178,176,42,0));
        }
    }

    @Test void overviewLabelsNeverCoverAnotherMarkerAcrossARotation() {
        int tags = 0;
        for (int[] dim:SIZES) {
            int width=dim[0],height=dim[1];
            var eye=CENTER.add(0,0,6.8);
            double fov=Math.toRadians(SectorGlobe.fov(6.8,width,height,width,0));
            var vp=new Matrix4f().perspective((float)fov,(float)width/height,.05f,100).get(new float[16]);
            for (int turn=-180;turn<180;turn+=5) {
                var q=new Quaternionf().rotationY((float)Math.toRadians(turn));
                var pins=new ArrayList<StarProjection.Point>();
                for (int zone=0;zone<3;zone++) {
                    var at=ZONES[zone];
                    var entry=new Mission("pin"+zone,"战区","测试",at[0],at[1],"open","SECTOR");
                    var n=StarMath.normal(at[0],at[1]);
                    var p=StarProjection.pin(entry,-1,new Vec3(n.x(),n.y(),n.z()),q,eye,vp,width,height,11);
                    if (p!=null) pins.add(p);
                }
                var placed=new ArrayList<SectorLabels.Tag>();
                for (var p:pins) SectorLabels.place(placed,pins,p,"灰烬岭  1/3","终结族 · 进行中",
                        84,width,height);
                assertEquals(pins.size(),placed.size());
                for (var t:placed) {
                    assertTrue(t.x()>=0 && t.x()+t.width()<width && t.y()>=28 && t.y()+SectorLabels.HEIGHT<height-20);
                    for (var p:pins) assertFalse(t.contains(p.pixel().x(),p.pixel().y()));
                    for (var other:placed) if(t!=other)
                        assertTrue(t.x()+t.width()<other.x() || other.x()+other.width()<t.x()
                                || Math.abs(t.y()-other.y())>SectorLabels.HEIGHT);
                    tags++;
                }
            }
        }
        System.out.println("Visible label checks = "+tags);
    }
}
