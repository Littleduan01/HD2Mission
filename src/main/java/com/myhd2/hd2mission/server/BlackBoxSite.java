package com.myhd2.hd2mission.server;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.Comparator;

import static com.myhd2.hd2mission.server.MainProgress.Recorder.State.*;

/** M06. A and B remain usable recovery anchors until the payload is irrevocably locked at C. */
final class BlackBoxSite extends MainSite {
    private final MainProgress.Recorder box=new MainProgress.Recorder();
    private int revision;
    BlackBoxSite(FieldAccess c){super(c);}
    private ServerPlayer carrier(FieldAccess c) {
        if(box.holder==null)return null;
        for(var p:c.members())if(box.holder.equals(p.getUUID()))return p;
        return null;
    }
    @Override void advance(FieldAccess c) {
        if(box.holder!=null) {
            var p=carrier(c);
            if(p==null || !c.layout().contains(p.getX(),p.getZ()) || p.getY()<c.level().getMinBuildHeight()
                    || p.getY()>=c.level().getMaxBuildHeight()) {
                box.recover(box.holder);
                describe(c);
            } else if(c.now()%10==0)c.pinpoint("A",p.blockPosition());
        }
        if(box.advance(box.state==LATCHED && c.uploaded("C"))) {
            if(box.state==SENT)win(c,3);
            else if(box.state==DECODED) {
                show(c,"C");
                flash(c,origin(c,"B").add(2,1,0),true);
            }
            describe(c);
        }
        if(box.state==DECODING && c.now()%4==0)c.progress("B",box.ticks*96/MainProgress.Recorder.DECODE_TICKS);
    }
    @Override boolean interact(FieldAccess c,ServerPlayer p,String slot) {
        if(!panel(c,p,slot))return false;
        var actor=p.getUUID();
        if(actor.equals(box.holder) && p.isShiftKeyDown()) {
            var partner=c.members().stream().filter(q->q!=p && p.distanceToSqr(q)<=9 && p.hasLineOfSight(q))
                    .min(Comparator.comparingDouble(q->p.distanceToSqr(q))).orElse(null);
            if(partner!=null) {
                if(!box.handoff(actor,partner.getUUID()))return false;
                revision++;
                c.message(p,"已把黑匣子交给 "+partner.getGameProfile().getName());
                c.message(partner,"接过黑匣子，前往"+(box.state==RAW?"解码站 B":"发射台 C"));
            } else {
                box.recover(actor);
                c.message(p,"附近没有队友，黑匣子已送回"+(box.state==WRECK?"残骸 A":"解码站 B"));
            }
        } else if(box.pickup(slot,actor)) {
            if(box.state==RAW)show(c,"B");
            c.message(p,"已携带黑匣子。在终端旁潜行交互可交给身边队友");
        } else if(box.place(slot,actor)) {
            if(box.state==DECODING)c.wave("B","decode");
            if(box.state==LATCHED) {
                c.finish("A");
                c.finish("B");
                hint(c,"C","latched","黑匣子已锁定，呼叫上传并守住发射台");
                c.requestUpload("C",8,160);
                c.wave("C","uplink");
            }
        } else return tell(c,p,box.holder==null?"请按设备提示操作":"仅携带者可接驳，在终端旁潜行交互可交接");
        flash(c,origin(c,slot).add(2,1,0),true);
        return true;
    }
    @Override void describe(FieldAccess c) {
        String key="flight"+box.state.ordinal()+"_"+revision;
        var runner=carrier(c);
        String who=runner==null?"队友":runner.getGameProfile().getName();
        if(runner==null)c.clearPin("A");
        else c.pinpoint("A",runner.blockPosition());
        switch(box.state) {
            case WRECK -> {
                hint(c,"A",key,box.recovered?"{key} 找回黑匣子":"{key} 从残骸取出黑匣子");
                hint(c,"B",key,"返回 A 取回黑匣子");
                c.progress("A",0);
            }
            case RAW -> {
                hint(c,"A",key,who+" 携带中，潜行交互交接");
                hint(c,"B",key,"{key} 插入黑匣子解码");
                c.progress("A",90);
            }
            case DECODING -> {
                hint(c,"A",key,"黑匣子已送达 B");
                hint(c,"B",key,"解码中，留意指示灯");
            }
            case DECODED -> {
                hint(c,"A",key,"解码完成，前往 B 取件");
                hint(c,"B",key,box.recovered?"{key} 找回已解码黑匣子":"{key} 取回已解码黑匣子");
                hint(c,"C",key,"取回 B 点载荷再接驳");
                c.progress("B",96);
            }
            case CARRIED -> {
                hint(c,"A",key,"解码完成，前往 C");
                hint(c,"B",key,who+" 携带中，潜行交互交接");
                hint(c,"C",key,"{key} 插入发射台，锁定黑匣子");
                c.progress("B",99);
            }
            case LATCHED, SENT -> { /* Upload state and progress belong to the shared J implementation. */ }
        }
    }
    @Override void release(FieldAccess c){c.clearPin("A");}
    @Override void paint(FieldAccess c) {
        Vec3 at=null;
        double angle=0;
        if(box.holder!=null) {
            var p=carrier(c);
            if(p!=null) {
                angle=-Math.toRadians(p.getYRot());
                at=p.position().add(-Math.sin(angle)*.43,1.12,-Math.cos(angle)*.43);
            }
        } else {
            String slot=switch(box.state) {
                case WRECK -> "A";
                case DECODING, DECODED -> "B";
                default -> "C";
            };
            if(props.seen(c,slot))at=origin(c,slot).add(2,box.state==LATCHED?.58:.86,0);
        }
        if(at!=null) {
            props.put(c,"box",Blocks.BLACK_CONCRETE,at,.72,.44,.31,angle);
            props.put(c,"seal",Blocks.ORANGE_CONCRETE,at.add(0,.015,0),.742,.1,.33,angle);
            props.lamp(c,"code",at.add(0,.24,0),box.state==DECODED || box.state==CARRIED || box.state==SENT);
        }
        for(String slot:IDS.subList(0,3))if(props.seen(c,slot)) {
            var base=origin(c,slot).add(2,.24,0);
            props.put(c,"cradle"+slot,Blocks.POLISHED_BLACKSTONE,base,1.28,.48,.8);
            if(slot.equals("B")) {
                double height=box.state==DECODING?.6+.48*Math.sin(box.ticks*Math.PI/20):1.31;
                props.put(c,"scan",Blocks.SEA_LANTERN,base.add(0,height,0),1.1,.09,.59);
            }
            if(slot.equals("C") && (box.state==LATCHED || won)) {
                for(int i=-1;i<=1;i+=2)props.put(c,"lock"+i,Blocks.IRON_BLOCK,
                        base.add(i*.43,.36,0),.13,.69,.65);
            }
        }
    }
}
