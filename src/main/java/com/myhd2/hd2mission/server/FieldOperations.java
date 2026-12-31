package com.myhd2.hd2mission.server;

import com.myhd2.hd2core.mission.MissionWorldLayout;
import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.core.MissionLifeState;
import com.myhd2.hd2objectives.server.FieldProgram;
import com.myhd2.hd2objectives.server.ObjectiveDirectors;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import java.util.*;
import java.util.function.Function;
import java.util.function.Supplier;

/** One program per registered layout. Task code sees a short-lived view, never a
 * durable level reference. Main and side tasks cannot finish each other's slots. */
final class FieldOperations implements FieldProgram {
    private static final class Site {
        boolean visible,done;
        int generation,percent;
        String key="",hint="等待设备连接";
        final FieldAccess.Task task;
        Site(FieldAccess.Task task,boolean visible){this.task=task;this.visible=visible;}
    }
    private final UUID mission;
    private final String template;
    private final FieldAccess.Task main;
    private final Map<String,Site> sites=new LinkedHashMap<>();
    private final Map<String,BlockPos> pins=new LinkedHashMap<>();
    private final Map<UUID,Long> sequences=new HashMap<>();
    private final Map<UUID,Long> throttle=new HashMap<>();
    private final Set<String> waves=new HashSet<>();
    private final Deque<Wave> waiting=new ArrayDeque<>();
    private record Wave(String slot,String key,BlockPos pos,long expires) {}
    private long nextWave;
    private final FieldOrders orders=new FieldOrders();
    private UUID attempt;
    private boolean victory,closed,bad;
    private int revision;

    static void connect(Function<String,FieldAccess.Task> mains,Supplier<FieldAccess.Task> escort,
                        Function<String,FieldAccess.Task> sides) {
        FieldProgram.install(layout->new FieldOperations(layout,
                "M04".equals(layout.operation().template())?escort.get():mains.apply(layout.operation().template()),sides));
        FieldOrders.connect();
    }

    private FieldOperations(MissionWorldLayout layout,FieldAccess.Task main,Function<String,FieldAccess.Task> sides) {
        mission=layout.missionId();
        template=layout.operation().template();
        this.main=Objects.requireNonNull(main);
        var initial=switch(template){
            case "M02","M03","M08","M10" -> Set.of("A","B");
            case "M07" -> Set.of("A","B","C");
            case "M04","M05","M06","M09" -> Set.of("A");
            default -> throw new IllegalArgumentException("Unknown field mission");
        };
        for(var node:layout.objectives()) {
            String slot=node.slotId();
            boolean primary="primary".equals(node.category());
            var task=primary?main:Objects.requireNonNull(sides.apply(slot));
            if(primary!=slot.matches("[A-D]") || sites.putIfAbsent(slot,new Site(task,initial.contains(slot)))!=null)
                throw new IllegalArgumentException("Unexpected field site "+slot);
        }
        if(!sites.keySet().containsAll(initial))throw new IllegalArgumentException("Missing first site");
    }

    private Site site(String slot){return Objects.requireNonNull(sites.get(slot),slot);}
    public boolean visible(String slot){return !closed && sites.containsKey(slot) && site(slot).visible;}
    public int progress(String slot){return site(slot).percent;}
    public int generation(String slot){return site(slot).generation;}
    public int revision(){return revision+orders.revision();}
    public String hint(String slot,UUID player) {
        Site s=site(slot);
        if(bad)return "任务设备离线";
        return s.done?"已确认":orders.hint(slot,player,s.hint);
    }
    public boolean complete(){return !closed && !bad && victory;}
    public Map<String,BlockPos> pins(){return Collections.unmodifiableMap(pins);}
    FieldOrders orders(){return orders;}
    UUID attempt(){return attempt;}
    static FieldOperations lookup(ServerLevel l){
        var d=l==null?null:ObjectiveDirectors.peek(l);
        if(d==null || d.isClosed() || !(d.field() instanceof FieldOperations f) || !f.running(l))return null;
        return f;
    }
    private boolean running(ServerLevel level){
        if(closed || bad || level==null || ExtractionServer.result(level)!=null)return false;
        var runtime=MissionLifeServer.peek(level);
        var active=FieldMedic.attempt(level);
        if(runtime==null || active==null || runtime.missionLifeState()==MissionLifeState.CLEANUP
                || runtime.missionLifeState()==MissionLifeState.WIPE_CONFIRMED)return false;
        if(attempt==null)attempt=active;
        return attempt.equals(active);
    }

