package com.myhd2.hd2mission.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;

/** M08. Wave origins come from the validated nest lanes, not from a radial spawn around the player. */
final class BurrowSite extends MainSite {
    private final MainProgress.Burrows tunnels=new MainProgress.Burrows();
    private int arrivals, redirects, defenses;
    private boolean requested, wasDeployed;
    BurrowSite(FieldAccess c) {
        super(c);
        show(c,"B");
    }
    private boolean launch(FieldAccess c,int outlet,String key) {
        String site=IDS.get(outlet/2);
        if(!c.visible(site) || !defended(c,site,31))return false;
        var path=c.layout().operation().route(site);
        if(path.size()!=2)return false;
        var p=path.get(outlet%2);
        var pos=new BlockPos(p.x(),p.y(),p.z());
        if(!MainEquipment.loaded(c.level(),pos))return false;
        c.waveAt(site,key,pos);
        flash(c,net.minecraft.world.phys.Vec3.atCenterOf(pos),false);
        return true;
    }
    @Override void advance(FieldAccess c) {
        if(c.now()%10==0){
            for(int n=0;n<2;n++) {
                if((arrivals&(1<<n))==0 && !tunnels.shut(n)
                        && launch(c,n*2+(tunnels.open(n,0)?0:1),"outer"+n))arrivals|=1<<n;
            }
            for(int n=0;n<4;n++)if((redirects&(1<<n))!=0 && launch(c,tunnels.divert(n),"reroute"+n)) {
                redirects&=~(1<<n);
                break;
            }
        }
        if(!requested)return;
        boolean deployed=c.deployed("C");
        if(tunnels.advance(deployed,defended(c,"C",9))) {
            win(c,3);
            return;
        }
        if(wasDeployed!=deployed) {
            if(!deployed)c.requestModule("C","stabilizer");
            wasDeployed=deployed;
            describe(c);
        }
        if(tunnels.connected && c.now()%5==0){
            c.progress("C",tunnels.stable*100/MainProgress.Burrows.DURATION);
            if(defenses<3 && tunnels.stable>=defenses*65
                    && launch(c,4+(defenses&1),"counter"+defenses))defenses++;
        }
    }
    @Override boolean interact(FieldAccess c,ServerPlayer p,String slot) {
        if(slot.equals("C")) {
            if(!panel(c,p,slot))return false;
            if(!tunnels.connect(c.deployed("C")))return tell(c,p,"先投送稳定器，等待支架展开后再接入");
            flash(c,origin(c,slot).add(0,1.5,0),true);
            return true;
        }
        int nest=IDS.indexOf(slot),exit=side(c,p,slot,3,-3);
        if(nest<0 || nest>1 || !tunnels.close(nest,exit))
            return tell(c,p,"请靠近终端北侧仍在冒烟的通风口");
        var lane=c.layout().operation().route(slot).get(exit);
        c.closeLane(new BlockPos(lane.x(),lane.y(),lane.z()));
        redirects|=1<<(nest*2+exit);
        flash(c,origin(c,slot).add(exit==0?-3:3,.6,-3),true);
        if(tunnels.shut(nest))c.finish(slot);
        else c.progress(slot,50);
        if(tunnels.clear() && !requested) {
            show(c,"C");
            hint(c,"C","stabilizer","向金环投送稳定器");
            c.requestModule("C","stabilizer");
            requested=true;
        }
        return true;
    }
    @Override void describe(FieldAccess c){
        for(int i=0;i<2;i++) {
            String sides=tunnels.count(i)==0?"东西两":tunnels.open(i,0)?"西侧":"东侧";
            hint(c,IDS.get(i),"vent"+tunnels.count(i),"{key} 封闭北面"+sides+"通道口");
        }
        if(!requested || won)return;
        if(tunnels.connected)hint(c,"C","guard","守住稳定器 9 米范围，防备南侧反扑");
        else if(c.deployed("C"))hint(c,"C","connect","{key} 在母巢终端接入稳定器");
        else hint(c,"C","stabilizer","向金环投送稳定器");
    }
    @Override void paint(FieldAccess c) {
        for(int n=0;n<2;n++)if(props.seen(c,IDS.get(n))) {
            for(int i=0;i<2;i++){
                var at=origin(c,IDS.get(n)).add(i==0?-3:3,0,-3);
                var key="vent"+n+i;
                boolean open=tunnels.open(n,i);
                props.put(c,key,open?Blocks.MAGMA_BLOCK:Blocks.POLISHED_BASALT,at.add(0,.16,0),1.86,.32,1.86);
                props.put(c,key+"cap",open?Blocks.BLACKSTONE:Blocks.IRON_BLOCK,at.add(0,open?.36:.58,0),1.28,
                        open?.08:.52,1.28);
                if(open && c.now()%12==0)flash(c,at.add(0,.56,0),false);
            }
        }
        if(requested && props.seen(c,"C")) {
            var origin=origin(c,"C");
            tube(c,"link",origin.add(-1.4,0,0),tunnels.stable,MainProgress.Burrows.DURATION);
            if(tunnels.connected)props.put(c,"terminal",Blocks.SEA_LANTERN,origin.add(0,1.1,0),.65,.2,.65);
        }
    }
}
