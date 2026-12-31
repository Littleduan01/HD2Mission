package com.myhd2.hd2mission.network;

import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.core.Score.Cue;
import com.myhd2.hd2mission.core.Score.Scene;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import java.util.function.Consumer;

public record ScorePayload(ResourceLocation world,long visit,long sequence,Scene scene,Cue cue,Vec3 origin,boolean invasion)
        implements CustomPacketPayload {
    public static final Type<ScorePayload> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath("hd2mission","score"));
    public static final StreamCodec<FriendlyByteBuf,ScorePayload> CODEC=StreamCodec.of((b,p)->{
        b.writeResourceLocation(p.world); b.writeLong(p.visit); b.writeLong(p.sequence);
        b.writeEnum(p.scene); b.writeEnum(p.cue); b.writeVec3(p.origin); b.writeBoolean(p.invasion);
    }, b->new ScorePayload(b.readResourceLocation(),b.readLong(),b.readLong(),
            b.readEnum(Scene.class),b.readEnum(Cue.class),b.readVec3(),b.readBoolean()));
    public Type<ScorePayload> type(){return TYPE;}
    private static volatile Consumer<ScorePayload> client=ignored->{};
    @EventBusSubscriber(modid=HD2Mission.MOD_ID,value=Dist.CLIENT)
    public static final class Registration {
        @SubscribeEvent public static void setup(FMLClientSetupEvent event) {
            client=com.myhd2.hd2mission.client.MissionScore::accept;
        }
    }
    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("2").playToClient(TYPE,CODEC,(p,c)->c.enqueueWork(()->client.accept(p)));
    }
}
