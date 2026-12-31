package com.myhd2.hd2mission.server;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;

/** M07. Only the calm station accepts a reading. A lost pose cancels the local two-second exposure. */
final class StormSite extends MainSite {
    private static final String[] BEARING={"南","西南","西","西北","北","东北","东","东南"};
    private final MainProgress.Storm storm;
    private final String[] test;
    StormSite(FieldAccess c) {
        super(c);
        storm=new MainProgress.Storm(c.seed(),c.now());
        test=new String[]{"潜行测气压","面向"+BEARING[storm.wind]+"测风向","抬头 45° 测电场"};
        show(c,"B");
        show(c,"C");
    }
    private boolean positioned(FieldAccess c,ServerPlayer p,int i) {
        return storm.valid(i,p.isShiftKeyDown(),p.getYRot(),p.getXRot())
                && sight(c,p,c.at(IDS.get(i)),3.8);
    }
    @Override boolean interact(FieldAccess c,ServerPlayer p,String slot) {
        int index=IDS.indexOf(slot);
        if(storm.waitFor(index,c.now())>0)return tell(c,p,"风暴正在逼近，等待下一次平静窗口");
        if(!storm.begin(index,c.now(),positioned(c,p,index)))return tell(c,p,"靠近终端，"+test[index]);
        c.message(p,"保持观测姿势两秒");
        return true;
    }
    @Override void advance(FieldAccess c){
        int i=storm.armed;
        if(i>=0) {
            boolean here=c.members().stream().anyMatch(p->positioned(c,p,i));
            int done=storm.advance(c.now(),here);
            if(done>=0){
                c.finish(IDS.get(i));
                flash(c,origin(c,IDS.get(i)).add(2,2,0),true);
                if(storm.readings==7)win(c,3);
            } else c.progress(IDS.get(i),storm.ticks*100/MainProgress.Storm.DURATION);
        }
        if(i!=storm.armed || (c.now()-storm.start)%20==0
                || storm.phase(c.now())==MainProgress.Storm.CALM-MainProgress.Storm.DURATION+1)describe(c);
    }
    @Override void describe(FieldAccess c){
        for(int i=0;i<3;i++)if(!storm.done(i)) {
            int remaining=storm.waitFor(i,c.now());
            boolean active=storm.armed==i;
            String text=active?"保持姿势 · 记录中":remaining>0?"平静窗口 "+((remaining+19)/20)+" 秒后开启"
                    :"{key} "+test[i]+" · 保持两秒";
            hint(c,IDS.get(i),"weather"+storm.cycle(c.now())+(active?"run":remaining>0?"wait":"open"),text);
        }
    }
    @Override void paint(FieldAccess c) {
        for(int i=0;i<3;i++) {
            String slot=IDS.get(i);
            if(!props.seen(c,slot))continue;
            var foot=origin(c,slot).add(2,0,0);
            boolean calm=storm.done(i) || storm.current(c.now())==i && storm.phase(c.now())<MainProgress.Storm.CALM;
            double height=calm?2.2+(storm.armed==i?storm.ticks/40d:0):1.15;
            props.put(c,"mast"+i,Blocks.IRON_BLOCK,foot.add(0,height/2,0),.21,height,.21);
            props.lamp(c,"status"+i,foot.add(0,height,0),calm);
            if(i==0)tube(c,"pressure",foot.add(-4,0,0),storm.done(0)?40:storm.armed==0?storm.ticks:0,40);
            if(i==1) {
                double angle=calm?-storm.wind*Math.PI/4:c.now()*.12;
                props.put(c,"vane",Blocks.CYAN_CONCRETE,foot.add(.58*Math.sin(angle),height+.24,.58*Math.cos(angle)),
                        .32,.18,1.18,angle);
            }
            if(i==2)props.put(c,"receiver",Blocks.LIGHT_BLUE_STAINED_GLASS,foot.add(0,height+.29,0),1.35,.24,1.35);
            if(!calm)c.level().sendParticles(ParticleTypes.CLOUD,foot.x,foot.y+1.8,foot.z,14,2,1,2,.13);
            else if(storm.armed==i)flash(c,foot.add(0,height+.4,0),true);
        }
    }
}
