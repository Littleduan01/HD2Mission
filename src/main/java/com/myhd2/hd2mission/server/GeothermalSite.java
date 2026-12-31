package com.myhd2.hd2mission.server;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;

/** M02. Independent loops can be commissioned in either order. Overload trips only the shared mixer. */
final class GeothermalSite extends MainSite {
    private final MainProgress.Power power;
    GeothermalSite(FieldAccess c) {
        super(c);
        power=new MainProgress.Power(c.seed());
        show(c,"B");
    }
    @Override boolean interact(FieldAccess c,ServerPlayer p,String slot){
        switch(slot) {
            case "A" -> {
                int index=side(c,p,slot,2,0);
                if(!power.valve(index))return tell(c,p,power.valves==0?"先开西侧进水阀":"再开东侧回水阀");
                c.progress("A",50);
                flash(c,origin(c,slot).add(index==0?-2:2,1,0),true);
                if(power.valves==2)c.finish("A");
            }
            case "B" -> {
                if(!panel(c,p,slot))return false;
                if(!power.breaker(p.isShiftKeyDown()))return tell(c,p,"保持潜行，接地后再合闸");
                c.finish("B");
                flash(c,origin(c,slot).add(0,1,0),true);
            }
            case "C" -> {
                int index=side(c,p,slot,2,0);
                var result=power.adjust(index,p.isShiftKeyDown());
                if(result==MainProgress.Power.Result.DENIED)return tell(c,p,"靠近西侧蓝柱或东侧黄柱，普通增加、潜行减少");
                if(result==MainProgress.Power.Result.TRIPPED)c.message(p,"中枢过载，已清零调节器。两井仍在线");
                flash(c,origin(c,slot).add(index==0?-2:2,1,0),result!=MainProgress.Power.Result.TRIPPED);
                if(power.complete)win(c,3);
            }
            default -> {return false;}
        }
        if(power.online())show(c,"C");
        return true;
    }
    @Override void describe(FieldAccess c){
        hint(c,"A","intake"+power.valves,power.valves==0?"{key} 开西侧进水阀":"{key} 开东侧回水阀");
        hint(c,"B","breaker","潜行 + {key} 接通供电井");
        if(!power.online() || won)return;
        hint(c,"C","balance"+power.cold+power.power,"西冷 "+power.cold+"/"+power.coldTarget+
                " 东电 "+power.power+"/"+power.powerTarget+" · {key} 增，潜行减");
        c.progress("C",Math.min(99,(power.cold+power.power)*100/6));
    }
    @Override void paint(FieldAccess c){
        for(int i=0;i<2;i++) {
            int x=i==0?-2:2;
            if(props.seen(c,"A")) {
                var foot=origin(c,"A").add(x,0,0);
                boolean open=power.valves>i;
                props.put(c,"pipe"+i,Blocks.OXIDIZED_COPPER,foot.add(0,.45,0),.45,.9,.45);
                props.put(c,"handle"+i,open?Blocks.LIME_CONCRETE:Blocks.RED_CONCRETE,
                        foot.add(0,1,0),1.1,.16,.25,open?Math.PI/2:0);
                if(open && c.now()%20==0)flash(c,foot.add(0,1.2,0),true);
            }
            if(props.seen(c,"C")) {
                int target=i==0?power.coldTarget:power.powerTarget;
                int value=i==0?power.cold:power.power;
                var foot=origin(c,"C").add(x,0,0);
                props.put(c,"base"+i,Blocks.POLISHED_BLACKSTONE,foot.add(0,.14,0),.9,.28,.9);
                for(int n=0;n<target;n++)props.put(c,"meter"+i+n,
                        n<value?(i==0?Blocks.CYAN_CONCRETE:Blocks.YELLOW_CONCRETE):Blocks.GRAY_STAINED_GLASS,
                        foot.add(0,.51+n*.44,0),.62,.38,.62);
                props.lamp(c,"gauge"+i,foot.add(0,.52+target*.44,0),value==target);
            }
        }
        if(props.seen(c,"B")) {
            var generator=origin(c,"B").add(-1.6,0,0);
            props.put(c,"relay",Blocks.CUT_COPPER,generator.add(0,.5,0),.8,1,.8);
            props.put(c,"arm",Blocks.YELLOW_CONCRETE,generator.add(0,1.25,0),1.25,.19,.25,power.live?1.57:0);
            props.lamp(c,"relay-lit",generator.add(0,1.5,0),power.live);
        }
    }
}
