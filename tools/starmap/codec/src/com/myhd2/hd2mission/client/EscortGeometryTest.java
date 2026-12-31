package com.myhd2.hd2mission.client;

import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.PoseStack;
import com.myhd2.hd2core.mission.EscortRoadTest;
import com.myhd2.hd2mission.escort.EscortRoute;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;
import software.bernie.geckolib.cache.object.BakedGeoModel;
import software.bernie.geckolib.cache.object.GeoBone;
import software.bernie.geckolib.loading.json.raw.Model;
import software.bernie.geckolib.loading.json.typeadapter.KeyFramesAdapter;
import software.bernie.geckolib.loading.object.BakedAnimations;
import software.bernie.geckolib.loading.object.BakedModelFactory;
import software.bernie.geckolib.loading.object.GeometryTree;
import software.bernie.geckolib.util.RenderUtil;

import javax.imageio.ImageIO;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

/** Bakes the shipped geometry and runs the same wheel/light controls as the renderer. */
class EscortGeometryTest {
    static final Path RES=Path.of("src/main/resources/assets/hd2mission");
    static BakedGeoModel load() throws IOException {
        var model=KeyFramesAdapter.GEO_GSON.fromJson(Files.readString(RES.resolve("geo/escort_relay.geo.json")),Model.class);
        return new BakedModelFactory.Builtin().constructGeoModel(GeometryTree.fromModel(model));
    }
    static GeoBone bone(BakedGeoModel model,String name) {
        return model.getBone(name).orElseThrow(()->new AssertionError(name));
    }
    record Vertex(String group,Vector3f point,float u,float v) {}
    static List<Vertex> vertices(BakedGeoModel model) {
        var result=new ArrayList<Vertex>();
        visit(model.topLevelBones().getFirst(),new PoseStack(),result);
        return result;
    }
    private static void visit(GeoBone parent,PoseStack pose,List<Vertex> result) {
        pose.pushPose();
        RenderUtil.prepMatrixForBone(pose,parent);
        if (!parent.isHidden()) for(var cube:parent.getCubes()) {
            pose.pushPose();
            RenderUtil.translateToPivotPoint(pose,cube);
            RenderUtil.rotateMatrixAroundCube(pose,cube);
            RenderUtil.translateAwayFromPivotPoint(pose,cube);
            for(var face:cube.quads()) if(face!=null) for(var v:face.vertices()) {
                var point=new Vector3f(v.position()).mulPosition(pose.last().pose());
                result.add(new Vertex(parent.getName(),point,v.texU(),v.texV()));
            }
            pose.popPose();
        }
        for (var child:parent.getChildBones()) visit(child,pose,result);
        pose.popPose();
    }

    @Test void relayGeometryAndAnimationUseTheInstalledGeckoFormat() throws IOException {
        var model=load();
        var animation=JsonParser.parseString(Files.readString(RES.resolve("animations/escort_relay.animation.json")));
        var clips=KeyFramesAdapter.GEO_GSON.fromJson(animation.getAsJsonObject().get("animations"),BakedAnimations.class);
        assertNotNull(clips.getAnimation("animation.escort.service_check"));
        var skin=ImageIO.read(RES.resolve("textures/entity/escort_relay.png").toFile());
        var glow=ImageIO.read(RES.resolve("textures/entity/escort_relay_glowmask.png").toFile());
        assertEquals(128,skin.getWidth());
        assertEquals(64,skin.getHeight());
        assertEquals(skin.getWidth(),glow.getWidth());
        assertEquals(skin.getHeight(),glow.getHeight());
        int lit=0;
        for (int y=0;y<skin.getHeight();y++) for(int x=0;x<skin.getWidth();x++) if ((glow.getRGB(x,y)>>>24)>0) {
            assertEquals(skin.getRGB(x,y),glow.getRGB(x,y));
            lit++;
        }
        assertTrue(lit>0 && lit<skin.getWidth()*skin.getHeight()/4);
        var points=vertices(model);
        System.out.println("M04 Gecko baked faces="+points.size()/4+" litPixels="+lit);
        assertEquals(393*4,points.size());
        for(var v:points) {
            assertTrue(v.u()>=0 && v.u()<=1 && v.v()>=0 && v.v()<=1);
            assertTrue(Math.abs(v.point().x)<1.201 && Math.abs(v.point().z)<1.801, v::toString);
            assertTrue(v.point().y >= -.001 && v.point().y <= 2.501, v::toString);
        }
    }

