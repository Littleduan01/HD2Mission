package com.myhd2.hd2mission.server;

import com.myhd2.hd2core.mission.MissionWorldLayout;
import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.launch.Equipment;
import com.myhd2.hd2mission.launch.LaunchManifest;
import com.myhd2.hd2mission.network.LaunchPayload;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import java.util.HashMap;
import java.util.UUID;

/** Only the Worker can offer a replacement. It never changes the stored armory profile. */
@EventBusSubscriber(modid=HD2Mission.MOD_ID)
public final class EquipmentRecovery {
    private EquipmentRecovery() {}
    private record Offer(UUID mission,UUID attempt,int life,UUID token,long expires) {}
    // At most one offer per connected player. Changes of world/life invalidate it.
    private static final HashMap<UUID,Offer> offers=new HashMap<>();

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("hd2gear").executes(ctx ->
                open(ctx.getSource().getPlayerOrException())));
    }

    private static LaunchManifest pending(ServerPlayer p) {
        var level=p.serverLevel();
        if(!MissionLifeServer.isMissionWorld(level) || !FieldMedic.canInteract(p)
                || !p.isAlive() || p.isSpectator() || p.containerMenu!=p.inventoryMenu)return null;
        var layout=MissionWorldLayout.get(level);
        if(layout==null)return null;
        var data=InitialMissionInsertion.persisted(p);
        var key=layout.missionId().toString();
        if(!key.equals(data.getString(LaunchEquipment.PENDING))
                || key.equals(data.getString(MissionLoadoutStore.ISSUED)))return null;
        return LaunchManifest.read(StarDeckBridge.value(level,StarDeckBridge.Field.MANIFEST),
                layout.missionId(),p.getUUID());
    }

    private static int open(ServerPlayer p) {
        var m=pending(p);
        UUID attempt=FieldMedic.attempt(p.serverLevel());
        if(m==null || m.equipment()==null || attempt==null) {
            p.sendSystemMessage(Component.literal("仅限首次发装缺件时使用，请落地并结束当前动作后再试。"));
            return 0;
        }
        long now=MissionLifeServer.now(p.getServer());
        var last=offers.get(p.getUUID());
        if(last!=null && now<last.expires()-1190)return 0;
        var ticket=new Offer(m.request(),attempt,FieldMedic.life(p),UUID.randomUUID(),now+1200);
        offers.put(p.getUUID(),ticket);
        PacketDistributor.sendToPlayer(p,new LaunchPayload.State(LaunchPayload.State.RESELECT,
                m.request(),ticket.token(),0,0,"",LaunchEquipment.choices()));
        return 1;
    }

    static void confirm(ServerPlayer p,LaunchPayload msg) {
        var ticket=offers.get(p.getUUID());
        if(ticket==null || !ticket.token().equals(msg.token()) || !ticket.mission().equals(msg.visit()))return;
        offers.remove(p.getUUID());
        var m=pending(p);
        if(m==null || !m.request().equals(ticket.mission()) || !ticket.attempt().equals(FieldMedic.attempt(p.serverLevel()))
                || FieldMedic.life(p)!=ticket.life() || MissionLifeServer.now(p.getServer())>=ticket.expires()) {
            p.sendSystemMessage(Component.literal("本次选择已失效。落地后输入 /hd2gear 重新选择。"));
            return;
        }
        var gear=Equipment.resolve(LaunchEquipment.choices(),msg.primary(),msg.secondary());
        if(gear==null) {
            p.sendSystemMessage(Component.literal("目录已变化，请输入 /hd2gear 重选。"));
            return;
        }
        var selected=new LaunchManifest(m.request(),m.owner(),m.visit(),m.planet(),m.point(),m.bay(),
                m.slots(),m.drop(),gear,m.grenade(),m.boosterId(),m.operation());
        if(LaunchEquipment.issueOnce(p,selected)==LaunchEquipment.Result.ISSUED)
            p.sendSystemMessage(Component.literal("本局装备已发放，舰内预设保持不变。"));
    }

    @SubscribeEvent public static void leave(PlayerEvent.PlayerLoggedOutEvent e){offers.remove(e.getEntity().getUUID());}
    @SubscribeEvent public static void changed(PlayerEvent.PlayerChangedDimensionEvent e){offers.remove(e.getEntity().getUUID());}
    @SubscribeEvent public static void stopped(ServerStoppingEvent e){offers.clear();}
}
