package com.myhd2.hd2core.mission;

import com.myhd2.hd2mission.escort.EscortRoute;
import com.myhd2.hd2mission.escort.EscortRun;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import com.myhd2.hd2protocol.FieldBlueprint;

/** Run with starMapCodecTest. Use the real HD2Core contract on both generated lanes. */
public class EscortRoadTest {
    public static EscortRoute fixedRelay(String side) {
        return lane(build(-2299737174461963132L,74),side);
    }
    private static EscortRoute lane(OperationPlan p,String side) {
        var path=p.route(side).stream().map(w->new EscortRoute.Point(w.x(),w.y(),w.z())).toList();
        return new EscortRoute(path,p.forkIndex(),p.stopIndex(side),(x,z)->p.roadY(side,x,z));
    }

    private static OperationPlan build(long seed,int y) {
        var id=new UUID(19,seed);
        var generated=new FieldBlueprint(id,"M04",seed,y);
        var paths=new LinkedHashMap<String,List<OperationPlan.Waypoint>>();
        generated.routes.forEach((key,points)->paths.put(key,points.stream()
                .map(v->new OperationPlan.Waypoint(v.x(),v.y(),v.z())).toList()));
        return new OperationPlan(id,"M04",1,"",Map.of(),paths);
    }

    @Test void bothBranchesStayInsideTheGradedEnvelopeAndCrossEveryRiser() {
        double maxWidth=0,maxHeight=0,maxTilt=0,maxStep=0,minRadius=Double.POSITIVE_INFINITY;
        int samples=0;
        for(int y:new int[]{72,82,92}) for(long seed:new long[]{-2299737174461963132L,1L,-1L,19L}) {
            OperationPlan plan=build(seed,y);
            for (String side:List.of("B","C")) {
                var route=lane(plan,side);
                var run=new EscortRun(UUID.randomUUID(),lane(plan,"B"),lane(plan,"C"));
                assertTrue(run.bind(UUID.randomUUID(),0));
                assertTrue(run.use("A",false));
                assertEquals(14,route.fork(),1e-7);
                var prev=route.sample(0);
                for(int step=0;step<4200 && !run.closed();step++) {
                    if(run.phase()==EscortRun.Phase.FORK) assertTrue(run.use("A","C".equals(side)));
                    if(run.phase()==EscortRun.Phase.SERVICE) {
                        assertEquals(plan.route(side).get(plan.stopIndex(side)).x()+.5,run.pose().x(),1e-6);
                        assertEquals(y+1,run.pose().y(),1e-6);
                        assertTrue(run.use(side,false));
                    }
                    if(run.phase()==EscortRun.Phase.RELAY) {
                        assertEquals(y+4,run.pose().y(),1e-6);
                        assertTrue(run.use("D",false));
                        break;
                    }
                    double ds=run.next()-run.distance();
                    run.advance(true,EscortRun.Road.FREE);
                    var pose=run.pose();
                    double theta=Math.abs(Math.toRadians(pose.heading()-prev.heading()));
                    if (theta>1e-4) minRadius=Math.min(minRadius,ds/theta);
                    maxWidth=Math.max(maxWidth,Math.max(pose.extentX(),pose.extentZ())*2);
                    maxStep=Math.max(maxStep,Math.abs(pose.y()-prev.y()));
                    maxTilt=Math.max(maxTilt,Math.abs(pose.pitch()));
                    for (int z=(int)Math.floor(pose.z()-pose.extentZ());z<=Math.floor(pose.z()+pose.extentZ());z++)
                        maxHeight=Math.max(maxHeight,pose.roof()-plan.roadY(side,(int)pose.x(),z));
                    assertTrue(Math.abs(pose.frontTravel())<=.5 && Math.abs(pose.rearTravel())<=.5);
                    assertTrue(Double.isFinite(pose.x()) && Double.isFinite(pose.z()));
                    samples++;
                    prev=pose;
                }
                assertEquals(EscortRun.Phase.FINISHED,run.phase());
            }
        }
        System.out.println("M04 scenarios=24 swept="+samples+" maxAxisSpan="+maxWidth+" roofAboveRoad="+maxHeight
                +" maxPitchDegrees="+maxTilt+" maxRisePerTick="+maxStep+" minTurnRadius="+minRadius);
        assertTrue(minRadius>=EscortRoute.MIN_RADIUS);
        assertTrue(maxStep<.2);
        assertTrue(maxWidth<6);
        assertTrue(maxHeight<4);
        assertTrue(maxTilt>5 && maxTilt<26);
    }
}
