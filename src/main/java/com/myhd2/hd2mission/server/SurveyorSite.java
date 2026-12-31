package com.myhd2.hd2mission.server;

import com.myhd2.hd2mission.HD2Mission;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.entity.npc.VillagerType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

/** M03. Two non-trading surveyors use vanilla ground navigation along protected roads.
 * Recovery is backward only. A visit to C by a player alone never registers a rescue. */
final class SurveyorSite extends MainSite {
    private static final class Surveyor extends Villager {
        Surveyor(ServerLevel level,UUID id,String slot) {
            super(EntityType.VILLAGER,level,slot.equals("A")?VillagerType.PLAINS:VillagerType.SNOW);
            setUUID(id);
            addTag("hd2_surveyor_"+slot);
            setVillagerData(getVillagerData().setProfession(VillagerProfession.CARTOGRAPHER));
            setCustomName(Component.literal("勘探员 "+slot));
            setCustomNameVisible(true);
            setInvulnerable(true);
            setCanPickUpLoot(false);
            setPersistenceRequired();
            setSilent(true);
            setNoAi(true);
            var range=getAttribute(Attributes.FOLLOW_RANGE);
            if(range!=null)range.setBaseValue(8);
        }
        // Navigation and move control still tick. Remove village schedules, trades and workstation searches.
        @Override protected void customServerAiStep(){}
        @Override public InteractionResult mobInteract(Player p,InteractionHand hand){return InteractionResult.PASS;}
        @Override public boolean canBeLeashed(){return false;}
        @Override public boolean isPushable(){return false;}
        @Override public boolean shouldBeSaved(){return false;}
        void pause() {
            if(!isNoAi()){
                getNavigation().stop();
                setNoAi(true);
                setDeltaMovement(0,getDeltaMovement().y,0);
            }
        }
    }
    private static final class Team {
        final String slot;
        final UUID id;
        final SurveyPath path;
        boolean awake;
        SurveyPath.Wake pending;
        Team(FieldAccess c,String slot){
            this.slot=slot;
            id=UUID.nameUUIDFromBytes((c.attempt()+"/surveyor/"+slot).getBytes(StandardCharsets.UTF_8));
            path=new SurveyPath(c.layout().operation().route(slot).stream()
                    .map(p->new SurveyPath.Foot(p.x(),p.y(),p.z())).toList());
        }
        Surveyor entity(ServerLevel level) {
            return level.getEntity(id) instanceof Surveyor s && s.isAlive()?s:null;
        }
    }
    private final List<Team> teams;
    SurveyorSite(FieldAccess c){
        super(c);
        teams=List.of(new Team(c,"A"),new Team(c,"B"));
        show(c,"B");
    }
    private static BlockPos block(SurveyPath.Foot p){return new BlockPos(p.x(),p.y(),p.z());}
    private static boolean safe(ServerLevel level,BlockPos pos) {
        return MainEquipment.loaded(level,pos) && level.getBlockState(pos).isAir()
                && level.getBlockState(pos.above()).isAir()
                && level.getBlockState(pos.below()).isFaceSturdy(level,pos.below(),Direction.UP);
    }
    private static BlockPos walkable(ServerLevel level,SurveyPath.Foot p){
        var base=block(p);
        if(safe(level,base))return base;
        for(var side:Direction.Plane.HORIZONTAL){
            var candidate=base.relative(side);
            if(safe(level,candidate))return candidate;
        }
        return null;
    }
    private static boolean nearGuide(FieldAccess c,Vec3 foot) {
        for(var p:c.members())if(p.distanceToSqr(foot)<=144 && Math.abs(p.getY()-foot.y)<4)return true;
        return false;
    }
    private static boolean canSearch(ServerLevel level,BlockPos pos) {
        // Vanilla creates a PathNavigationRegion with radius FOLLOW_RANGE + 8 blocks.
        var chunks=level.getChunkSource();
        for(int x=(pos.getX()-18)>>4;x<=(pos.getX()+18)>>4;x++)
            for(int z=(pos.getZ()-18)>>4;z<=(pos.getZ()+18)>>4;z++)
                if(chunks.getChunkNow(x,z)==null)return false;
        return true;
    }
    private static boolean spawn(ServerLevel level,Team team,BlockPos at) {
        if(level.getEntity(team.id)!=null)return false;
        var npc=new Surveyor(level,team.id,team.slot);
        npc.moveTo(at.getX()+.5,at.getY(),at.getZ()+.5,0,0);
        return level.addFreshEntity(npc);
    }
    /** First spawn is exact. The nearby fallback search is reserved for a previously awakened NPC. */
    private boolean wake(FieldAccess c,Team team,ServerPlayer p) {
        BlockPos at=block(team.path.current());
        if(!safe(c.level(),at)) {
            HD2Mission.logger().info("attempt={} site={} blocked bunk={}",c.attempt(),team.slot,at);
            return tell(c,p,"东侧床位受阻，请先清理再唤醒");
        }
        if(!spawn(c.level(),team,at)) {
            HD2Mission.logger().warn("attempt={} site={} spawn refused at={}",c.attempt(),team.slot,at);
            return tell(c,p,"勘探员未能离开床位，请重新唤醒");
        }
        team.awake=true;
        show(c,"C");
        c.wave(team.slot,"camp");
        flash(c,Vec3.atCenterOf(at),true);
        c.message(p,"沿东侧白标向北护送，离开 12 米后勘探员会停步");
        HD2Mission.logger().info("attempt={} site={} surveyor={} awake at={}",
                c.attempt(),team.slot,team.id,at);
        return true;
    }
    private void pending(FieldAccess c,Team team) {
        var request=team.pending;
        var actor=c.members().stream().filter(q->request.actor().equals(q.getUUID())).findFirst().orElse(null);
        BlockPos at=block(team.path.current());
        var decision=request.poll(actor==null?null:actor.getUUID(),
                actor!=null && sameDeck(actor,c.at(team.slot),3.8),MainEquipment.loaded(c.level(),at),c.now());
        if(decision==SurveyPath.Wake.Result.WAIT)return;
        // Consume before checking the actual cells. A physical obstruction always needs a new input.
        team.pending=null;
        if(decision==SurveyPath.Wake.Result.SPAWN && actor!=null && FieldMedic.canInteract(actor)
                && sight(c,actor,c.at(team.slot),3.8)) {
            wake(c,team,actor);
        } else {
            if(actor!=null)c.message(actor,decision==SurveyPath.Wake.Result.TIMEOUT
                    ?"床位加载超时，请重新交互":"已离开操作位置，请重新交互");
            HD2Mission.logger().info("attempt={} site={} pending cleared reason={}",
                    c.attempt(),team.slot,decision==SurveyPath.Wake.Result.SPAWN?"interaction":decision);
        }
        describe(c);
    }
    private boolean restore(FieldAccess c,Team team,Surveyor current) {
        // If that point has also been obstructed, search only the three preceding checkpoints.
        int back=0;
        BlockPos safe=null;
        for(;back<=team.path.fallbackCount();back++) {
            var candidate=walkable(c.level(),team.path.fallback(back));
            if(candidate!=null && nearGuide(c,Vec3.atBottomCenterOf(candidate))) {
                safe=candidate;
                break;
            }
        }
        if(safe==null)return false;
        if(current==null){
            if(!spawn(c.level(),team,safe))return false;
        } else {
            current.pause();
            current.stopRiding();
            current.teleportTo(safe.getX()+.5,safe.getY(),safe.getZ()+.5);
        }
        team.path.resume(back);
        c.progress(team.slot,team.path.percent());
        flash(c,Vec3.atCenterOf(safe),true);
        return true;
    }
    @Override boolean interact(FieldAccess c,ServerPlayer p,String slot){
        if(!panel(c,p,slot))return false;
        if(slot.equals("C")){
            if(!teams.stream().allMatch(t->t.path.done()))return tell(c,p,"还有勘探员未实际到站");
            win(c,3);
            return true;
        }
        var team=teams.get(IDS.indexOf(slot));
        if(team.awake) {
            var here=team.path.current();
            return tell(c,p,"在检查点 "+here.x()+" / "+here.z()+" 附近接应");
        }
        if(team.pending!=null)return tell(c,p,"正在等待东侧床位加载，请留在终端旁");
        var at=block(team.path.current());
        if(MainEquipment.loaded(c.level(),at))return wake(c,team,p);
        team.pending=SurveyPath.Wake.start(p.getUUID(),c.now());
        HD2Mission.logger().info("attempt={} site={} waiting for bunk={} until={}",
                c.attempt(),slot,at,team.pending.expires());
        c.message(p,"东侧床位正在加载，请留在终端旁");
        return true;
    }
    private void guide(FieldAccess c,Team team) {
        var npc=team.entity(c.level());
        var path=team.path;
        if(npc==null) {
            path.waitHere();
            c.pinpoint(team.slot,block(path.current()));
            restore(c,team,null);
            return;
        }
        var checkpoint=Vec3.atBottomCenterOf(block(path.current()));
        if(npc.isPassenger() || Math.abs(npc.getY()-checkpoint.y)>3 || npc.distanceToSqr(checkpoint)>144) {
            // A knockback, hole or vehicle may separate the agent from its guide vertically.
            // Waiting for a guide at the invalid position would permanently strand the surveyor.
            npc.pause();
            path.waitHere();
            c.pinpoint(team.slot,block(path.current()));
            restore(c,team,npc);
            return;
        }
        boolean close=nearGuide(c,npc.position());
        path.observe(npc.getX(),npc.getY(),npc.getZ(),npc.onGround(),close);
        if(path.done()) {
            npc.pause();
            npc.setCustomName(Component.literal("勘探员 "+team.slot+" · 已登记"));
            c.clearPin(team.slot);
            c.finish(team.slot);
            flash(c,npc.position().add(0,1.6,0),true);
            return;
        }
        c.progress(team.slot,path.percent());
        if(!close) {
            npc.pause();
            c.pinpoint(team.slot,npc.blockPosition());
            return;
        }
        if(path.stuck()) {
            npc.pause();
            c.pinpoint(team.slot,block(path.current()));
            restore(c,team,npc);
            return;
        }
        var next=walkable(c.level(),path.next());
        if(next==null || !canSearch(c.level(),npc.blockPosition())){
            npc.pause();
            return;
        }
        c.pinpoint(team.slot,next);
        npc.setNoAi(false);
        var nav=npc.getNavigation();
        if(nav.isDone() || !next.equals(nav.getTargetPos())) {
            var plan=nav.createPath(next,0);
            if(plan!=null && plan.canReach())nav.moveTo(plan,.92);
        }
    }
    @Override void advance(FieldAccess c) {
        for(var team:teams)if(team.pending!=null)pending(c,team);
        if(c.now()%5!=0)return;
        for(var team:teams)if(team.awake && !team.path.done())guide(c,team);
        describe(c);
    }
    @Override void describe(FieldAccess c){
        int delivered=0;
        for(var team:teams) {
            if(team.path.done()){delivered++;continue;}
            if(team.pending!=null)hint(c,team.slot,"loading","床位加载中，请留在终端旁");
            else if(!team.awake)hint(c,team.slot,"wake","{key} 唤醒营地勘探员");
            else {
                var here=team.path.current();
                hint(c,team.slot,"guide",team.path.walking()?"护送至 C · 保持 12 米内"
                        :"等待接应 · "+here.x()+" / "+here.z());
            }
        }
        hint(c,"C","rally"+delivered,delivered==2?"{key} 登记两名勘探员":"勘探员到站 "+delivered+"/2");
        if(c.visible("C") && !won)c.progress("C",delivered*45);
    }
    @Override void paint(FieldAccess c) {
        for(var team:teams) {
            if(!team.awake && props.seen(c,team.slot)){
                var foot=origin(c,team.slot).add(4,0,0);
                props.put(c,"bunk"+team.slot,Blocks.GREEN_TERRACOTTA,foot.add(0,.34,0),1.2,.68,2.2);
                props.lamp(c,"bunkLamp"+team.slot,foot.add(0,.8,0),false);
            } else if(team.awake && !team.path.done()){
                var pos=Vec3.atBottomCenterOf(block(team.path.next()));
                props.put(c,"guide"+team.slot,Blocks.SEA_LANTERN,pos.add(0,.055,0),.69,.11,.69);
            }
        }
        if(props.seen(c,"C"))for(int i=0;i<2;i++)
            props.lamp(c,"checkin"+i,origin(c,"C").add(i==0?-1.5:1.5,1.3,0),teams.get(i).path.done());
    }
    @Override void release(FieldAccess c) {
        for(var team:teams){
            team.pending=null;
            if(team.awake && c.level().getEntity(team.id) instanceof Surveyor npc)npc.discard();
            c.clearPin(team.slot);
        }
    }
}
