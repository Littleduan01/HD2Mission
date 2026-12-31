package com.myhd2.hd2mission.server;

import net.minecraft.server.level.ServerPlayer;
import java.util.UUID;

/** One main script per Worker attempt. M01 and the relay vehicle have their own controllers. */
public final class MainTask implements FieldAccess.Task {
    private final String template;
    private final int slots;
    private UUID attempt;
    private MainSite route;
    private long lastTick=Long.MIN_VALUE;
    private boolean closed;
    public MainTask(String template) {
        this.template=template;
        slots=switch(template) {
            case "M02","M03","M06","M07","M08","M10" -> 3;
            case "M05","M09" -> 4;
            default -> throw new IllegalArgumentException("unsupported main route");
        };
    }
    private boolean ready(FieldAccess c) {
        if(closed || !template.equals(c.template()) || c.attempt()==null)return false;
        if(route!=null)return attempt.equals(c.attempt());
        for(int i=0;i<slots;i++)if(!c.has(MainSite.IDS.get(i)))return false;
        attempt=c.attempt();
        route=switch(template) {
            case "M02" -> new GeothermalSite(c);
            case "M03" -> new SurveyorSite(c);
            case "M05" -> new SluiceSite(c);
            case "M06" -> new BlackBoxSite(c);
            case "M07" -> new StormSite(c);
            case "M08" -> new BurrowSite(c);
            case "M09" -> new MirrorSite(c);
            case "M10" -> new ArchiveSite(c);
            default -> throw new IllegalArgumentException("unsupported main route");
        };
        route.describe(c);
        return true;
    }
    @Override public void tick(FieldAccess c) {
        if(!ready(c) || lastTick>=c.now())return;
        lastTick=c.now();
        if(!route.won)route.advance(c);
        if(c.now()%4==0) {
            if(!c.members().isEmpty())route.paint(c);
            route.props.finishFrame(c.level());
        }
    }
    @Override public boolean use(FieldAccess c,ServerPlayer actor,String slot) {
        if(!ready(c) || route.won || slot==null || slot.length()!=1 || !MainSite.IDS.contains(slot)
                || !c.has(slot) || !c.visible(slot) || c.done(slot)
                || actor==null || actor.level()!=c.level() || !actor.isAlive() || actor.isSpectator()
                || !c.near(actor,slot,24) || !c.members().contains(actor))return false;
        if(!route.interact(c,actor,slot))return false;
        route.describe(c);
        return true;
    }
    @Override public void close(FieldAccess c) {
        if(closed || route!=null && !attempt.equals(c.attempt()))return;
        closed=true;
        if(route!=null) {
            try {route.release(c);}
            finally {route.props.close(c.level());}
        }
        route=null;
    }
}
