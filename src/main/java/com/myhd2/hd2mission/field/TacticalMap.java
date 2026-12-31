package com.myhd2.hd2mission.field;

import com.myhd2.hd2mission.launch.LaunchManifest.Drop;
import java.util.*;

/** The drop table's 512 x 512 survey. North is -Z. Only a cell, never an objective
 * identity or a snapped point, can be selected and sent back to the server. */
public final class TacticalMap {
    private TacticalMap() {}
    public static final int MEMBERS=4, SITES=9, EQUIPMENT_CAP=48, RADIUS=44;
    public static final String RESUPPLY_ICON="hd2:resupply";
    public enum Kind { AREA, NEST, RADAR, EVAC, STATION_A, STATION_B, STATION_C, ECHO, ECHO_CLEAR, RECEIVER, CRANE, POI, FIELD }
    public enum Rig { NONE, FOLDED, DEPLOYED, SEARCH, CALIBRATE, READY, RECORD, SAMPLE, DROPPED, CARRY,
                      BOX, HOOK, LIFT, DELIVERED }
    public record Device(int y,boolean north,Rig pose,UUID carrier,int value){
        public Device {
            if(y<55 || y>132 || pose==null || pose==Rig.NONE || value<0 || value>360)
                throw new IllegalArgumentException("invalid device");
        }
    }
    public record Site(int x,int z,Kind kind,boolean primary,int progress,int step,int steps,boolean done,Device device) {
        public Site(int x,int z,Kind kind,boolean primary,int progress,int step,int steps,boolean done) {
            this(x,z,kind,primary,progress,step,steps,done,null);
        }
        public Site {
            if((kind.ordinal()>=Kind.STATION_A.ordinal() && kind!=Kind.POI)!=(device!=null))
                throw new IllegalArgumentException("missing or unexpected field device");
        }
    }
    public record Equipment(int x,int z,String label,String icon) {
        public Equipment {
            label=label==null?"":label;
            icon=icon==null?"":icon;
        }
        public Equipment(int x,int z,String label){this(x,z,label,"");}
    }
    public enum Tint {
        AMBER(0xffff942f), CYAN(0xff5eccf7), VIOLET(0xffd5a4ff), MINT(0xff9bde80);
        public final int rgb;
        Tint(int rgb){this.rgb=rgb;}
    }
    public record Badge(int slot,Tint tint) {
        public Badge {
            if(slot<1 || slot>MEMBERS)throw new IllegalArgumentException("invalid squad number");
            Objects.requireNonNull(tint);
        }
        public String tag(){return "P"+slot;}
    }
    /** Slot one is reserved even before the owner enters the world. Never reuse a disconnected slot. */
    public static final class Roster {
        private final Map<UUID,Badge> badges=new LinkedHashMap<>();
        private final List<Tint> colors=new ArrayList<>(List.of(Tint.values()));
        public Roster(UUID owner,UUID mission,String raw,UUID attempt) {
            // Fixed unified P1-P4 color order matching Drop Zone, Loadout, and Debrief.
            assign(owner);
            if(com.myhd2.hd2mission.launch.LaunchManifest.read(raw,mission,owner)!=null){
                for(String row:raw.split("~",5))assign(UUID.fromString(row.split("[|]",3)[1]));
            }
        }
        public Badge assign(UUID id){
            if(badges.size()==MEMBERS)return badges.get(id);
            return badges.computeIfAbsent(id,k->new Badge(badges.size()+1,colors.get(badges.size())));
        }
    }
    public record Peer(UUID id,String name,Badge badge,int x,int z,int health,boolean waiting,Drop mark) {}
    public static int rechargeSeconds(int remaining,long ticks){
        return remaining>0 || ticks<=0?0:Math.clamp((ticks+19)/20,1,180);
    }
    public record View(int reinforcements,int rechargeSeconds,List<Site> sites,List<Peer> peers,List<Equipment> equipment) {
        public View {
            if(rechargeSeconds<0 || rechargeSeconds>180 || reinforcements<0
                    || reinforcements>0 && rechargeSeconds!=0)throw new IllegalArgumentException("reinforcement state");
            sites=List.copyOf(sites);
            peers=List.copyOf(peers);
            equipment=List.copyOf(equipment);
            if(sites.size()>SITES || peers.size()>MEMBERS || equipment.size()>EQUIPMENT_CAP)throw new IllegalArgumentException("survey overflow");
        }
        public View(int reinforcements,int rechargeSeconds,List<Site> sites,List<Peer> peers) {
            this(reinforcements,rechargeSeconds,sites,peers,List.of());
        }
    }
    public static Site reveal(int x,int z,boolean radar,boolean primary,boolean discovered,
                              int progress,int step,int steps,boolean done) {
        if(!primary && !discovered && !done)return new Site(x,z,Kind.AREA,false,0,0,0,false);
        return new Site(x,z,radar?Kind.RADAR:Kind.NEST,primary,Math.clamp(progress,0,100),step,steps,done);
    }

    public record Window(int x,int y,int size,int span,int west,int north) {
        public static Window around(int x,int y,int size,int zoom,int px,int pz) {
            int span=512>>Math.clamp(zoom,0,3);
            return new Window(x,y,size,span,Math.clamp(px-span/2,-256,256-span),
                    Math.clamp(pz-span/2,-256,256-span));
        }
        public int horizontal(double world){return x+(int)Math.floor((world-west)*size/span);}
        public int vertical(double world){return y+(int)Math.floor((world-north)*size/span);}
        public Drop pick(double mx,double my){
            if(!(mx>=x && mx<x+size && my>=y && my<y+size))return null;
            return new Drop(west+(int)((mx-x)*span/size),north+(int)((my-y)*span/size));
        }
    }

    /** Per-attempt, strictly sequenced. A new connection gets a fresh capability.
     * The life generation is checked separately by the server. */
    public static final class Pins {
        private record Pin(UUID session,long last,long tick,Drop mark) {}
        private final Map<UUID,Pin> pins=new HashMap<>();
        public void retain(Set<UUID> connected){pins.keySet().retainAll(connected);}
        public UUID session(UUID id){
            if(!pins.containsKey(id) && pins.size()>=MEMBERS)return null;
            return pins.computeIfAbsent(id,k->new Pin(UUID.randomUUID(),0,-10,null)).session;
        }
        public Drop get(UUID id){var p=pins.get(id);return p==null?null:p.mark;}
        public boolean submit(UUID id,UUID session,long seq,long tick,int x,int z,boolean erase){
            var p=pins.get(id);
            if(p==null || !p.session.equals(session) || seq<=p.last || tick-p.tick<5 || !Drop.inside(x,z))return false;
            pins.put(id,new Pin(session,seq,tick,erase?null:new Drop(x,z)));
            return true;
        }
    }
}
