package com.myhd2.hd2mission.server;

import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.grenade.FieldGrenadeEntity;
import com.myhd2.hd2mission.grenade.GrenadePouch;
import com.myhd2.hd2mission.grenade.GrenadePouch.Result;
import com.myhd2.hd2mission.grenade.GrenadeType;
import com.myhd2.hd2mission.grenade.MissionGrenades;
import com.myhd2.hd2mission.network.GrenadePayload;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.item.ItemTossEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

@EventBusSubscriber(modid=HD2Mission.MOD_ID)
public final class FieldGrenades {
    private FieldGrenades(){}
    private record Group(UUID attempt,Map<UUID,GrenadePouch> stocks) {}
    private static final Map<ResourceKey<Level>,Group> GROUPS=new HashMap<>();

    // Keep the stock through reconnects in this attempt; only a confirmed new life replaces it.
    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void tick(PlayerTickEvent.Post e){
        if(!(e.getEntity() instanceof ServerPlayer p) || p.connection==null || !p.connection.isAcceptingMessages())return;
        long epoch=FieldMedic.audioVisit(p);
        if(epoch<=0)return;
        var level=p.serverLevel();
        UUID attempt=FieldMedic.attempt(level);
        if(attempt==null || !MissionLifeServer.belongsToMission(p.getUUID(),level.dimension())
                || p.getServer().getPlayerList().getPlayer(p.getUUID())!=p)return;
        if(ExtractionServer.result(level)!=null){GROUPS.remove(level.dimension());return;}
        var group=GROUPS.get(level.dimension());
        if(group==null || !group.attempt.equals(attempt)){
            group=new Group(attempt,new HashMap<>());
            GROUPS.put(level.dimension(),group);
        }
        int life=FieldMedic.life(p);
        var pouch=group.stocks.get(p.getUUID());
        if(pouch==null || pouch.life()!=life){
            pouch=new GrenadePouch(life,epoch);
            group.stocks.put(p.getUUID(),pouch);
            publish(p,pouch,Result.IGNORED);
        }else if(pouch.reconnect(epoch) || p.tickCount%80==0)publish(p,pouch,Result.IGNORED);
    }
    /** The grenade of the issued kit. Kits and manifests without a choice stay frag. */
    public static GrenadeType selected(ServerPlayer p){
        var type=GrenadeType.parse(InitialMissionInsertion.persisted(p).getString(LaunchEquipment.GRENADE));
        return type==null?GrenadeType.FRAG:type;
    }
    private static GrenadePouch stock(ServerPlayer p){
        var g=GROUPS.get(p.level().dimension());
        if(g==null || !g.attempt.equals(FieldMedic.attempt(p.serverLevel())))return null;
        var pouch=g.stocks.get(p.getUUID());
        return pouch!=null && pouch.visit()==FieldMedic.audioVisit(p) && pouch.life()==FieldMedic.life(p)?pouch:null;
    }
    public static int missing(ServerPlayer p){
        var pouch=stock(p);
        return pouch==null || !FieldMedic.canInteract(p)?0:GrenadePouch.CAPACITY-pouch.count();
    }
    public static int replenish(ServerPlayer p,int amount){
        var pouch=stock(p);
        if(pouch==null || !FieldMedic.canInteract(p))return 0;
        int added=pouch.refill(amount);
        if(added>0)publish(p,pouch,Result.IGNORED);
        return added;
    }
    public static void handle(ServerPlayer p,GrenadePayload input){
        var pouch=stock(p);
        if(pouch==null || !input.attempt().equals(FieldMedic.attempt(p.serverLevel())))return;
        // The carried variant is a kit decision, never a client choice.
        var type=selected(p);
        var reply=pouch.request(input.visit(),input.life(),input.sequence(),MissionLifeServer.now(p.getServer()),
                FieldMedic.canThrowGrenade(p),()->FieldGrenadeEntity.launch(p,input.attempt(),type));
        if(reply==Result.IGNORED)return;
        if(reply==Result.THROWN){
            p.swing(InteractionHand.MAIN_HAND,true);
            p.level().playSound(null,p.getX(),p.getY(),p.getZ(),SoundEvents.SNOWBALL_THROW,
                    SoundSource.PLAYERS,.6f,.75f);
            HD2Mission.logger().info("[Grenade] attempt={} actor={} life={} sequence={} variant={} remaining={}",
                    input.attempt(),p.getUUID(),input.life(),input.sequence(),type,pouch.count());
        }
        publish(p,pouch,reply);
    }
    private static void publish(ServerPlayer p,GrenadePouch pouch,Result result){
        var type=selected(p);
        syncItem(p,pouch,type);
        PacketDistributor.sendToPlayer(p,new GrenadePayload.State(FieldMedic.attempt(p.serverLevel()),pouch.visit(),
                pouch.life(),pouch.nextRevision(),pouch.count(),result,type));
    }
    /** The pouch stays the only count. Its carried stack belongs in hotbar slot four. */
    private static void syncItem(ServerPlayer p,GrenadePouch pouch,GrenadeType type){
        var inv=p.getInventory();
        int matching=0,stacks=0;
        boolean wrong=false;
        for(int i=0;i<inv.getContainerSize();i++){
            var held=MissionGrenades.typeOf(inv.getItem(i));
            if(held==null)continue;
            if(held!=type){wrong=true;continue;}
            matching+=inv.getItem(i).getCount();stacks++;
        }
        int count=pouch.count();
        if(!wrong && matching==count && stacks==(count>0?1:0))return;
        for(int i=0;i<inv.getContainerSize();i++)
            if(MissionGrenades.typeOf(inv.getItem(i))!=null)inv.setItem(i,ItemStack.EMPTY);
        if(count>0){
            int slot=inv.getItem(MissionGrenades.SLOT).isEmpty()?MissionGrenades.SLOT:firstFree(inv);
            if(slot>=0)inv.setItem(slot,MissionGrenades.stack(type,count));
        }
        inv.setChanged();
        if(p.connection!=null && p.connection.isAcceptingMessages())p.inventoryMenu.broadcastChanges();
    }
    private static int firstFree(Inventory inv){
        for (int i=com.myhd2.hd2weapons.data.SupplyItems.FIRST_FREE;i<inv.items.size();i++)
            if(inv.getItem(i).isEmpty())return i;
        return -1;
    }
    /** A grenade on the ground would duplicate the next server-side rewrite. */
    @SubscribeEvent public static void toss(ItemTossEvent e){
        if(MissionGrenades.typeOf(e.getEntity().getItem())!=null)e.setCanceled(true);
    }
    @SubscribeEvent public static void unload(LevelEvent.Unload e){
        if(e.getLevel() instanceof ServerLevel level)GROUPS.remove(level.dimension());
    }
    @SubscribeEvent public static void stop(ServerStoppedEvent e){GROUPS.clear();}
}
