package com.myhd2.hd2mission.network;

import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.core.Debrief;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.util.UUID;
import java.util.function.Consumer;

public record HomecomingPayload(ResourceLocation world, UUID mission, int age, boolean landed, String cards)
        implements CustomPacketPayload {
    private static final Type<HomecomingPayload> TYPE=new Type<>(
            ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID,"homecoming"));
    private static final StreamCodec<FriendlyByteBuf,HomecomingPayload> CODEC=StreamCodec.of((b,p)->{
        b.writeResourceLocation(p.world); b.writeUUID(p.mission); b.writeVarInt(p.age);
        b.writeBoolean(p.landed); b.writeUtf(p.cards,Debrief.MAX_CHARS);
    }, b->new HomecomingPayload(b.readResourceLocation(),b.readUUID(),b.readVarInt(),
            b.readBoolean(),b.readUtf(Debrief.MAX_CHARS)));
    @Override public Type<HomecomingPayload> type(){ return TYPE; }
    private static volatile Consumer<HomecomingPayload> client=ignored->{};
    @EventBusSubscriber(modid=HD2Mission.MOD_ID,value=Dist.CLIENT)
    public static final class Registration {
        @SubscribeEvent public static void setup(FMLClientSetupEvent event) {
            client=com.myhd2.hd2mission.client.HomecomingClient::accept;
            TransferPayload.client=com.myhd2.hd2mission.client.HomecomingClient::transfer;
        }
    }
    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToClient(TransferPayload.TYPE,TransferPayload.CODEC,
                (msg,ctx)->ctx.enqueueWork(()->TransferPayload.client.accept(msg)));
        event.registrar("1").playToClient(TYPE,CODEC,(msg,ctx)->ctx.enqueueWork(()->client.accept(msg)));
    }
}
