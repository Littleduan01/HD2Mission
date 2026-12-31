package com.myhd2.hd2mission.network;

import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.armory.Outfit;
import com.myhd2.hd2mission.launch.Equipment;
import com.myhd2.hd2mission.server.ArmoryServer;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import java.util.*;
import java.util.function.Consumer;

/** No client-selected target, effects, paths, model names or inventory contents. */
public record ArmoryPayload(String previous,String desired) implements CustomPacketPayload {
    public static final Type<ArmoryPayload> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath("hd2mission","armory"));
    public static final StreamCodec<FriendlyByteBuf,ArmoryPayload> CODEC=StreamCodec.of(
        (b,p)->{ b.writeUtf(p.previous,Outfit.MAX_RAW); b.writeUtf(p.desired,Outfit.MAX_RAW); },
        b->new ArmoryPayload(b.readUtf(Outfit.MAX_RAW),b.readUtf(Outfit.MAX_RAW)));
    public Type<ArmoryPayload> type(){return TYPE;}

    public record State(UUID owner,String outfit,boolean deck,boolean open,List<Equipment.Choice> choices,
                        String message) implements CustomPacketPayload {
        public static final Type<State> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath("hd2mission","armory_state"));
        public static final StreamCodec<FriendlyByteBuf,State> CODEC=StreamCodec.of((b,s)->{
            b.writeUUID(s.owner); b.writeUtf(s.outfit,Outfit.MAX_RAW); b.writeBoolean(s.deck); b.writeBoolean(s.open);
            b.writeCollection(s.choices,(buf,c)->{
                buf.writeUtf(c.id(),Equipment.MAX_ID); buf.writeUtf(c.label(),Equipment.MAX_LABEL); buf.writeBoolean(c.primary());
            });
            b.writeUtf(s.message,100);
        },b->new State(b.readUUID(),b.readUtf(Outfit.MAX_RAW),b.readBoolean(),b.readBoolean(),
                        LaunchPayload.State.readChoices(b),b.readUtf(100)));
        public Type<State> type(){return TYPE;}
    }

    public record Reserve(int value) implements CustomPacketPayload {
        public static final Type<Reserve> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath("hd2mission","sprint_reserve"));
        public static final StreamCodec<FriendlyByteBuf,Reserve> CODEC=StreamCodec.of(
          (b,p)->b.writeByte(p.value), b->new Reserve(b.readUnsignedByte()));
        public Type<Reserve> type(){return TYPE;}
    }
    private static volatile java.util.function.IntConsumer reserve=n->{};
    private static volatile Consumer<State> client=s->{};
    @EventBusSubscriber(modid=HD2Mission.MOD_ID,value=Dist.CLIENT)
    public static final class ClientRegistration {
        @SubscribeEvent public static void setup(FMLClientSetupEvent e) {
            reserve=com.myhd2.hd2mission.client.armory.ArmoryClient::reserve;
            client=com.myhd2.hd2mission.client.armory.ArmoryClient::accept;
        }
    }
    public static void register(RegisterPayloadHandlersEvent e){
        var r=e.registrar("1");
        r.playToServer(TYPE,CODEC,(p,c)->c.enqueueWork(()->{
            if(c.player() instanceof ServerPlayer player) ArmoryServer.input(player,p);
        }));
        r.playToClient(Reserve.TYPE,Reserve.CODEC,(p,c)->c.enqueueWork(()->reserve.accept(p.value)));
        r.playToClient(State.TYPE,State.CODEC,(p,c)->c.enqueueWork(()->client.accept(p)));
    }
}