    public void tick(ServerLevel l) {
        if(!running(l)) {
            if(attempt!=null && !closed)orders.close(l);
            return;
        }
        var layout=MissionWorldLayout.get(l);
        if(layout==null || !mission.equals(layout.missionId()))return;
        var members=l.players().stream().filter(p->EchoDelivery.member(l,p)).limit(4).toList();
        var now=MissionLifeServer.now(l.getServer());
        var ctx=new Access(l,layout,members,now,main);
        try {
            for(var entry:sites.entrySet()) {
                var s=entry.getValue();
                if(!s.visible && s.task!=main && members.stream().anyMatch(p->ctx.near(p,entry.getKey(),44))) {
                    s.visible=true;s.generation++;revision++;
                }
            }
            orders.tick(ctx);
            main.tick(ctx);
            for(var s:sites.values())if(s.task!=main && s.visible)
                s.task.tick(new Access(l,layout,members,now,s.task));
            if(now>=nextWave && !waiting.isEmpty()) {
                var wave=waiting.removeFirst();
                var pos=wave.pos==null?ctx.at(wave.slot):wave.pos;
                if(now<=wave.expires && !members.isEmpty() && l.hasChunkAt(pos)){
                    var d=ObjectiveDirectors.peek(l);
                    if(d!=null)d.fieldWave(wave.slot,wave.key,wave.pos);
                    nextWave=now+30;
                } else if(now<=wave.expires)waiting.addLast(wave);
            }
        } catch(RuntimeException failure){
            bad=true;revision++;
            HD2Mission.logger().error("mission={} attempt={} field tick failed",mission,attempt,failure);
        }
    }
    public boolean use(ServerPlayer p,String slot,long sequence,int generation) {
        var l=p.serverLevel();
        if(!running(l) || !visible(slot) || !EchoDelivery.member(l,p) || !FieldMedic.canInteract(p))return false;
        Site s=site(slot);
        if(s.done || sequence<=0 || s.generation!=generation)return false;
        var id=p.getUUID();
        var now=MissionLifeServer.now(l.getServer());
        if(sequences.size()>=4 && !sequences.containsKey(id) || sequence<=sequences.getOrDefault(id,0L)
                || now<throttle.getOrDefault(id,0L))return false;
        var layout=MissionWorldLayout.get(l);
        if(layout==null || !mission.equals(layout.missionId()))return false;
        var ctx=new Access(l,layout,l.players().stream().filter(a->EchoDelivery.member(l,a)).limit(4).toList(),now,s.task);
        if(!ctx.near(p,slot,24) || !l.hasChunkAt(ctx.at(slot)))return false;
        sequences.put(id,sequence);
        throttle.put(id,now+3);
        if(orders.recover(ctx,p,slot))return true;
        boolean accepted=s.task.use(ctx,p,slot);
        if(accepted)HD2Mission.logger().info("mission={} attempt={} actor={} site={} action={} step={} revision={}",
                mission,attempt,id,slot,sequence,s.key,revision);
        return accepted;
    }
    public void close(ServerLevel l) {
        if(closed)return;
        closed=true;
        var layout=l==null?null:MissionWorldLayout.get(l);
        if(layout!=null && layout.missionId().equals(mission) && attempt!=null) {
            Set<FieldAccess.Task> tasks=Collections.newSetFromMap(new IdentityHashMap<>());
            for(var s:sites.values())if(tasks.add(s.task)){
                try {s.task.close(new Access(l,layout,List.of(),MissionLifeServer.now(l.getServer()),s.task));}
                catch(RuntimeException failure){HD2Mission.logger().warn("task cleanup failed",failure);}
            }
        }
        orders.close(l);
        sites.clear();pins.clear();waiting.clear();waves.clear();sequences.clear();throttle.clear();
    }

