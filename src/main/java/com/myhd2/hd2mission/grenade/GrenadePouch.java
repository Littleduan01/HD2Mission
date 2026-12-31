package com.myhd2.hd2mission.grenade;

import java.util.function.BooleanSupplier;

/** One member and one life. A new connection rotates the sequence window, not the stock. */
public final class GrenadePouch {
    public static final int CAPACITY=4;
    public static final int COOLDOWN=20;
    public enum Result { IGNORED, BLOCKED, EMPTY, COOLING, THROWN }
    private final int life;
    private long visit,highest,ready,revision,lastTick=Long.MIN_VALUE;
    private int count=CAPACITY;

    public GrenadePouch(int life,long visit){this.life=life;this.visit=visit;}
    public int life(){return life;}
    public long visit(){return visit;}
    public int count(){return count;}
    public long nextRevision(){return ++revision;}
    public boolean reconnect(long epoch){
        if(epoch<=visit)return false;
        visit=epoch;
        highest=0;
        return true;
    }
    public int refill(int amount){
        int received=Math.clamp(amount,0,CAPACITY-count);
        count+=received;
        return received;
    }
    public Result request(long epoch,int generation,long sequence,long now,boolean free,BooleanSupplier spawn){
        if(epoch!=visit || generation!=life || sequence<=highest)return Result.IGNORED;
        highest=sequence;
        if(now<=lastTick)return Result.IGNORED;
        lastTick=now;
        if(!free)return Result.BLOCKED;
        if(count==0)return Result.EMPTY;
        if(now<ready)return Result.COOLING;
        if(!spawn.getAsBoolean())return Result.BLOCKED;
        count--;
        ready=now+COOLDOWN;
        return Result.THROWN;
    }
}
