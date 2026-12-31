package com.myhd2.hd2mission.server;

import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.armory.*;
import com.myhd2.hd2mission.network.ArmoryPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.*;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import java.util.*;

@EventBusSubscriber(modid=HD2Mission.MOD_ID)
public final class ArmoryServer {
    private ArmoryServer(){}
    private static final Map<UUID,Session> sessions=new HashMap<>();
    private static final ResourceLocation SUIT=ResourceLocation.fromNamespaceAndPath("hd2mission","suit");
    private static final ResourceLocation FATIGUE=ResourceLocation.fromNamespaceAndPath("hd2mission","winded");
    private static final class Session {
        Endurance endurance=new Endurance();
        int previous=-1;
        Outfit last, requested;
        boolean deck;
        int instance,nextInput, entity=-1, retry;
        String world="";
        UUID terminal;
    }
    private static boolean deck(ServerPlayer p) {
        return p.serverLevel().dimension().location().getPath().startsWith("hd2deck_r31_");
    }
    static boolean ready(ServerPlayer p) {
        var s=sessions.get(p.getUUID());
        // Compare the decoded outfit, not its text: a stored v1 row still equals its v2 reading.
        return s!=null && s.deck && s.last!=null && s.requested==null
            && s.last.equals(Outfit.read(StarDeckBridge.profile(p,"armory",null)))
            && StarDeckBridge.profile(p,"armory_save",null)==null;
    }
    static Outfit outfit(ServerPlayer p) {
        var s=sessions.get(p.getUUID());
        return s!=null && s.deck?s.last:null;
    }
    private static ArmoryPayload.State state(ServerPlayer p,Session s,boolean open,String message) {
        return new ArmoryPayload.State(p.getUUID(),s.last==null?"":s.last.encode(),s.deck,open,
                open?LaunchEquipment.choices():List.of(),message);
    }
    private static void reply(ServerPlayer p,Session s,boolean open,String message) {
        PacketDistributor.sendToPlayer(p,state(p,s,open,message));
    }
    public static void input(ServerPlayer p,ArmoryPayload msg) {
        var s=sessions.get(p.getUUID());
        if(s==null || p.getServer().getPlayerList().getPlayer(p.getUUID())!=p) return;
        if(p.tickCount<s.nextInput){reply(p,s,false,"请稍候再试");return;}
        s.nextInput=p.tickCount+2;
        var visit=deck(p)?StarDeckBridge.read(p):null;
        if(visit==null || !ready(p) || !p.isAlive() || p.isSpectator() || p.isPassenger()
                || p.containerMenu!=p.inventoryMenu) {
            reply(p,s,false,"装备尚未就绪，请稍后重试");return;
        }
        var eye=p.getEyePosition();var dir=p.getLookAngle();
        if(msg.desired().isEmpty()) {
            if(LaunchServer.busy(p.getUUID()) || ArmoryStations.target(eye.x,eye.y,eye.z,dir.x,dir.y,dir.z)<0) return;
            s.terminal=visit.id();
            reply(p,s,true,"");return;
        }
        boolean seat=LaunchServer.canEquip(p,visit) && !LaunchServer.PARTY.waiting(p.getUUID());
        boolean station=!LaunchServer.busy(p.getUUID()) && visit.id().equals(s.terminal)
            && ArmoryStations.near(eye.x,eye.y,eye.z);
        var next=Outfit.read(msg.desired());
        if((!station && !seat) || next==null || !s.last.equals(Outfit.read(msg.previous()))
                || !next.available(LaunchEquipment.choices())) {
            reply(p,s,false,"位置或装备已改变，请重新选择");return;
        }
        if(next.equals(s.last)){reply(p,s,false,"装备已同步");return;}
        if(next.encode().equals(StarDeckBridge.profile(p,"armory_save",next.encode()))) s.requested=next;
        else reply(p,s,false,"保存失败，请重新打开军械库");
    }
    private static void modifier(AttributeInstance a,double value,AttributeModifier.Operation op) {
        if(a==null)return;
        a.removeModifier(SUIT);
        if(value!=0) a.addTransientModifier(new AttributeModifier(SUIT,value,op));
    }
    private static void apply(ServerPlayer p,Outfit o) {
        modifier(p.getAttribute(Attributes.ARMOR),o.scout()?8:12,AttributeModifier.Operation.ADD_VALUE);
        modifier(p.getAttribute(Attributes.MOVEMENT_SPEED),o.scout()?.1:0,AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);
        modifier(p.getAttribute(Attributes.ARMOR_TOUGHNESS),o.scout()?0:2,AttributeModifier.Operation.ADD_VALUE);
    }
    private static void endurance(ServerPlayer p,Session s,boolean fresh) {
        var speed=p.getAttribute(Attributes.MOVEMENT_SPEED);
        if(speed==null)return;
        boolean running=!s.deck && s.last!=null && !p.isCreative() && !p.isSpectator()
            && !p.getAbilities().flying && !p.isPassenger() && p.isSprinting()
            && !p.horizontalCollision;
        var reserve=FieldMedic.endurance(p);
        if(reserve!=null && s.endurance!=reserve){s.endurance=reserve;s.previous=-1;}
        else if(fresh && reserve==null){s.endurance=new Endurance();s.previous=-1;}
        if(!FieldMedic.moving(p) && !FieldMedic.stimulated(p))s.endurance.step(running,s.last!=null && s.last.scout());
        boolean slow=running && s.endurance.tired();
        if(slow && !speed.hasModifier(FATIGUE))
            speed.addTransientModifier(new AttributeModifier(FATIGUE,1/1.3-1,AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
        else if(!slow && speed.hasModifier(FATIGUE))speed.removeModifier(FATIGUE);
        int packet=s.endurance.percent()+(s.endurance.tired()?101:0);
        if(s.previous!=packet && s.last!=null){
            PacketDistributor.sendToPlayer(p,new ArmoryPayload.Reserve(packet));
            s.previous=packet;
        }
    }
    private static boolean model(ServerPlayer p,Outfit o) {
        var server=p.getServer();
        if(server==null || server.getCommands().getDispatcher().getRoot().getChild("ysm")==null)return false;
        var src=server.createCommandSourceStack().withEntity(p).withSuppressedOutput();
        try {
            return server.getCommands().getDispatcher().execute("ysm model set @s "+o.model()+" - true",src) > 0;
        } catch(com.mojang.brigadier.exceptions.CommandSyntaxException | RuntimeException ex) {
            HD2Mission.logger().warn("[Armory] Unable to apply {}",o.model(),ex);
            return false;
        }
    }
    @SubscribeEvent public static void tick(PlayerTickEvent.Post e) {
        if(!(e.getEntity() instanceof ServerPlayer p) || p.connection==null || !p.connection.isAcceptingMessages()
           || p.tickCount%4!=0 || p.getServer().getPlayerList().getPlayer(p.getUUID())!=p)return;
        var s=sessions.computeIfAbsent(p.getUUID(),k->new Session());
        String dimension=p.serverLevel().dimension().location().toString();
        boolean fresh=s.entity!=p.getId() || s.instance!=System.identityHashCode(p) || !s.world.equals(dimension);
        if(fresh){s.instance=System.identityHashCode(p);s.entity=p.getId();s.nextInput=0;s.world=dimension;s.terminal=null;s.retry=0;}
        var current=Outfit.read(StarDeckBridge.profile(p,"armory",null));
        boolean aboard=deck(p) && "1".equals(StarDeckBridge.profile(p,"armory_deck",null));
        boolean done=s.requested!=null && StarDeckBridge.profile(p,"armory_save",null)==null;
        boolean changed=!Objects.equals(current,s.last);
        if(fresh || changed || s.deck!=aboard || done) {
            var before=s.last;
            s.last=current;s.deck=aboard;
            var worn=current==null?Outfit.DEFAULT:current;
            if(current!=null && (fresh || before==null || !before.armor().equals(worn.armor())))apply(p,worn);
            if(current!=null && (fresh || before==null || !before.model().equals(worn.model()))){
                // Only schedule a retry when the first YSM apply fails; avoids unconditional +15s stutter mid-mission.
                s.retry = model(p, worn) ? 0 : p.tickCount + 60;
            }
            String feedback=done?(s.requested.equals(current)?"装备已保存":"存档已变化，请重新配置"):"";
            if(done)s.requested=null;
            PacketDistributor.sendToPlayersTrackingEntityAndSelf(p,state(p,s,false,feedback));
            if(changed && aboard)LaunchServer.outfitChanged(p,before!=null);
        }
        endurance(p,s,fresh);
        // Non-mission blood sync is owned solely by FieldMedic.
        if(s.retry>0 && current!=null && p.tickCount>=s.retry){
            s.retry = model(p, current) ? 0 : 0;
        }
        if(s.terminal!=null && !ArmoryStations.near(p.getX(),p.getEyeY(),p.getZ()))s.terminal=null;
    }
    @SubscribeEvent public static void tracking(PlayerEvent.StartTracking e) {
        if(e.getEntity() instanceof ServerPlayer viewer && e.getTarget() instanceof ServerPlayer target) {
            var s=sessions.get(target.getUUID());
            if(s!=null){
                PacketDistributor.sendToPlayer(viewer,state(target,s,false,""));
            }
        }
    }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent e){sessions.remove(e.getEntity().getUUID());}
    @SubscribeEvent public static void stop(ServerStoppingEvent e){sessions.clear();}
}
