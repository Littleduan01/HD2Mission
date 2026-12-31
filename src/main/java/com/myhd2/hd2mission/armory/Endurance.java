package com.myhd2.hd2mission.armory;

/** One sample per four server ticks. Exhaustion recovers at 25%, so there is no speed flicker. */
public final class Endurance {
    private static final int FULL=500;
    private int reserve=FULL;
    private boolean tired;
    public void step(boolean running,boolean scout) {
        if(running) reserve=Math.max(0,reserve-5);
        else reserve=Math.min(FULL,reserve+(scout?12:10));
        if(reserve==0)tired=true;
        if(reserve>=FULL/4)tired=false;
    }
    public void restore(){reserve=FULL;tired=false;}
    public boolean spendDive() {
        if (tired || reserve < 125) return false;
        reserve -= 125;
        if (reserve == 0) tired = true;
        return true;
    }
    public boolean spendClimb() {
        if (tired || reserve < 75) return false;
        reserve -= 75;
        if (reserve == 0) tired = true;
        return true;
    }
    public int percent(){return reserve/5;}
    public boolean tired(){return tired;}
}
