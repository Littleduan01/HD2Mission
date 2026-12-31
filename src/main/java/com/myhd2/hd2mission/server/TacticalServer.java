package com.myhd2.hd2mission.server;

import com.myhd2.hd2core.mission.MissionWorldLayout;
import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.field.TacticalMap.*;
import com.myhd2.hd2mission.network.TacticalPayload;
import com.myhd2.hd2objectives.server.ObjectiveDirectors;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.*;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import java.util.*;
import static com.myhd2.hd2mission.field.TacticalMap.*;

@EventBusSubscriber(modid=HD2Mission.MOD_ID)
public final class TacticalServer {
    private TacticalServer(){}
    private static final Map<ResourceKey<Level>,Team> teams=new HashMap<>();
    private static final class Team {
        final UUID attempt;
        final Pins pins=new Pins();
        final Map<UUID,View> previous=new HashMap<>();
        long revision;
        final Roster roster;
        Team(UUID attempt,ServerLevel level,MissionWorldLayout layout){
            this.attempt=attempt;
            roster=new Roster(layout.owner(),layout.missionId(),
                    StarDeckBridge.value(level,StarDeckBridge.Field.MANIFEST),attempt);
        }
    }
    public static String badgeTag(ServerLevel level,UUID playerId){
        var team=teams.get(level.dimension());
        if(team==null || playerId==null)return null;
        var badge=team.roster.assign(playerId);
        return badge==null?null:badge.tag();
    }
    public static void pin(ServerPlayer p,TacticalPayload input){
        var team=teams.get(p.level().dimension());
        if(team==null || !team.attempt.equals(input.attempt()) ||
                !team.attempt.equals(FieldMedic.attempt(p.serverLevel())) ||
                input.life()!=FieldMedic.life(p) || !FieldMedic.canInteract(p))return;
        team.pins.submit(p.getUUID(),input.session(),input.sequence(),MissionLifeServer.now(p.getServer()),
                input.x(),input.z(),input.erase());
    }
    @SubscribeEvent public static void tick(LevelTickEvent.Post e){
        if(!(e.getLevel() instanceof ServerLevel level) || !MissionLifeServer.isMissionWorld(level))return;
        long now=MissionLifeServer.now(level.getServer());
        if(now%5!=0)return;
        var runtime=MissionLifeServer.peek(level);
        var layout=MissionWorldLayout.get(level);
        var attempt=FieldMedic.attempt(level);
        var key=level.dimension();
        if(runtime==null || layout==null || attempt==null || ExtractionServer.result(level)!=null){
            teams.remove(key);return;
        }
        var team=teams.compute(key,(k,v)->v!=null && v.attempt.equals(attempt)?v:new Team(attempt,level,layout));
        Map<UUID,ServerPlayer> active=new LinkedHashMap<>();
        for(var p:level.players()){
            if(active.size()==MEMBERS)break;
            var id=p.getUUID();
            var life=runtime.playerLifeState(id);
            if(life!=null && (life.countsLiving() || life.waitingForReinforcement())
                    && MissionLifeServer.belongsToMission(id,key) && FieldMedic.life(p)>0
                    && p.connection!=null && p.connection.isAcceptingMessages() && team.roster.assign(id)!=null)active.put(id,p);
        }
        team.pins.retain(active.keySet());
        team.previous.keySet().retainAll(active.keySet());
        if(active.isEmpty())return;
        List<Peer> peers=new ArrayList<>();
        active.forEach((id,p)->{
            var name=p.getGameProfile().getName();
            peers.add(new Peer(id,name.substring(0,Math.min(32,name.length())),team.roster.assign(id),p.getBlockX(),p.getBlockZ(),
                    Math.clamp((int)(100d*p.getHealth()/Math.max(.001f,p.getMaxHealth())),0,100),
                    runtime.playerLifeState(id).waitingForReinforcement(),team.pins.get(id)));
        });
        peers.sort(Comparator.comparingInt(peer->peer.badge().slot()));
        active.forEach((id,p)->{
            List<Site> sites=new ArrayList<>();
            var evac=layout.extractionSite();
            sites.add(new Site(evac.x(),evac.z(),Kind.EVAC,false,0,0,0,false));
            if(ModList.get().isLoaded("hd2objectives"))Installed.collect(p,layout,sites);
            int remaining=runtime.reinforcementRemaining();
            var view=new View(remaining,rechargeSeconds(remaining,runtime.supplyReplenishRemainingTicks(now)),
                    sites,peers,EquipmentPodPayload.markers(level));
            // A sparse baseline repairs dimension transfer races without broadcasting unchanged ticks.
            if(!view.equals(team.previous.put(id,view)) || now%100==0)
                PacketDistributor.sendToPlayer(p,new TacticalPayload.Snapshot(attempt,team.pins.session(id),++team.revision,view));
        });
    }
    private static final class Installed {
        static void collect(ServerPlayer p,MissionWorldLayout layout,List<Site> out){
            var d=ObjectiveDirectors.peek(p.serverLevel());
            if(d==null || d.isClosed())return;
            var entries=d.snapshotFor(p.getUUID()).entries();
            for(var node:layout.objectives()){
                int x=node.anchor().getX(),z=node.anchor().getZ();
                var entry=entries.stream().filter(a->a.anchorX()==x && a.anchorZ()==z &&
                        a.definitionId().equals(node.definitionId())).findFirst().orElse(null);
                if(layout.operation()!=null) {
                    boolean primary="primary".equals(node.category());
                    if(entry==null) {
                        if(!primary)out.add(new Site(x,z,Kind.AREA,false,0,0,0,false));
                        continue;
                    }
                    if(d.field()!=null) {
                        int id=primary?Integer.parseInt(layout.operation().template().substring(1)):
                                100+Integer.parseInt(node.slotId().substring(1));
                        int point=primary?node.slotId().charAt(0)-'A'+1:0;
                        var field=d.field() instanceof FieldOperations f?f:null;
                        UUID holder=field==null?null:field.orders().holder(node.slotId());
                        Rig rig=holder!=null?Rig.CARRY:field!=null && field.orders().dropped(node.slotId())?Rig.DROPPED:Rig.READY;
                        out.add(new Site(x,z,Kind.FIELD,primary,entry.percent(),point,0,entry.isFinished(),
                                new Device(node.anchor().getY(),"north".equals(node.facing()),rig,holder,id)));
                        continue;
                    }
                    if(d.echo()==null)continue;
                    var kind=switch(node.slotId()){
                        case "A" -> Kind.STATION_A;
                        case "B" -> Kind.STATION_B;
                        case "C" -> Kind.STATION_C;
                        case "D" -> d.echo().interferenceRadius()==44?Kind.ECHO:Kind.ECHO_CLEAR;
                        case "S01" -> Kind.RECEIVER;
                        case "S02" -> Kind.CRANE;
                        default -> throw new IllegalArgumentException("unknown objective");
                    };
                    var echo=d.echo();
                    var pose=switch(node.slotId()){
                        case "D" -> switch(echo.device()){
                            case DROPPED -> Rig.DROPPED;
                            case CARRIED -> Rig.CARRY;
                            case SAMPLING, UPLOAD -> Rig.SAMPLE;
                            case READY, DONE -> Rig.RECORD;
                            default -> Rig.READY;
                        };
                        case "S01" -> switch(echo.radar()){
                            case RAISE -> Rig.FOLDED;
                            case FIRST, SECOND -> Rig.CALIBRATE;
                            case SECTOR -> Rig.SEARCH;
                            default -> Rig.DEPLOYED;
                        };
                        case "S02" -> switch(echo.cargo()){
                            case FIND -> Rig.BOX;
                            case CARRY -> Rig.CARRY;
                            case HOOKED -> Rig.HOOK;
                            case MOVING -> Rig.LIFT;
                            case DONE -> Rig.DELIVERED;
                        };
                        default -> entry.isFinished()?Rig.DEPLOYED:Rig.FOLDED;
                    };
                    var actor=kind==Kind.CRANE?echo.boxCarrier():node.slotId().equals("D")?echo.carrier():null;
                    int value=kind==Kind.CRANE?echo.lift():kind==Kind.RECEIVER?echo.targetYaw():0;
                    out.add(new Site(x,z,kind,primary,entry.percent(),0,0,entry.isFinished(),
                            new Device(node.anchor().getY(),"north".equals(node.facing()),pose,actor,value)));
                    continue;
                }
                out.add(reveal(x,z,node.definitionId().equals("hd2objectives:radar_station"),
                        node.category().equals("primary"),entry!=null,entry==null?0:entry.percent(),
                        entry==null?0:entry.stepIndex()+1,entry==null?0:entry.stepCount(),
                        entry!=null && entry.state()==com.myhd2.hd2objectives.core.ObjectiveState.COMPLETED));
            }
            if(d.field()!=null) {
                for(var pin:d.field().pins().values())if(out.size()<SITES)
                    out.add(new Site(pin.getX(),pin.getZ(),Kind.POI,false,0,0,0,false));
            }
            if(d.echo()!=null) {
                for(var poi:layout.landmarks()) {
                    int x=poi.anchor().getX(),z=poi.anchor().getZ();
                    if(out.size()<SITES && d.echo().visiblePoi(x,z))out.add(new Site(x,z,Kind.POI,false,0,0,0,false));
                }
                // Active terminals take precedence over completed stations on small screens.
                out.sort(Comparator.comparing(Site::done).thenComparingInt(s->s.kind()==Kind.ECHO
                        || s.kind()==Kind.ECHO_CLEAR?0:1));
            }
        }
    }
    private static void leave(ResourceKey<Level> level,UUID id){
        var team=teams.get(level);
        if(team!=null){team.previous.remove(id);team.pins.retain(team.previous.keySet());}
    }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent e){
        if(e.getEntity() instanceof ServerPlayer p)leave(p.level().dimension(),p.getUUID());
    }
    @SubscribeEvent public static void change(PlayerEvent.PlayerChangedDimensionEvent e){
        if(e.getEntity() instanceof ServerPlayer p)leave(e.getFrom(),p.getUUID());
    }
    @SubscribeEvent public static void unload(LevelEvent.Unload e){
        if(e.getLevel() instanceof ServerLevel l)teams.remove(l.dimension());
    }
    @SubscribeEvent public static void stop(ServerStoppingEvent e){teams.clear();}
}
