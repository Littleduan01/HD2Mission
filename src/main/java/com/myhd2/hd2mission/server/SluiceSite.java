package com.myhd2.hd2mission.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/** M05. Only the authored gate cells change. No liquid source, fluid tick or flood can escape the channel. */
final class SluiceSite extends MainSite {
    private final MainProgress.Gates flow;
    private final String direction;
    private final int sign;
    private final long[] raised=new long[4];
    private final List<Cell> writes=new ArrayList<>(27);
    private record Cell(BlockPos pos,BlockState after){}
    private static final int FLAGS=Block.UPDATE_CLIENTS|Block.UPDATE_KNOWN_SHAPE;
    SluiceSite(FieldAccess c) {
        super(c);
        flow=new MainProgress.Gates(c.seed());
        sign=flow.upstream==1?-1:1;
        direction=sign<0?"向北 · B→C":"向南 · C→B";
    }
    private static void restore(ServerLevel l,Cell cell){
        if(MainEquipment.loaded(l,cell.pos) && l.getBlockState(cell.pos).equals(cell.after))
            l.setBlock(cell.pos,Blocks.POLISHED_BLACKSTONE_BRICKS.defaultBlockState(),FLAGS);
    }
    private boolean lift(FieldAccess c,String slot) {
        var l=c.level();
        var door=c.at(slot);
        var cells=new ArrayList<Cell>(9);
        for(int x=4;x<=6;x++)for(int y=-2;y<=0;y++) {
            var pos=door.offset(x,y,0);
            var after=(y==-2?Blocks.MAGMA_BLOCK:Blocks.AIR).defaultBlockState();
            if(!MainEquipment.loaded(l,pos))return false;
            var before=l.getBlockState(pos);
            if(before.equals(after))continue; // A previously cleared cell needs no further edit.
            if(!before.is(Blocks.POLISHED_BLACKSTONE_BRICKS))return false;
            cells.add(new Cell(pos,after));
        }
        int mark=writes.size();
        for(var cell:cells) {
            if(!l.setBlock(cell.pos,cell.after,FLAGS) || !l.getBlockState(cell.pos).equals(cell.after)){
                while(writes.size()>mark)restore(l,writes.removeLast());
                return false;
            }
            writes.add(cell);
        }
        return true;
    }
    @Override boolean interact(FieldAccess c,ServerPlayer p,String slot){
        if(!panel(c,p,slot))return false;
        int index=IDS.indexOf(slot);
        boolean held=p.isShiftKeyDown();
        var planned=flow.inspect(index,held);
        boolean changed=planned==MainProgress.Gates.Decision.LIFT && lift(c,slot);
        switch(flow.operate(index,held,changed)){
            case READ -> {
                c.finish("A");
                show(c,"B");
                show(c,"C");
                c.message(p,"泄压渠流向"+direction+"，先开上游");
            }
            case LOCK -> {
                c.message(p,"上游尚未减压，潜行交互解除本地联锁");
                flash(c,origin(c,slot).add(1.2,1,0),false);
            }
            case RESET -> c.message(p,"联锁已复位，请按流向依次开闸");
            case LIFT -> {
                raised[index]=c.now();
                c.finish(slot);
                if(index==3)win(c,4);
                else if(flow.next()==3)show(c,"D");
                flash(c,origin(c,slot).add(5,0,0),true);
            }
            default -> {
                return tell(c,p,flow.locked(index)?"潜行交互解除本地联锁":"闸槽有阻挡，请清理或等待闸区加载");
            }
        }
        return true;
    }
    @Override void describe(FieldAccess c){
        hint(c,"A","observe","{key} 读取观测塔流向");
        for(int i=1;i<=2;i++) {
            String which=IDS.get(i);
            if(flow.locked(i))hint(c,which,"jam","潜行 + {key} 解除本地联锁");
            else if(flow.next()==i)hint(c,which,"release",direction+" · {key} 开闸");
            else hint(c,which,"blocked",direction+" · 先开上游闸");
        }
        hint(c,"D","outfall","{key} 释放末端排放闸");
    }
    @Override void paint(FieldAccess c){
        for(int i=0;i<4;i++) {
            String slot=IDS.get(i);
            if(!props.seen(c,slot))continue;
            Vec3 base=origin(c,slot);
            props.put(c,"spindle"+i,Blocks.COPPER_BLOCK,base.add(1.45,.51,0),.36,1.02,.36);
            props.put(c,"valve"+i,flow.locked(i)?Blocks.RED_CONCRETE:Blocks.YELLOW_CONCRETE,
                    base.add(1.45,1.16,0),1.1,.2,.28,flow.opened(i)?Math.PI/2:0);
            if(!flow.opened(i))continue;
            if(i>0) {
                double up=Math.clamp((c.now()-raised[i])/24.0,0,1);
                props.put(c,"lift"+i,Blocks.POLISHED_BLACKSTONE_BRICKS,base.add(5,-.5+up*3.0,0),3,3,1);
                props.put(c,"hazard"+i,Blocks.YELLOW_CONCRETE,base.add(5,-1.75+up*3.0,0),3.05,.32,1.04);
            }
            // Downstream arrows translate with the actual direction, on the recessed bed.
            double z=sign*((c.now()%48)/3d-8);
            var head=base.add(5,-.84,z);
            props.put(c,"stream"+i,Blocks.SHROOMLIGHT,head,.32,.18,2);
            for(int edge:new int[]{-1,1})
                props.put(c,"arrow"+i+":"+edge,Blocks.ORANGE_CONCRETE,
                        head.add(edge*.37,.025,sign*.71),.25,.23,.92,-sign*edge*.88);
            if(i==3)c.level().sendParticles(ParticleTypes.LAVA,head.x,head.y+.2,head.z,4,1,.2,.8,.05);
        }
    }
    @Override void release(FieldAccess c) {
        for(Cell cell:writes)restore(c.level(),cell);
        writes.clear();
    }
}
