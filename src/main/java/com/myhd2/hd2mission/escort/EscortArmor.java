package com.myhd2.hd2mission.escort;

import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.UUID;

/**
 * The autonomous M04 carrier has no passenger seats. A plate is local to this hull,
 * including its remaining strength and broken status. Figures are POC game tuning.
 */
public final class EscortArmor {
    public static final float MAX_HP=900;
    private static final int HIT_LIMIT=1024, HIT_TICKS=200;
    public enum Kind { DIRECT, BLAST, FRAGMENT, MELEE, CONTACT, COLLISION }
    public enum Zone {
        FRONT(4,220,.80f), LEFT(3,150,.65f), RIGHT(3,150,.65f), REAR(2,120,.50f),
        ROOF(2,100,.60f), WHEELS(1,90,.25f);
        public final int armor, strength;
        final float durability;
        Zone(int armor,int strength,float durability) {
            this.armor=armor;
            this.strength=strength;
            this.durability=durability;
        }
    }

    private record Hit(UUID event,Kind kind) {}
    public record Receipt(Zone zone,int armor,float before,float after,float plate,boolean broke) {
        public float dealt() { return before-after; }
    }

    private final EnumMap<Zone,Float> plates=new EnumMap<>(Zone.class);
    private final LinkedHashMap<Hit,Long> recent=new LinkedHashMap<>();
    private float hp;

    public EscortArmor() { repair(); }
    public float health() { return hp; }
    public boolean destroyed() { return hp<=0; }
    public boolean broken(Zone zone) { return plates.get(zone)<=0; }
    public int armor(Zone zone) { return zone.armor - (broken(zone) ? 1 : 0); }
    public int brokenMask() {
        int result=0;
        for (Zone z:Zone.values()) if (broken(z)) result |= 1<<z.ordinal();
        return result;
    }
    void repair() {
        hp=MAX_HP;
        for (Zone zone:Zone.values()) plates.put(zone,(float)zone.strength);
    }
    void clear() { recent.clear(); }

    /** Map a world contact into the current pitched chassis frame. */
    public static Zone zone(EscortRoute.Pose pose,double x,double y,double z) {
        double dx=x-pose.x(), dz=z-pose.z(), side=pose.lateral(dx,dz);
        double horizontal=pose.along(dx,dz);
        double pitch=Math.toRadians(pose.pitch()), rise=y-pose.y()-EscortRoute.TIRE;
        double along=Math.cos(pitch)*horizontal+Math.sin(pitch)*rise;
        double height=EscortRoute.TIRE+Math.cos(pitch)*rise-Math.sin(pitch)*horizontal;
        if (height<=EscortRoute.TIRE*2 && Math.abs(side)>=.70
                && Math.abs(Math.abs(along)-EscortRoute.AXLES*.5)<=.65) return Zone.WHEELS;
        double length=Math.abs(along)/(EscortRoute.LENGTH*.5);
        double breadth=Math.abs(side)/(EscortRoute.WIDTH*.5);
        if (height>1.72 && height/EscortRoute.HEIGHT>=Math.max(length,breadth)) return Zone.ROOF;
        if (length>=breadth) return along>=0 ? Zone.FRONT : Zone.REAR;
        return side>0 ? Zone.RIGHT : Zone.LEFT;
    }

    /** HD2Weapons' non-Terminid armour rule, applied once to a durable blend.
     * An impact and its blast are separate components, replaying either is a no-op. */
    public Receipt apply(long tick,UUID eventId,Kind kind,Zone zone,int penetration,float standard,float durable) {
        if (destroyed() || eventId==null || kind==null || zone==null || penetration<0 || penetration>100
                || !Float.isFinite(standard) || !Float.isFinite(durable) || standard<0 || durable<0
                || standard>1_000_000 || durable>1_000_000 || standard+durable<=0) return null;
        while (!recent.isEmpty() && tick-recent.firstEntry().getValue()>=HIT_TICKS) recent.pollFirstEntry();
        if (recent.size()>=HIT_LIMIT || recent.putIfAbsent(new Hit(eventId,kind),tick)!=null) return null;
        int av=armor(zone);
        float multiplier=penetration>av ? 1f : penetration==av ? .5f : 0;
        float blend=standard+(durable-standard)*zone.durability;
        float damage=(blend>=1 ? (float)Math.floor(blend) : blend)*multiplier;
        float before=hp;
        boolean intact=!broken(zone);
        hp=Math.max(0,hp-damage);
        float left=Math.max(0,plates.get(zone)-damage);
        plates.put(zone,left);
        return new Receipt(zone,av,before,hp,left,intact && left==0);
    }
}
