package com.myhd2.hd2mission.network;

import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.grenade.GrenadePouch;
import com.myhd2.hd2mission.grenade.GrenadeType;
import com.myhd2.hd2mission.grenade.GrenadePouch.Result;
import com.myhd2.hd2mission.server.FieldGrenades;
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

/** The request carries only visit identity, input ordering and the variant the client believes it holds.
 *  The server derives actor, aim, ammo and the authoritative variant from the issued kit. */
public record GrenadePayload(UUID attempt,long visit,int life,long sequence,GrenadeType variant) implements CustomPacketPayload {
    private static final Type<GrenadePayload> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID,"grenade_throw"));
    static final StreamCodec<FriendlyByteBuf,GrenadePayload> CODEC=StreamCodec.of((b,p)->{
        b.writeUUID(p.attempt);b.writeLong(p.visit);b.writeInt(p.life);b.writeLong(p.sequence);b.writeEnum(p.variant);
    },b->new GrenadePayload(b.readUUID(),b.readLong(),b.readInt(),b.readLong(),b.readEnum(GrenadeType.class)));
    public Type<GrenadePayload> type(){return TYPE;}

    public record State(UUID attempt,long visit,int life,long revision,int count,Result result,GrenadeType variant) implements CustomPacketPayload {
        public State {
            if(count<0 || count>GrenadePouch.CAPACITY)throw new IllegalArgumentException("Invalid grenade count");
            if(variant==null)throw new IllegalArgumentException("Missing grenade variant");
        }
        private static final Type<State> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID,"grenade_stock"));
        static final StreamCodec<FriendlyByteBuf,State> CODEC=StreamCodec.of((b,p)->{
            b.writeUUID(p.attempt);b.writeLong(p.visit);b.writeInt(p.life);b.writeLong(p.revision);
            b.writeByte(p.count);b.writeEnum(p.result);b.writeEnum(p.variant);
        },b->new State(b.readUUID(),b.readLong(),b.readInt(),b.readLong(),b.readUnsignedByte(),
                b.readEnum(Result.class),b.readEnum(GrenadeType.class)));
        public Type<State> type(){return TYPE;}
    }
    private static volatile Consumer<State> client=ignored->{};
    @EventBusSubscriber(modid=HD2Mission.MOD_ID,value=Dist.CLIENT)
    public static final class Registration {
        @SubscribeEvent public static void setup(FMLClientSetupEvent event){
            client=com.myhd2.hd2mission.client.GrenadeClient::accept;
        }
    }
    public static void register(RegisterPayloadHandlersEvent event){
        var r=event.registrar("1");
        r.playToServer(TYPE,CODEC,(p,c)->{
            if(p.sequence>0 && p.visit>0 && p.life>0)
                c.enqueueWork(()->{if(c.player() instanceof ServerPlayer sender)FieldGrenades.handle(sender,p);});
        });
        r.playToClient(State.TYPE,State.CODEC,(p,c)->c.enqueueWork(()->client.accept(p)));
    }
}
