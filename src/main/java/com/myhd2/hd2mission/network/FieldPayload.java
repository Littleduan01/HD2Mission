package com.myhd2.hd2mission.network;

import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.field.ClimbState;
import com.myhd2.hd2mission.field.Dive;
import com.myhd2.hd2mission.field.FieldKit.*;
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
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.util.UUID;
import java.util.function.Consumer;

/** Requests carry no player, health, item, duration or quantity chosen by the client. */
public record FieldPayload(UUID mission,UUID attempt,long epoch,int life,long sequence,boolean cancel)
        implements CustomPacketPayload {
    public static final Type<FieldPayload> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath("hd2mission","field_action"));
    public static final StreamCodec<FriendlyByteBuf,FieldPayload> CODEC=StreamCodec.of((b,p)->{
        b.writeUUID(p.mission); b.writeUUID(p.attempt); b.writeLong(p.epoch);
        b.writeInt(p.life); b.writeLong(p.sequence); b.writeBoolean(p.cancel);
    }, b->new FieldPayload(b.readUUID(),b.readUUID(),b.readLong(),b.readInt(),b.readLong(),b.readBoolean()));
    public Type<FieldPayload> type(){return TYPE;}

    /** Critical fields are sent to owner only. Observers receive animation timing and the actor identity. */
    public record State(UUID owner,ResourceLocation world,UUID mission,UUID attempt,long epoch,
                        int life,long revision,long request,Reply reply,Block block,Stage stage,
                        int elapsed,int windup,int duration,int recovery,int cooldown,int count,int capacity,
                        int stamina,int slot,int pose,Dive.Phase dive,
                        int brokenMask,int bloodLevel,ClimbState.Phase climb,boolean clear) implements CustomPacketPayload {
        public static final Type<State> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath("hd2mission","field_state_v3"));
        public static final StreamCodec<FriendlyByteBuf,State> CODEC=StreamCodec.of((b,p)->{
            b.writeUUID(p.owner); b.writeResourceLocation(p.world); b.writeUUID(p.mission); b.writeUUID(p.attempt);
            b.writeLong(p.epoch); b.writeInt(p.life); b.writeLong(p.revision); b.writeLong(p.request);
            b.writeEnum(p.reply); b.writeEnum(p.block); b.writeEnum(p.stage);
            b.writeShort(p.elapsed); b.writeShort(p.windup); b.writeShort(p.duration); b.writeShort(p.recovery);
            b.writeShort(p.cooldown); b.writeByte(p.count); b.writeByte(p.capacity); b.writeByte(p.stamina);
            b.writeByte(p.slot); b.writeByte(p.pose); b.writeEnum(p.dive);
            b.writeByte(p.brokenMask); b.writeByte(p.bloodLevel); b.writeEnum(p.climb); b.writeBoolean(p.clear);
        }, b->new State(b.readUUID(),b.readResourceLocation(),b.readUUID(),b.readUUID(),b.readLong(),
                b.readInt(),b.readLong(),b.readLong(),b.readEnum(Reply.class),b.readEnum(Block.class),b.readEnum(Stage.class),
                b.readUnsignedShort(),b.readUnsignedShort(),b.readUnsignedShort(),b.readUnsignedShort(),b.readUnsignedShort(),
                b.readUnsignedByte(),b.readUnsignedByte(),b.readUnsignedByte(),b.readUnsignedByte(),b.readUnsignedByte(),
                b.readEnum(Dive.Phase.class),b.readUnsignedByte(),b.readUnsignedByte(),b.readEnum(ClimbState.Phase.class),b.readBoolean()));
        public Type<State> type(){return TYPE;}
        public State observer() {
            return new State(owner,world,mission,attempt,epoch,life,revision,0,Reply.NONE,block,stage,
                    elapsed,windup,duration,recovery,0,0,0,0,0,pose,dive,brokenMask,bloodLevel,climb,clear);
        }
        public boolean newerThan(State prior){
            return prior==null || epoch>prior.epoch ||
                    (epoch==prior.epoch && mission.equals(prior.mission) && attempt.equals(prior.attempt)
                            && life>=prior.life && revision>prior.revision);
        }
    }

    private static volatile Consumer<State> client=ignored->{};
    @EventBusSubscriber(modid=HD2Mission.MOD_ID,value=Dist.CLIENT)
    public static final class Registration {
        @SubscribeEvent public static void setup(FMLClientSetupEvent event) {
            client=com.myhd2.hd2mission.client.medic.MedicClient::accept;
        }
    }
    public static void register(RegisterPayloadHandlersEvent event) {
        var r=event.registrar("1");
        r.playToServer(TYPE,CODEC,(p,c)->c.enqueueWork(()->{
            if(c.player() instanceof ServerPlayer sender && p.sequence>0)FieldMedic.handle(sender,p);
        }));
        r.playToClient(State.TYPE,State.CODEC,(p,c)->c.enqueueWork(()->client.accept(p)));
    }
}