    private final class Access implements FieldAccess {
        private final ServerLevel level;
        private final MissionWorldLayout layout;
        private final List<ServerPlayer> members;
        private final long now;
        private final Task actor;
        Access(ServerLevel level,MissionWorldLayout layout,List<ServerPlayer> members,long now,Task actor){
            this.level=level;this.layout=layout;this.members=members;this.now=now;this.actor=actor;
        }
        public ServerLevel level(){return level;}
        public MissionWorldLayout layout(){return layout;}
        public String template(){return template;}
        public long seed(){return layout.layoutSeed();}
        public long now(){return now;}
        public UUID attempt(){return attempt;}
        public List<ServerPlayer> members(){return members;}
        private MissionWorldLayout.Objective point(String slot){
            for(var node:layout.objectives())if(slot.equals(node.slotId()))return node;
            throw new IllegalArgumentException("unknown site "+slot);
        }
        private Site owned(String slot){
            Site s=site(slot);
            if(s.task!=actor)throw new IllegalArgumentException("wrong site owner "+slot);
            return s;
        }
        public BlockPos at(String slot){return point(slot).anchor();}
        public String facing(String slot){return point(slot).facing();}
        public boolean has(String slot){return sites.containsKey(slot);}
        public boolean done(String slot){return site(slot).done;}
        public boolean visible(String slot){return FieldOperations.this.visible(slot);}
        public void reveal(String slot){
            var s=owned(slot);
            if(!s.visible){s.visible=true;s.generation++;revision++;}
        }
        public void stage(String slot,String key,String hint){
            var s=owned(slot);
            if(s.done)return;
            if(key==null || key.length()>96 || hint==null || hint.length()>128)throw new IllegalArgumentException("step");
            if(!s.key.equals(key)){s.key=key;s.generation++;revision++;}
            if(!s.hint.equals(hint)){s.hint=hint;revision++;}
        }
        public void progress(String slot,int percent){
            var s=owned(slot);
            if(!s.done)s.percent=Math.clamp(percent,0,99);
        }
        public boolean finish(String slot){
            var s=owned(slot);
            if(s.done)return false;
            s.done=true;s.visible=true;s.percent=100;s.generation++;revision++;
            return true;
        }
        public void victory(){
            if(actor!=main || sites.values().stream().noneMatch(s->s.task==main && s.done))
                throw new IllegalStateException("unearned victory");
            if(!victory){victory=true;revision++;}
        }
        public void wave(String slot,String key){waveAt(slot,key,null);}
        public void closeLane(BlockPos point) {
            if(point!=null)waiting.removeIf(w->site(w.slot()).task==actor && point.equals(w.pos()));
        }
        public void waveAt(String slot,String key,BlockPos point){
            owned(slot);
            if(key==null || key.isBlank() || key.length()>80 || waves.size()>=32
                    || point!=null && !layout.contains(point.getX()+.5,point.getZ()+.5))return;
            if(waves.add(slot+"/"+key))waiting.addLast(new Wave(slot,key,point==null?null:point.immutable(),now+400));
        }
        public void requestUpload(String slot,int radius,int ticks){
            owned(slot);orders.upload(this,slot,radius,ticks);
        }
        public boolean uploaded(String slot){return orders.uploaded(slot);}
        public void requestModule(String slot,String module){owned(slot);orders.module(this,slot,module);}
        public boolean deployed(String slot){return orders.deployed(slot);}
        public UUID holder(String slot){return orders.holder(slot);}
        public boolean consume(String slot,UUID player){owned(slot);return orders.consume(slot,player);}
        public void pinpoint(String slot,BlockPos point){
            owned(slot);
            if(point==null){pins.remove(slot);return;}
            if(!visible(slot) || !layout.contains(point.getX()+.5,point.getZ()+.5))return;
            if(pins.size()>=8-sites.size() && !pins.containsKey(slot)) {
                if(actor!=main)return;
                String optional=pins.keySet().stream().filter(k->site(k).task!=main).findFirst().orElse(null);
                if(optional==null)return;
                pins.remove(optional);
            }
            pins.put(slot,point.immutable());
        }
    }
}
