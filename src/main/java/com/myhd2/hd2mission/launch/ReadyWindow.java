package com.myhd2.hd2mission.launch;

import java.util.List;
import java.util.Objects;

/** Client-local debounce before committing to a single server request. Caller supplies monotonic milliseconds. */
public final class ReadyWindow {
    public static final long UNDO_MS = 500;
    public record Selection(List<String> slots, Equipment equipment, String grenade, String boosterId) {
        public Selection(List<String> slots,Equipment equipment,String grenade) {
            this(slots,equipment,grenade,null);
        }
        public Selection {
            slots = List.copyOf(slots);
            Objects.requireNonNull(equipment);
            Objects.requireNonNull(grenade);
            if (boosterId!=null && !DeckParty.VITALITY.equals(boosterId))
                throw new IllegalArgumentException("unknown booster");
        }
    }
    private Selection selection;
    private long pressed;
    private boolean sent;

    public boolean active() { return selection != null; }
    public boolean submitted() { return sent; }
    public long undoRemaining(long now) {
        return !active() || sent?0:Math.clamp(UNDO_MS-(now-pressed),0,UNDO_MS);
    }
    public void undo(long now) {
        if(undoRemaining(now)>0)reset();
    }

    /** Only a fresh physical key press can toggle. Holding B never generates another press here. */
    public void press(long now, List<String> slots, Equipment equipment, String grenade) {
        press(now,slots,equipment,grenade,null);
    }
    public void press(long now, List<String> slots, Equipment equipment, String grenade, String boosterId) {
        if (!active()) {
            selection=new Selection(slots,equipment,grenade,boosterId);
            pressed=now;
        } else undo(now);
    }

    public Selection take(long now) {
        if (!active() || sent || now-pressed < UNDO_MS) return null;
        sent=true;
        return selection;
    }

    public boolean timedOut(long now) { return sent && now-pressed > UNDO_MS+10000; }
    public void reset() { selection=null; sent=false; pressed=0; }
}
