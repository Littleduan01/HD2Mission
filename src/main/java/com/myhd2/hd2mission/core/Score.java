package com.myhd2.hd2mission.core;

import java.util.UUID;

/** One timeline per mission. Tick only after adapter side effects (hull, route) succeeded. */
public final class Score {
    public enum Scene { SILENCE, BRIDGE, FRONTIER, DEPLOY, ALERT, COMBAT, BREACH, EVAC }
    public enum Cue { NONE, EVAC_ACK, EVAC_APPROACH, EVAC_TOUCHDOWN, RAMP_OPEN,
        BOARD_TICK, EVAC_DEPART, EVAC_ABORT, STIM_READY, STIM_INJECT, SUPPLY_LAND, SUPPLY_TAKEN,
        DIVE_LAND, OBJECTIVE_DONE, BUG_ALERT, BUG_BREACH }

    private UUID attempt;
    private boolean approach;
    // The warning follows active calls and holes. Music can independently switch to evac or calm.
    private boolean invasion;
    public boolean invasion() { return invasion; }
    public boolean setInvasion(boolean active) {
        if (invasion == active) return false;
        invasion = active;
        return true;
    }
    private int lastSecond;
    private ExtractionRun.Phase previous;
    private long deployUntil, alertUntil, combatUntil, breachUntil;

    public void markDeploy(long now) { deployUntil = now + 280L; }
    public void markAlert(long now)  { alertUntil  = now + 200L; }
    public void markCombat(long now) { combatUntil = now + 240L; }
    public void markBreach(long now) { breachUntil = now + 300L; }
    public void markCalm() { alertUntil = combatUntil = breachUntil = 0L; }
    public Cue update(UUID call, ExtractionRun.Phase phase, boolean boarded, int ticks) {
        if (!call.equals(attempt)) {
            attempt=call;
            previous=null;
            approach=false;
            lastSecond=Integer.MAX_VALUE;
        }
        boolean changed=phase!=previous;
        previous=phase;
        if (phase==ExtractionRun.Phase.BOARDING && !changed && boarded && ticks>0) {
            int second=(ticks+19)/20;
            if (second>=lastSecond) return Cue.NONE;
            lastSecond=second;
            return Cue.BOARD_TICK;
        }
        if (!changed) return Cue.NONE;
        return switch (phase) {
            case WAITING -> Cue.EVAC_ACK;
            case APPROACH -> {
                if (approach) yield Cue.NONE;
                approach=true;
                yield Cue.EVAC_APPROACH;
            }
            case BOARDING -> Cue.EVAC_TOUCHDOWN;
            case DEPARTING -> Cue.EVAC_DEPART;
            case ABORTED -> Cue.EVAC_ABORT;
            default -> Cue.NONE;
        };
    }
    public Scene scene(boolean released,boolean closed) {
        return scene(released, closed, 0L);
    }
    /** Priority: EVAC > BREACH > COMBAT > ALERT > DEPLOY > FRONTIER. */
    public Scene scene(boolean released, boolean closed, long now) {
        if (closed || !released) return Scene.SILENCE;
        if (previous == ExtractionRun.Phase.COMPLETE) return Scene.SILENCE;
        if (previous != null && previous != ExtractionRun.Phase.ABORTED) return Scene.EVAC;
        if (now > 0L) {
            if (now < breachUntil) return Scene.BREACH;
            if (now < combatUntil) return Scene.COMBAT;
            if (now < alertUntil)  return Scene.ALERT;
            if (now < deployUntil) return Scene.DEPLOY;
        }
        return Scene.FRONTIER;
    }

    /** TCP preserves order. New visits inherit the scene but never an old cue or ramp timer. */
    public static final class Playback {
        private long epoch, sequence;
        private int ramp;
        private boolean holding;
        public boolean holdMusic(Scene scene) { return scene==Scene.EVAC && holding; }
        public boolean accept(long visit,long serial,Cue cue) {
            if (visit<epoch || (visit==epoch && serial<=sequence)) return false;
            // A late join without an ACK keeps the original evacuation score.
            if (visit!=epoch) holding=false;
            switch (cue) {
                case EVAC_ACK -> holding=true;
                case EVAC_APPROACH, EVAC_TOUCHDOWN, BOARD_TICK, EVAC_ABORT, EVAC_DEPART -> holding=false;
                default -> { }
            }
            if (visit!=epoch || cue==Cue.EVAC_ABORT || cue==Cue.EVAC_DEPART || cue==Cue.EVAC_ACK) ramp=0;
            epoch=visit;
            sequence=serial;
            if (cue==Cue.EVAC_TOUCHDOWN) ramp=9;
            return true;
        }
        public boolean rampReady() { return ramp>0 && --ramp==0; }
    }
}
