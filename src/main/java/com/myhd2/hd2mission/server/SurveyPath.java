package com.myhd2.hd2mission.server;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** M03. Densify only the approved walking lane. A checkpoint is earned by the NPC's feet,
 * never by the escort reaching the end or by time passing. */
final class SurveyPath {
    /** A terminal may be ready one chunk before its bunk. This is a reservation, never a rescue. */
    record Wake(UUID actor,long expires) {
        static final int LIMIT=60;
        enum Result { WAIT, SPAWN, RELEASE, TIMEOUT }
        static Wake start(UUID actor,long now) {return new Wake(actor,now+LIMIT);}
        Result poll(UUID present,boolean inRange,boolean loaded,long now) {
            if(!actor.equals(present) || !inRange)return Result.RELEASE;
            if(now>=expires)return Result.TIMEOUT;
            return loaded?Result.SPAWN:Result.WAIT;
        }
    }
    record Foot(int x,int y,int z) {
        boolean contains(double px,double py,double pz) {
            double dx=px-x-.5,dz=pz-z-.5;
            return Math.abs(py-y)<1.1 && dx*dx+dz*dz<=2.25;
        }
    }
    private final List<Foot> feet;
    private int checkpoint;
    private int stalled;
    private boolean walking;
    SurveyPath(List<Foot> corners) {
        if(corners.size()!=4)throw new IllegalArgumentException("survey route");
        var path=new ArrayList<Foot>();
        path.add(corners.getFirst());
        for(int i=1;i<corners.size();i++) {
            Foot a=corners.get(i-1), b=corners.get(i);
            int dx=b.x-a.x,dz=b.z-a.z;
            if(a.y!=b.y || (dx==0)==(dz==0) || Math.abs((long)dx)+Math.abs((long)dz)>512)
                throw new IllegalArgumentException("survey lane");
            int pieces=(Math.abs(dx)+Math.abs(dz)+3)/4;
            for(int n=1;n<=pieces;n++)
                path.add(new Foot(a.x+Math.round(dx*n/(float)pieces),a.y,a.z+Math.round(dz*n/(float)pieces)));
        }
        feet=List.copyOf(path);
    }
    int count(){return feet.size();}
    Foot current(){return feet.get(checkpoint);}
    int fallbackCount(){return Math.min(3,checkpoint);}
    Foot fallback(int steps) {
        if(steps<0 || steps>fallbackCount())throw new IllegalArgumentException("not an earned checkpoint");
        return feet.get(checkpoint-steps);
    }
    void resume(int steps){
        fallback(steps);
        if(done())throw new IllegalStateException("already registered");
        checkpoint-=steps;
        waitHere();
    }
    Foot next(){return feet.get(Math.min(checkpoint+1,feet.size()-1));}
    boolean done(){return checkpoint==feet.size()-1;}
    int percent(){return checkpoint*100/(feet.size()-1);}
    boolean walking(){return walking;}
    boolean stuck(){return stalled>=100;}
    void waitHere(){walking=false;stalled=0;}
    /** Evaluated every five server ticks. Stop near the edge of the 12 m escort radius. */
    void observe(double x,double y,double z,boolean grounded,boolean guide) {
        if(done() || !guide){waitHere();return;}
        walking=true;
        if(grounded && next().contains(x,y,z)){
            checkpoint++;
            stalled=0;
            if(done())walking=false;
        } else stalled+=5;
    }
}
