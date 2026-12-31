package com.myhd2.hd2mission.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import java.util.List;

/** Shared world checks. A station cannot be activated through a ceiling or from a different floor. */
abstract class MainSite {
    static final List<String> IDS=List.of("A","B","C","D");
    final MainEquipment props;
    boolean won;
    MainSite(FieldAccess c){props=new MainEquipment(c.attempt());}
    abstract boolean interact(FieldAccess c,ServerPlayer player,String slot);
    abstract void describe(FieldAccess c);
    abstract void paint(FieldAccess c);
    void advance(FieldAccess c){}
    void release(FieldAccess c){}
    final void win(FieldAccess c,int count) {
        for(int i=0;i<count;i++) {
            String slot=IDS.get(i);
            if(!c.done(slot) && !c.finish(slot))return;
        }
        if(!won) {
            won=true;
            c.victory();
        }
    }
    static Vec3 origin(FieldAccess c,String slot){return Vec3.atBottomCenterOf(c.at(slot));}
    static boolean sameDeck(ServerPlayer p,BlockPos at,double radius) {
        return Math.abs(p.getY()-at.getY())<=1.8 && p.distanceToSqr(Vec3.atBottomCenterOf(at))<=radius*radius;
    }
    static boolean sight(FieldAccess c,ServerPlayer p,BlockPos target,double radius) {
        if(!sameDeck(p,target,radius) || !MainEquipment.loaded(c.level(),target))return false;
        var hit=c.level().clip(new ClipContext(p.getEyePosition(),Vec3.atCenterOf(target),
                ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p));
        return hit.getType()==HitResult.Type.MISS || hit.getBlockPos().equals(target);
    }
    static boolean panel(FieldAccess c,ServerPlayer p,String slot) {
        return sight(c,p,c.at(slot),3.8) || tell(c,p,"请靠近终端，保持视线畅通");
    }
    static boolean tell(FieldAccess c,ServerPlayer p,String text) {
        c.message(p,text);
        return false;
    }
    static int side(FieldAccess c,ServerPlayer p,String slot,int x,int z) {
        int index=p.getX()<c.at(slot).getX()+.5?0:1;
        var target=c.at(slot).offset(index==0?-x:x,0,z);
        return Math.abs(p.getX()-target.getX()-.5)<=1.45 && sight(c,p,target,2.65)?index:-1;
    }
    static void flash(FieldAccess c,Vec3 at,boolean ok) {
        if(MainEquipment.loaded(c.level(),BlockPos.containing(at)))c.level().sendParticles(
                ok?ParticleTypes.ELECTRIC_SPARK:ParticleTypes.SMOKE,at.x,at.y,at.z,10,.32,.25,.32,.03);
    }
    static void hint(FieldAccess c,String slot,String key,String text) {
        if(!c.done(slot) && c.visible(slot))c.stage(slot,key,text);
    }
    static void show(FieldAccess c,String slot){if(!c.visible(slot))c.reveal(slot);}
    static boolean defended(FieldAccess c,String slot,double radius){
        return c.members().stream().anyMatch(p->sameDeck(p,c.at(slot),radius));
    }
    void tube(FieldAccess c,String key,Vec3 foot,int value,int total) {
        double height=.08+1.65*value/total;
        props.put(c,key+"base",Blocks.POLISHED_DEEPSLATE,foot.add(0,.12,0),.72,.24,.72);
        props.put(c,key+"fill",Blocks.CYAN_CONCRETE,foot.add(0,.25+height/2,0),.43,height,.43);
        props.lamp(c,key+"lamp",foot.add(0,2.08,0),value>=total);
    }
}
