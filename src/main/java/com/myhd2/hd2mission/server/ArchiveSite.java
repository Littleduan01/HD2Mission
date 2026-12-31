package com.myhd2.hd2mission.server;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import java.util.Comparator;
import java.util.UUID;

/** M10. Either station can own the first batch. A completed segment cannot restart its encounter. */
final class ArchiveSite extends MainSite {
    private final MainProgress.Archives files=new MainProgress.Archives();
    private UUID courier;
    private int checkpoint=-1;
    ArchiveSite(FieldAccess c) {
        super(c);
        show(c,"B");
    }
    private ServerPlayer holder(FieldAccess c) {
        if(courier!=null)for(var p:c.members())if(courier.equals(p.getUUID()))return p;
        return null;
    }
    private void pickup(FieldAccess c,int radius) {
        var station=IDS.get(checkpoint);
        var here=c.at(station);
        var runner=c.members().stream().filter(p->sameDeck(p,here,radius))
                .min(Comparator.comparingDouble(p->p.distanceToSqr(origin(c,station)))).orElse(null);
        if(runner!=null) {
            courier=runner.getUUID();
            c.message(runner,"已取出档案模块，请携带到下一站");
            c.pinpoint(station,runner.blockPosition());
            describe(c);
        }
    }
    @Override boolean interact(FieldAccess c,ServerPlayer p,String slot) {
        if(!panel(c,p,slot))return false;
        int n=IDS.indexOf(slot);
        if(!files.available(n))return tell(c,p,"已有档案站在传输，先完成当前段");
        if(files.finished>0) {
            var runner=holder(c);
            if(runner==null || !sameDeck(runner,c.at(slot),9))return tell(c,p,"请等待携带档案模块的队员到站");
        }
        if(!files.start(n))return false;
        if(checkpoint>=0)c.clearPin(IDS.get(checkpoint));
        courier=null;
        c.wave(slot,"archive-start");
        flash(c,origin(c,slot).add(1.6,1,0),true);
        return true;
    }
    @Override void advance(FieldAccess c) {
        int n=files.active;
        if(n<0) {
            if(checkpoint<0)return;
            var runner=holder(c);
            if(courier!=null && (runner==null || !c.layout().contains(runner.getX(),runner.getZ()))) {
                courier=null;
                c.pinpoint(IDS.get(checkpoint),c.at(IDS.get(checkpoint)));
                describe(c);
            }
            if(courier!=null && runner!=null && c.now()%10==0)c.pinpoint(IDS.get(checkpoint),runner.blockPosition());
            if(courier==null)pickup(c,6);
            return;
        }
        String slot=IDS.get(n);
        boolean occupied=defended(c,slot,9);
        int done=files.advance(occupied);
        if(done>=0) {
            c.finish(slot);
            checkpoint=n;
            if(done==2)win(c,3);
            else {
                if(files.finished==2)show(c,"C");
                pickup(c,9);
                describe(c);
            }
        } else if(occupied) {
            if(files.elapsed==files.duration()/2)c.wave(slot,"archive-mid");
            if(files.elapsed%4==0)c.progress(slot,files.elapsed*100/files.duration());
        }
    }
    @Override void describe(FieldAccess c) {
        for(int i=0;i<3;i++){
            var slot=IDS.get(i);
            if(!c.visible(slot) || c.done(slot))continue;
            if(files.active==i)hint(c,slot,"hold","守住 9 米范围完成写入，离开暂停");
            else if(files.active>=0)hint(c,slot,"standby","先完成 "+IDS.get(files.active)+" 点写入");
            else if(files.finished==0)hint(c,slot,"initial","{key} 接管首批档案，两站任选");
            else if(courier==null)hint(c,slot,"return","返回 "+IDS.get(checkpoint)+" 站取回档案模块");
            else {
                var runner=holder(c);
                String name=runner==null?"队友":runner.getGameProfile().getName();
                hint(c,slot,"insert",name+" 携带模块 · {key} "+(i==2?"总库保存":"第二段迁移"));
            }
        }
    }
    @Override void paint(FieldAccess c) {
        var runner=holder(c);
        for(int i=0;i<3;i++) {
            String slot=IDS.get(i);
            if(!props.seen(c,slot))continue;
            var foot=origin(c,slot).add(1.85,0,0);
            int value=c.done(slot)?100:files.active==i?files.elapsed*100/files.duration():0;
            tube(c,"archive"+i,foot,value,100);
            if(files.active==i || checkpoint==i && runner==null && files.active<0) {
                props.put(c,"memory",Blocks.AMETHYST_BLOCK,foot.add(0,2.45,0),.65,.45,.45,c.now()*.05);
            }
        }
        if(runner!=null)props.put(c,"memory",Blocks.AMETHYST_BLOCK,runner.position().add(0,2.15,0),.51,.38,.38,c.now()*.04);
    }
    @Override void release(FieldAccess c) {
        if(checkpoint>=0)c.clearPin(IDS.get(checkpoint));
        courier=null;
    }
}
