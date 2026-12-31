package com.myhd2.hd2mission.network;

import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.server.FieldMedic;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import java.util.*;
import java.util.function.Consumer;

/** Cosmetic only. No cursor position, map reveal or interaction authority. */
@EventBusSubscriber(modid=HD2Mission.MOD_ID)
public record WristPayload(UUID actor, UUID attempt, int life, boolean open) implements CustomPacketPayload {
    public static final Type<WristPayload> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath("hd2mission","map_wrist"));
    public static final StreamCodec<FriendlyByteBuf,WristPayload> CODEC=StreamCodec.of((b,p)->{
        b.writeUUID(p.actor);b.writeUUID(p.attempt);b.writeInt(p.life);b.writeBoolean(p.open);
    },b->new WristPayload(b.readUUID(),b.readUUID(),b.readInt(),b.readBoolean()));
    public Type<WristPayload> type(){return TYPE;}
    private static volatile Consumer<WristPayload> client=ignored->{};
    @EventBusSubscriber(modid=HD2Mission.MOD_ID,value=Dist.CLIENT)
    public static final class Registration {
        @SubscribeEvent public static void setup(FMLClientSetupEvent event){
            client=com.myhd2.hd2mission.client.TacticalClient::observe;
        }
    }
    public static void register(RegisterPayloadHandlersEvent event){
        event.registrar("1").playBidirectional(TYPE,CODEC,(p,c)->{
            if(c.flow()==net.minecraft.network.protocol.PacketFlow.SERVERBOUND)c.enqueueWork(()->{
                if(c.player() instanceof ServerPlayer sender)relay(sender,p);
            });
            else c.enqueueWork(()->client.accept(p));
        });
    }
    private record Recent(int tick,boolean open){}
    private static final Map<UUID,Recent> recent=new HashMap<>();
    private static void relay(ServerPlayer sender,WristPayload p){
        if(!sender.getUUID().equals(p.actor) || !p.attempt.equals(FieldMedic.attempt(sender.serverLevel()))
                || p.life!=FieldMedic.life(sender) || sender.getServer()==null
                || sender.getServer().getPlayerList().getPlayer(p.actor)!=sender)return;
        int now=sender.getServer().getTickCount();
        Recent last=recent.get(p.actor);
        if(p.open) {
            if(last!=null && now-last.tick<(last.open?8:2))return;
            if(!FieldMedic.canInteract(sender))return;
        } else if(last==null || !last.open)return;
        recent.put(p.actor,new Recent(now,p.open));
        PacketDistributor.sendToPlayersTrackingEntity(sender,p);
    }
    @SubscribeEvent public static void leave(PlayerEvent.PlayerLoggedOutEvent e){
        if(e.getEntity() instanceof ServerPlayer p)recent.remove(p.getUUID());
    }
    @SubscribeEvent public static void change(PlayerEvent.PlayerChangedDimensionEvent e){
        if(e.getEntity() instanceof ServerPlayer p)recent.remove(p.getUUID());
    }
    @SubscribeEvent public static void stop(ServerStoppedEvent e){recent.clear();}
}
