package com.myhd2.hd2mission.grenade;

import java.util.Locale;

/** Game balance POC. Impact shares the GL-21 area profile, frag trades some area for debris. */
public enum GrenadeType {
    FRAG(300,6.5f,3,48,16),
    IMPACT(400,7.5f,3.5f,100,0);

    public final int damage,lifetime,shards;
    public final float radius,inner;
    public static final int PENETRATION=3, DEMOLITION=30;
    GrenadeType(int damage,float radius,float inner,int lifetime,int shards){
        this.damage=damage;this.radius=radius;this.inner=inner;this.lifetime=lifetime;this.shards=shards;
    }
    public boolean detonates(long age,boolean hit){
        return this==IMPACT ? hit && age<=lifetime : age>=lifetime;
    }
    /** The only two tokens that may cross the outfit, launch manifest and plugin boundary. */
    public String token(){return name().toLowerCase(Locale.ROOT);}
    public static GrenadeType parse(String token){
        if(token==null)return null;
        return switch(token){
            case "frag" -> FRAG;
            case "impact" -> IMPACT;
            default -> null;
        };
    }
}