    @Test void railSteeringSuspensionAndSignalsReturnToTheirOriginalState() throws IOException {
        var model=load();
        for(String part:List.of("fl","fr","rl","rr")) {
            var axle=bone(model,"axle_"+part);
            var tire=bone(model,"tire_"+part);
            assertSame(axle,tire.getParent());
            assertEquals(part.endsWith("l")?-15.2:15.2,axle.getPivotX(),1e-5);
            assertEquals(part.startsWith("f")?-19.2:19.2,axle.getPivotZ(),1e-5);
            assertEquals(9.6,axle.getPivotY(),1e-5);
        }
        EscortRig.apply(n->bone(model,n),0,0,0,0,0,1,true,false,false,false);
        var parked=vertices(model);
        assertEquals(0,parked.stream().filter(p->p.group().equals("parking"))
                .mapToDouble(p->p.point().y).min().orElseThrow(),1e-5);
        EscortRig.apply(n->bone(model,n),.6f,21,0,.28f,-.2f,0,false,true,false,true);
        assertEquals(-1,bone(model,"tire_fl").getRotX(),1e-5);
        assertEquals(-Math.toRadians(21),bone(model,"axle_fr").getRotY(),1e-5);
        assertEquals(0,bone(model,"axle_rl").getRotY());
        assertEquals(-.28*16,bone(model,"axle_fl").getPosY(),1e-5);
        assertEquals(-.20*16,bone(model,"axle_rr").getPosY(),1e-5);
        assertTrue(bone(model,"brake").isHidden());
        assertFalse(bone(model,"west").isHidden());
        assertTrue(bone(model,"east").isHidden());
        assertFalse(bone(model,"alarm").isHidden());
        assertEquals(9.95/16,vertices(model).stream().filter(p->p.group().equals("parking"))
                .mapToDouble(p->p.point().y).min().orElseThrow(),1e-5);
        EscortRig.apply(n->bone(model,n),0,0,0,0,0,1,true,false,false,false);
        assertEquals(parked,vertices(model));
    }

    /** The alpha-cut round face is inside the tread octagon. Its four invisible
     * corners are not contact points. Check every opaque texel corner instead. */
    private static boolean cap(Vertex v) {
        return v.group().startsWith("tire_") && (int)(v.u()*8)==1 && (int)(v.v()*4)==1;
    }

    @Test void everyFlatRollAngleContactsTheRoad() throws IOException {
        var skin=ImageIO.read(RES.resolve("textures/entity/escort_relay.png").toFile());
        for (int x=0;x<16;x++) for (int y=0;y<16;y++) {
            if ((skin.getRGB(16+x,16+y)>>>24)==0) continue;
            for(int u=x;u<=x+1;u++) for(int v=y;v<=y+1;v++) {
                double a=Math.min(8.8,Math.abs(u-8)*8.8/7.9);
                double b=Math.min(8.8,Math.abs(v-8)*8.8/7.9);
                assertTrue(a<=8.86 && b<=8.86 && a+b<=8.86+3.67);
            }
        }
        var model=load();
        double min=1,max=-1;
        for(int angle=0;angle<360;angle++) {
            float spin=(float)(Math.toRadians(angle)*EscortRoute.TIRE);
            EscortRig.apply(n->bone(model,n),spin,0,0,0,0,0,false,false,false,false);
            var points=vertices(model);
            for (String wheel:List.of("tire_fl","tire_fr","tire_rl","tire_rr")) {
                double contact=points.stream().filter(v->v.group().equals(wheel) && !cap(v))
                        .mapToDouble(v->v.point().y).min().orElseThrow();
                min=Math.min(min,contact);
                max=Math.max(max,contact);
            }
        }
        System.out.println("M04 flat samples=1440 min="+min+" max="+max);
        assertTrue(min>=0 && max<.00012);
    }

    @Test void bothSteppedApproachesClearWithTheActualArticulatedMesh() throws IOException {
        var model=load();
        double hull=10, parking=10, tire=10;
        int samples=0;
        for(String side:List.of("B","C")) {
            var route=EscortRoadTest.fixedRelay(side);
            double center=route.sample(route.service()).z();
            for(double d=0;d<route.end();d+=.009) {
                var p=route.sample(d);
                double dz=Math.abs(p.z()-center);
                if (dz<44 || dz>76) continue;
                samples++;
                EscortRig.apply(n->bone(model,n),(float)d,p.steering(),p.pitch(),p.frontTravel(),p.rearTravel(),
                        0,false,side.equals("B"),side.equals("C"),false);
                Matrix4f body=new Matrix4f().rotationY((float)-Math.toRadians(p.heading()))
                        .translate(0,.6f,0).rotateX((float)Math.toRadians(p.pitch())).translate(0,-.6f,0);
                var data=vertices(model);
                for(int i=0;i<data.size();i++) {
                    var v=data.get(i);
                    if (cap(v)) continue;
                    var a=body.transformPosition(new Vector3f(v.point()));
                    var b=body.transformPosition(new Vector3f(data.get(i/4*4+(i+1)%4).point()));
                    double z0=p.z()+a.z,z1=p.z()+b.z;
                    double ground=p.y()+a.y-route.roadY((int)Math.floor(p.x()+a.x),(int)Math.floor(z0));
                    // Riser height depends only on Z. Check intersections with
                    // the vertical step face as well as the original vertices.
                    for (int z=(int)Math.floor(Math.min(z0,z1))+1;z<=Math.max(z0,z1);z++) {
                        double y=p.y()+a.y+(z-z0)*(b.y-a.y)/(z1-z0);
                        ground=Math.min(ground,y-Math.max(route.roadY(0,z-1),route.roadY(0,z)));
                    }
                    if (v.group().startsWith("tire_")) tire=Math.min(tire,ground);
                    else if (v.group().equals("parking")) parking=Math.min(parking,ground);
                    else hull=Math.min(hull,ground);
                }
            }
        }
        System.out.println("M04 stepped samples="+samples+" hull="+hull+" parking="+parking+" tire="+tire);
        assertTrue(samples>=20000 && hull>0 && parking>0 && tire>=0);
    }
}
