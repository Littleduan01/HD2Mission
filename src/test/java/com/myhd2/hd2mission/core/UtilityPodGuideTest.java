package com.myhd2.hd2mission.core;

import java.util.Map;
import java.util.UUID;

/** Java 21 main. No Minecraft bootstrap, mocked world or service registration. */
public final class UtilityPodGuideTest {
    private static final LandingPoint START = new LandingPoint(8.5,64,9.5);
    private static final LandingPoint AIM = new LandingPoint(17.5,69,20.5);
    private static int checks;

    private static void check(boolean value,String detail) {
        if (!value) throw new AssertionError(detail);
        checks++;
    }

    private static LandingPoint flat(LandingPoint p) {
        return new LandingPoint(p.x(),64,p.z());
    }

    private static final class Payload implements HellpodPayload {
        int impact,deploy,abort,clean;
        LandingPoint expected;
        final HellpodContext initial;

        Payload(String type) {
            UUID id = UUID.randomUUID();
            initial = new HellpodContext(id,UUID.randomUUID(),"test:mission_pod",START,0,0,
                    new HellpodPayloadDescriptor(type,id,Map.of("test","untouched")));
        }

        void context(HellpodContext actual) {
            check(actual.target().equals(expected),"wrong landing");
            check(actual.podInstanceId().equals(initial.podInstanceId())
                    && actual.callerId().equals(initial.callerId()) && actual.descriptor()==initial.descriptor()
                    && actual.missionKey().equals(initial.missionKey()),"changed claim");
        }

        @Override public boolean validateBeforeLaunch(HellpodContext c) { return c.target().equals(START); }
        @Override public void onImpact(HellpodContext c) { context(c);impact++; }
        @Override public boolean deploy(HellpodContext c) { context(c);deploy++;return true; }
        @Override public void abort(HellpodContext c) { context(c);abort++; }
        @Override public void cleanup(HellpodContext c) { context(c);clean++; }
    }

    private static void lifecycle(String type, boolean cancel) {
        var payload = new Payload(type);
        var life = new HellpodLifecycle(payload,payload.initial,400,Long.MAX_VALUE);
        var guide = new UtilityPodGuide(START,UtilityPodGuide.lifetime(124,64,3.2));
        var context = payload.initial;
        check(life.validate(0)&&life.spawned(0),"launch");
        double y=124;
        int tick=0;
        while (life.state().descending()) {
            tick++;
            LandingPoint beacon=new LandingPoint(8.5+.29*tick,69,9.5-.07*tick);
            var last=context.target();
            var p=guide.advance(y,beacon,UtilityPodGuideTest::flat);
            check(p.horizontalDistanceSquared(last)<=UtilityPodGuide.MAX_STEP*UtilityPodGuide.MAX_STEP+1e-9,
                    "unbounded correction");
            context=guide.retarget(context);
            life.updateImpactTarget(p);
            payload.expected=p;
            payload.context(context);
            double base=HellpodGeometry.plantedBaseY(p.y());
            if (y-base<=8) check(guide.locked()&&last.equals(p),"late movement");
            y=Math.max(base,y-(y-base>8?3.2:1.6));
            if (cancel && tick==6) {life.abort(tick);break;}
            life.tick(tick,y<=base+.001);
            check(tick<60,"wrong descent");
        }
        if (!cancel) {
            check(guide.locked()&&guide.reason().equals("terminal"),"missing lock");
            check(context.target().x()>13.0&&context.target().y()==64,"did not track");
            for (int i=1;i<=90;i++) life.tick(tick+i,true);
            check(life.state()==PodState.DEPLOYED,"open");
        }
        life.abort(200);
        life.abort(201);
        check(payload.impact==(cancel?0:1)&&payload.deploy==(cancel?0:1)
                && payload.abort==(cancel?1:0)&&payload.clean==1,"duplicate callback");
        check(payload.initial.target().equals(START),"launch changed");
        System.out.println(type+" cancel="+cancel+" lastSafe="+context.target()+" changes="+guide.corrections());
    }

    public static void main(String[] args) {
        check(UtilityPodGuide.lifetime(124,64,3.2)==29,"normal lease");
        check(UtilityPodGuide.lifetime(1000,-200,3.2)==180,"bounded lease");
        var flight=new UtilityPodGuide(START,34);
        var safe=flight.advance(124,AIM,UtilityPodGuideTest::flat);
        for(int i=0;i<6;i++) {
            int reason=i;
            var previous=flight.advance(120,AIM,p -> switch(reason) {
                case 0 -> null; // unloaded / occupied / blocked
                case 1 -> new LandingPoint(p.x(),70,p.z()); // raised roof
                case 2 -> new LandingPoint(p.x(),59,p.z()); // deep pit
                case 3 -> new LandingPoint(p.x()+1,64,p.z()); // not this requested column
                case 4 -> new LandingPoint(p.x(),Double.NaN,p.z());
                default -> new LandingPoint(p.x(),Double.POSITIVE_INFINITY,p.z());
            });
            check(safe.equals(previous),"unsafe correction "+reason);
        }
        check(flight.refused()==6,"refusal count");
        var moved=flight.advance(117,AIM,p->new LandingPoint(p.x(),65,p.z()));
        check(moved.y()==65&&!moved.equals(safe),"did not reacquire checked terrain");
        check(flight.advance(115,null,p->{throw new AssertionError("lost sensor queried terrain");}).equals(moved),"lost");
        check(flight.locked()&&flight.advance(111,AIM,UtilityPodGuideTest::flat).equals(moved),"retargeted after loss");
        for (var p:new LandingPoint[]{new LandingPoint(Double.NaN,65,0),new LandingPoint(147,65,4)}) {
            var g=new UtilityPodGuide(START,30);
            check(g.advance(112,p,UtilityPodGuideTest::flat).equals(START)&&g.locked(),"teleport");
        }
        var g=new UtilityPodGuide(START,1);
        var first=g.advance(115,AIM,UtilityPodGuideTest::flat);
        check(g.advance(111,AIM,UtilityPodGuideTest::flat).equals(first)&&g.reason().equals("expired"),"timeout");
        var terminal=new UtilityPodGuide(START,10);
        check(terminal.advance(68.75,AIM,UtilityPodGuideTest::flat).equals(START)&&terminal.locked(),"boundary lock");
        for(String type:new String[]{"hd2mission:squad_supply","hd2mission:support_equipment"}) {
            lifecycle(type,false);
            lifecycle(type,true);
        }
        System.out.println("PASS UtilityPodGuideTest assertions="+checks);
    }
}
