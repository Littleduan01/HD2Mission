package com.myhd2.hd2mission.field;

import com.myhd2.hd2mission.armory.Endurance;

import java.util.LinkedHashMap;
import java.util.UUID;

/** One worker mission attempt, one member. All operations are serialized on the server thread. */
public final class FieldKit {
    public record Rules(boolean enabled, int capacity, int windup, int duration,
                        int recovery, int cooldown, int refillOnReinforce, boolean diveCancels) {
        public Rules {
            if (capacity < 1 || capacity > 64
                    || windup < 1 || duration < 1 || recovery < 1 || cooldown < 0 || refillOnReinforce < 0)
                throw new IllegalArgumentException("invalid field kit");
        }
    }

    public enum Stage { IDLE, START, HEAL, FINISH }
    public enum Block { FREE, LOCKED, INTERACTION, STRATAGEM, DIVING }
    public enum Reply { NONE, ACCEPTED, DISABLED, UNAVAILABLE, BUSY, FULL, EMPTY, COOLING,
        INTERRUPTED, EXPIRED, CONSUMED, FINISHED }
    public record Change(Reply reply,float heal) {
        static final Change NONE = new Change(Reply.NONE,0);
    }
    private final Rules rules;
    /** Frozen from the validated launch roster. Rejoining a life never stacks or removes it. */
    private final boolean vitality;
    private final LinkedHashMap<Long,Reply> history=new LinkedHashMap<>();
    private long highest, action, nextReady, started, lastTick=Long.MIN_VALUE;
    private int life=1, count;
    private boolean waiting;
    private UUID lastPod;
    private Stage stage=Stage.IDLE;
    private Endurance endurance=new Endurance();

    public FieldKit(Rules rules) {
        this(rules,null);
    }
    public FieldKit(Rules rules, String boosterId) {
        if(boosterId!=null && !"vitality".equals(boosterId))throw new IllegalArgumentException("unknown booster");
        this.rules=rules;
        vitality=boosterId!=null;
        count=rules.capacity();
    }
    public Rules rules(){return rules;}
    public int count(){return count;}
    public int life(){return life;}
    public long action(){return action;}
    public Stage stage(){return stage;}
    public Endurance endurance(){return endurance;}
    public boolean busy(){return stage!=Stage.IDLE;}
    public int elapsed(long now){return busy()?Math.clamp(now-started,0,Integer.MAX_VALUE):0;}
    public int cooldown(long now){return Math.clamp(nextReady-now,0,Integer.MAX_VALUE);}
    /** Active stim reduces incoming damage by 35% (takes 65% damage). */
    public static final float STIM_DAMAGE_MULTIPLIER = 0.65f;
    public static final float VITALITY_DAMAGE_MULTIPLIER = 0.90f;
    public boolean protectedAt(long now){
        return stage==Stage.HEAL && elapsed(now)<rules.windup()+rules.duration();
    }
    /** Single LivingDamageEvent.Pre calculation. Post receives the actual final damage for limbs. */
    public float incoming(float amount,long now){
        if(!(amount>0))return amount;
        // Preserve the existing stim path first. The 100 HP reference then rounds to exactly 65 → 58.5.
        if(protectedAt(now))amount*=STIM_DAMAGE_MULTIPLIER;
        return vitality?amount*VITALITY_DAMAGE_MULTIPLIER:amount;
    }
    public int missing(){return rules.enabled()?rules.capacity()-count:0;}
    public int replenish(int amount){
        int added=Math.clamp(amount,0,missing());
        count+=added;
        return added;
    }

    /** Rotate the input epoch on reconnect, not the life, kit or remaining cooldown. */
    public void detach(){
        cancel();
        history.clear();
        highest=0;
        action=0;
    }
    public void died(){
        waiting=true;
        cancel();
    }
    /** Only called after  has consumed a real, valid pod claim. */
    public boolean reinforced(UUID pod) {
        if(!waiting || pod==null || pod.equals(lastPod))return false;
        lastPod=pod;
        waiting=false;
        life++;
        detach();
        endurance=new Endurance();
        nextReady=0;
        count=Math.min(rules.capacity(),rules.refillOnReinforce());
        return true;
    }

    public Reply request(int generation,long request,long now,Block block) {
        if(generation!=life || request<1)return Reply.EXPIRED;
        if(request<=highest)return history.getOrDefault(request,Reply.EXPIRED);
        highest=request;
        Reply result;
        if(!rules.enabled())result=Reply.DISABLED;
        else if(waiting || block==Block.LOCKED)result=Reply.UNAVAILABLE;
        else if(block!=Block.FREE || busy())result=Reply.BUSY;
        else if(count==0)result=Reply.EMPTY;
        else if(now<nextReady)result=Reply.COOLING;
        else {
            action=request;
            stage=Stage.START;
            started=now;
            result=Reply.ACCEPTED;
        }
        history.put(request,result);
        if(history.size()>32)history.remove(history.keySet().iterator().next());
        return result;
    }
    public boolean cancel() {
        if(!busy())return false;
        stage=Stage.IDLE;
        return true;
    }

    /** Consume at the first effective pulse. A repeated tick never applies a second pulse. */
    public Change tick(long now,Block block,float gap){
        if(!busy() || now<=lastTick)return Change.NONE;
        lastTick=now;
        if(waiting || block==Block.LOCKED || stage==Stage.START && block!=Block.FREE
                && (block!=Block.DIVING || rules.diveCancels())) {
            cancel();
            return new Change(Reply.INTERRUPTED,0);
        }
        int t=elapsed(now)-rules.windup();
        if(t<0)return Change.NONE;
        Reply reply=Reply.NONE;
        if(stage==Stage.START){
            if(count==0) {
                cancel();
                return new Change(Reply.EMPTY,0);
            }
            count--;
            stage=Stage.HEAL;
            reply=Reply.CONSUMED;
            nextReady=now+rules.cooldown();
        }
        if(t<rules.duration()){
            endurance.restore();
            // Recalculate the gap each tick, including damage taken after injection.
            return new Change(reply,Math.max(0,gap)/(rules.duration()-t));
        }
        if(t<rules.duration()+rules.recovery()){
            stage=Stage.FINISH;
            return Change.NONE;
        }
        cancel();
        return new Change(Reply.FINISHED,0);
    }
}
