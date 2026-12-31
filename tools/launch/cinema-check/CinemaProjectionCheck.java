package com.myhd2.hd2mission.client.launch;

import com.myhd2.hd2mission.starmap.StarCatalog;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.HashSet;

/** Run with assertions on and the client compilation classpath. No world or GPU required. */
public final class CinemaProjectionCheck {
    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ROOT);
        Path assets=Path.of(args[0]).getParent().getParent();
        Path resources=assets.getParent().getParent();
        var catalog=StarCatalog.parse(Files.readString(resources.resolve("data/hd2mission/starmap/catalog.json")));
        var targets=new HashSet<LaunchCinema.Destination>();
        for (var planet:catalog.planets()) for (var point:planet.missions()) {
            if (!catalog.selectable(planet.id(),point.id())) continue;
            var target=LaunchCinema.Destination.from(planet,point);
            assert target.surface().getPath().equals("launch/"+planet.appearance()+".png");
            assert target.molten()==planet.id().equals("flare");
            assert Files.isRegularFile(assets.resolve(target.surface().getPath()));
            assert Math.abs((target.u()-.5)*360-point.lon())<.0001;
            assert Math.abs((.5-target.v())*180-point.lat())<.0001;
            assert targets.add(target);
            System.out.printf("%s -> %s UV %.5f %.5f%n",point.id(),target.surface(),target.u(),target.v());
        }
        assert targets.size()==6;
        CinemaModel model;
        try(var input=Files.newInputStream(Path.of(args[0]))) { model=new CinemaModel(input); }
        var depart=LaunchCinema.class.getDeclaredMethod("departure", Vector3f.class,float.class,float.class,Matrix4f.class);
        var descent=LaunchCinema.class.getDeclaredMethod("descent",Vector3f.class,float.class,float.class,float.class,Matrix4f.class);
        depart.setAccessible(true);
        descent.setAccessible(true);
        // Bow = +X, up = +Y. Port is -Z, starboard +Z. Validate the real clip origins.
        float[] expectedX={14.4f,17.5f,17.5f,14.4f}, expectedZ={-5.15f,-2.7f,2.7f,5.15f};
        int samples=0;
        for(int bay=0;bay<4;bay++) {
            Vector3f start=model.pose(bay,0,0);
            assert Math.abs(start.x-expectedX[bay])<.001 && Math.abs(start.z-expectedZ[bay])<.001 : start;
            System.out.printf("bay=%d launch_%02d X=%.2f Z=%.2f%n",bay,new int[]{4,2,1,3}[bay],start.x,start.z);
            assert Math.abs(model.pose(bay,1.45f,1.45f).y-start.y)<.001;
            float clear=start.y-model.pose(bay,1.63f,1.63f).y;
            float fall=start.y-model.pose(bay,3.8f,3.8f).y;
            assert clear>3.672f : "tail still in sleeve at end of launch stroke";
            assert Math.abs(fall-155.785f)<.001 : fall;
            System.out.printf("0.18 s after release %.3f units, end of departure %.3f units%n",clear,fall);
            for (float aspect:new float[]{16f/9,4f/3,21f/9,1f,9f/16}) {
                var projection=new Matrix4f();
                float prevEye=Float.POSITIVE_INFINITY;
                float maxCenter=0,maxEdgeStep=0;
                Vector3f prevNose=null, prevTail=null;
                for (int i=0;i<=300;i++) {
                    float seconds=i/60f;
                    float clip=Math.max(0,seconds-1.2f);
                    Vector3f center=model.pose(bay,clip,clip);
                    Matrix4f view=(Matrix4f)depart.invoke(null,center,seconds,aspect,projection);
                    // Recover the fixed camera in hull coordinates. A parked ship (even with
                    // a zoom or pan) fails this check during opening, release, and closing.
                    Vector3f eye=new Matrix4f(view).invert().transformPosition(new Vector3f());
                    if (seconds<=4.22f) {
                        assert Math.abs(eye.x+LaunchCinema.shipX(seconds)-144)<.001 : eye;
                        assert Math.abs(eye.y+160)<.001 && Math.abs(eye.z-252)<.001 : eye;
                        if (i>0) assert Math.abs(prevEye-eye.x-41f/60)<.001 : seconds;
                    }
                    prevEye=eye.x;
                    Matrix4f m=new Matrix4f(projection).mul(view);
                    Vector3f p=m.transformProject(new Vector3f(center));
                    Vector3f tail=m.transformProject(new Vector3f(center).add(0,1.836f,0));
                    assert p.isFinite();
                    if (seconds>=2.65f) {
                        Vector3f nose=m.transformProject(new Vector3f(center).add(0,-1.836f,0));
                        assert Math.abs(nose.x)<1 && Math.abs(nose.y)<1 && Math.abs(tail.x)<1 && Math.abs(tail.y)<1;
                    }
                    if (i>=198) {
                        maxCenter=Math.max(maxCenter,Math.max(Math.abs(p.x),Math.abs(p.y)));
                        Vector3f nose=m.transformProject(new Vector3f(center).add(0,-1.836f,0));
                        assert Math.abs(p.x)<.001 && Math.abs(p.y)<.001 : p;
                        assert Math.abs(nose.x)<1 && Math.abs(nose.y)<1 && Math.abs(tail.x)<1 && Math.abs(tail.y)<1;
                        if (prevNose!=null) maxEdgeStep=Math.max(maxEdgeStep,Math.max(
                                prevNose.distance(nose),prevTail.distance(tail)));
                        prevNose=nose;
                        prevTail=tail;
                    }
                    samples++;
                }
                assert maxEdgeStep<.035 : maxEdgeStep;
                System.out.printf("bay=%d aspect=%.2f max center error=%.7f max tip step=%.5f (NDC)%n",
                        bay,aspect,maxCenter,maxEdgeStep);
                for (int i=0;i<=240;i++) {
                    float t=i/60f, top=LaunchCinema.ramp(t,3.62f,3.94f);
                    Vector3f center=model.pose(bay,3.8f,2.8f+Math.abs(1-t%2));
                    Matrix4f view=(Matrix4f)descent.invoke(null,center,t,top,aspect,projection);
                    Matrix4f vp=new Matrix4f(projection).mul(view);
                    Vector3f p=vp.transformProject(new Vector3f(center));
                    assert p.isFinite() && Math.abs(p.x)<.001 && Math.abs(p.y)<.001 && p.z>0 && p.z<1 : p;
                    Vector3f nose=vp.transformProject(new Vector3f(center).add(0,-1.836f,0));
                    Vector3f tail=vp.transformProject(new Vector3f(center).add(0,1.836f,0));
                    if (i==0) {
                        assert nose.distance(prevNose)<.0001f && tail.distance(prevTail)<.0001f;
                    }
                    if (top==0) {
                        double angle=Math.toDegrees(Math.atan2((nose.x-tail.x)*aspect,tail.y-nose.y));
                        assert Math.abs(angle-27)<.01 : angle;
                        assert nose.x>0 && nose.y<0 && tail.x<0 && tail.y>0;
                    }
                    if (top==1) assert Math.abs(nose.x)<.001 && Math.abs(nose.y)<.001;
                    samples++;
                }
            }
        }
        assert Math.abs(CinemaSky.cloudTime(10)-4.2f)<.0001f;
        System.out.println(samples+" projections, 41 units/s along +X, continuous tracking, 27 degrees down-right, cloud speed 42%");
    }
}
