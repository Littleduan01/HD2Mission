package com.myhd2.hd2mission.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;
import java.util.BitSet;

/** M09. Visible light travels between four physical optical centres. Never force a distant chart chunk. */
final class MirrorSite extends MainSite {
    private static final String[] NAMES={"南","西南","西","西北","北","东北","东","东南"};
    private static final String[] FILTER={"红","绿","蓝"};
    private static final Block[] GLASS={Blocks.RED_STAINED_GLASS,Blocks.LIME_STAINED_GLASS,Blocks.LIGHT_BLUE_STAINED_GLASS};
    private static final Block[] LIGHT={Blocks.RED_CONCRETE,Blocks.LIME_CONCRETE,Blocks.LIGHT_BLUE_CONCRETE};
    private final MainProgress.Optics beam;
    private final Vec3[] centers=new Vec3[4];
    private final BlockPos[] occluded=new BlockPos[3];
    private final BitSet[] obstacles={new BitSet(513),new BitSet(513),new BitSet(513)};
    private int blockers;
    MirrorSite(FieldAccess c) {
        super(c);
        var path=c.layout().operation().route("beam");
        if(path.size()!=4)throw new IllegalArgumentException("optical route");
        for(int i=0;i<4;i++){
            var pos=path.get(i);
            centers[i]=new Vec3(pos.x()+.5,pos.y()+.5,pos.z()+.5);
        }
        for(int i=0;i<3;i++){
            if(centers[i].y!=centers[i+1].y || centers[i].distanceTo(centers[i+1])>512)
                throw new IllegalArgumentException("optical span");
            bearing(i); // The generator protects one cardinal voxel row per segment.
        }
        beam=new MainProgress.Optics(c.seed(),bearing(1),bearing(2));
    }
    private int bearing(int n) {
        var v=centers[n+1].subtract(centers[n]);
        return MainProgress.Optics.cardinal((int)v.x,(int)v.z);
    }
    private int trace(FieldAccess c) {
        // The generator has checked every original voxel. Preserve observed obstacles even if
        // their chunk is unloaded while someone tries to confirm at the other end of the map.
        int blocked=0;
        for(int i=0;i<3;i++) {
            var a=centers[i];
            var b=centers[i+1];
            var start=BlockPos.containing(a);
            var pos=new BlockPos.MutableBlockPos();
            int dx=Double.compare(b.x,a.x),dz=Double.compare(b.z,a.z);
            int cx=Integer.MIN_VALUE,cz=Integer.MIN_VALUE;
            LevelChunk chunk=null;
            int length=(int)a.distanceTo(b);
            for(int step=0;step<=length;step++){
                pos.set(start.getX()+dx*step,start.getY(),start.getZ()+dz*step);
                if(cx!=pos.getX()>>4 || cz!=pos.getZ()>>4) {
                    cx=pos.getX()>>4;
                    cz=pos.getZ()>>4;
                    chunk=c.level().getChunkSource().getChunkNow(cx,cz);
                }
                if(chunk==null)continue;
                var material=chunk.getBlockState(pos);
                boolean opaque=!material.isAir() && material.getCollisionShape(c.level(),pos).clip(a,b,pos)!=null;
                obstacles[i].set(step,opaque);
            }
            int first=obstacles[i].nextSetBit(0);
            occluded[i]=first<0?null:start.offset(dx*first,0,dz*first);
            if(first>=0)blocked|=1<<i;
        }
        return blocked;
    }
    @Override void advance(FieldAccess c) {
        if(!beam.powered || c.members().isEmpty() || c.now()%20!=0)return;
        int current=trace(c);
        if(current!=blockers) {
            blockers=current;
            beam.trace(blockers);
            describe(c);
        }
    }
    @Override boolean interact(FieldAccess c,ServerPlayer p,String slot) {
        if(!panel(c,p,slot))return false;
        int n=IDS.indexOf(slot);
        blockers=trace(c);
        if(!beam.act(n,p.isShiftKeyDown(),blockers)) {
            describe(c);
            return tell(c,p,beam.lit!=3?problem():"光色不匹配，切换为"+FILTER[beam.color]+"色后潜行确认");
        }
        if(n==0){
            c.finish("A");
            c.message(p,"记录光源颜色 · "+FILTER[beam.color]+"色");
        } else if(n<3) {
            c.message(p,"反射方向 "+NAMES[beam.heading[n-1]]+" · "+problem());
        }
        if(beam.complete)win(c,4);
        flash(c,centers[n],true);
        return true;
    }
    private String problem(){
        if(beam.lit==3)return "光路连通";
        var pos=occluded[beam.lit];
        if(pos!=null)return beam.lit+1<beam.visible ? "遮挡 "+pos.getX()+" "+pos.getY()+" "+pos.getZ()
                :"第 "+(beam.lit+1)+" 段有遮挡，沿光路排查";
        return IDS.get(beam.lit)+" 塔光束偏离";
    }
    @Override void describe(FieldAccess c) {
        if(won)return;
        hint(c,"A","lamp","{key} 读取光色并启用光源");
        if(!beam.powered)return;
        for(int i=1;i<beam.visible;i++)show(c,IDS.get(i));
        for(int i=1;i<=2;i++){
            var slot=IDS.get(i);
            if(!c.visible(slot))continue;
            int angle=beam.heading[i-1];
            String signal=beam.lit>i?"连通":beam.lit<i || occluded[i]!=null?problem():"目标"+NAMES[beam.target[i-1]];
            hint(c,slot,"reflect"+angle,"出光"+NAMES[angle]+" · "+signal+" · {key} 转，潜行反转");
            c.progress(slot,beam.lit>i?99:angle==beam.target[i-1]?50:10);
        }
        if(c.visible("D"))hint(c,"D","filter"+beam.filter,beam.lit<3?problem():
                "光源"+FILTER[beam.color]+"，滤镜"+FILTER[beam.filter]+" · {key} 换色，潜行确认");
    }
    private void light(FieldAccess c,int i) {
        Vec3 from=centers[i],to=centers[i+1];
        Vec3 delta=to.subtract(from);
        int count=(int)Math.ceil(delta.length()/12);
        double width=Math.abs(delta.x)/count+.15,depth=Math.abs(delta.z)/count+.15;
        for(int n=0;n<count;n++) {
            var mid=from.lerp(to,(n+.5)/count);
            if(c.members().stream().noneMatch(p->p.distanceToSqr(mid)<=108*108))continue;
            props.put(c,"light"+i+"_"+n,LIGHT[beam.color],mid,width,.15,depth);
        }
    }
    @Override void paint(FieldAccess c){
        for(int i=0;i<beam.visible;i++) {
            if(!props.seen(c,IDS.get(i)))continue;
            var center=centers[i];
            props.put(c,"pole"+i,Blocks.POLISHED_DEEPSLATE,center.add(0,-1.87,0),.31,3.12,.31);
            if(i==0 || i==3) {
                int color=i==0?beam.color:beam.filter;
                props.put(c,"window"+i,GLASS[color],center,1.5,1.52,1.5);
                props.put(c,"bulb"+i,beam.powered?Blocks.SEA_LANTERN:Blocks.IRON_BLOCK,center,.72,.72,.72);
            } else {
                // The mirror normal bisects the incoming reverse ray and outgoing direction.
                double yaw=beam.heading[i-1]*Math.PI/4;
                var output=new Vec3(-Math.sin(yaw),0,Math.cos(yaw));
                var incident=center.subtract(centers[i-1]).normalize();
                var normal=output.subtract(incident);
                double angle=normal.lengthSqr()<.001?Math.PI/2-yaw:Math.atan2(normal.x,normal.z);
                props.put(c,"mirror"+i,Blocks.IRON_BLOCK,center,2.5,1.47,.19,angle);
                props.put(c,"pointer"+i,LIGHT[beam.color],center.add(output.scale(.92)).add(0,.93,0),.26,.25,1.7,-yaw);
                props.lamp(c,"status"+i,center.add(0,1.3,0),beam.lit>i);
            }
        }
        for(int i=0;i<beam.lit;i++)light(c,i);
    }
}
