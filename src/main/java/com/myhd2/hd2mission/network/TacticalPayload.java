package com.myhd2.hd2mission.network;

import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.field.TacticalMap.*;
import com.myhd2.hd2mission.launch.LaunchManifest.Drop;
import com.myhd2.hd2mission.server.TacticalServer;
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
import static com.myhd2.hd2mission.field.TacticalMap.*;

public record TacticalPayload(UUID attempt,UUID session,int life,long sequence,int x,int z,boolean erase)
        implements CustomPacketPayload {
    public static final Type<TacticalPayload> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath("hd2mission","pin"));
    public Type<TacticalPayload> type(){return TYPE;}
    public static final StreamCodec<FriendlyByteBuf,TacticalPayload> CODEC=StreamCodec.of((b,p)->{
        b.writeUUID(p.attempt);b.writeUUID(p.session);b.writeInt(p.life);b.writeLong(p.sequence);
        b.writeShort(p.x);b.writeShort(p.z);b.writeBoolean(p.erase);
    },b->new TacticalPayload(b.readUUID(),b.readUUID(),b.readInt(),b.readLong(),b.readShort(),b.readShort(),b.readBoolean()));

    public record Snapshot(UUID attempt,UUID session,long revision,View view) implements CustomPacketPayload {
        public static final Type<Snapshot> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath("hd2mission","survey_v3"));
        public Type<Snapshot> type(){return TYPE;}
        public static final StreamCodec<FriendlyByteBuf,Snapshot> CODEC=StreamCodec.of((b,p)->{
            b.writeUUID(p.attempt);b.writeUUID(p.session);b.writeLong(p.revision);
            b.writeInt(p.view.reinforcements());b.writeByte(p.view.rechargeSeconds());
            b.writeByte(p.view.sites().size());
            for(var s:p.view.sites()){
                b.writeShort(s.x());b.writeShort(s.z());b.writeEnum(s.kind());b.writeBoolean(s.primary());
                b.writeByte(s.progress());b.writeInt(s.step());b.writeInt(s.steps());b.writeBoolean(s.done());
                if(s.device()!=null) {
                    var d=s.device();
                    b.writeByte(d.y()).writeBoolean(d.north());b.writeEnum(d.pose());b.writeShort(d.value());
                    b.writeBoolean(d.carrier()!=null);if(d.carrier()!=null)b.writeUUID(d.carrier());
                }
            }
            b.writeByte(p.view.peers().size());
            for(var m:p.view.peers()){
                b.writeUUID(m.id());b.writeUtf(m.name(),32);b.writeByte(m.badge().slot());b.writeEnum(m.badge().tint());
                b.writeInt(m.x());b.writeInt(m.z());
                b.writeByte(m.health());b.writeBoolean(m.waiting());b.writeBoolean(m.mark()!=null);
                if(m.mark()!=null){b.writeShort(m.mark().x());b.writeShort(m.mark().z());}
            }
            b.writeByte(p.view.equipment().size());
            for(var eq:p.view.equipment()){
                b.writeShort(eq.x());b.writeShort(eq.z());b.writeUtf(eq.label(),32);b.writeUtf(eq.icon(),48);
            }
        },b->{
            var attempt=b.readUUID();var session=b.readUUID();long rev=b.readLong();
            int pool=b.readInt(),seconds=b.readUnsignedByte(),n=b.readUnsignedByte();
            if(n>SITES)throw new IllegalArgumentException("site count");
            var sites=new ArrayList<Site>();
            for(int i=0;i<n;i++) {
                int x=b.readShort(),z=b.readShort(); Kind kind=b.readEnum(Kind.class);
                boolean primary=b.readBoolean();
                int progress=b.readUnsignedByte(),step=b.readInt(),steps=b.readInt();boolean done=b.readBoolean();
                Device d=null;
                if(kind.ordinal()>=Kind.STATION_A.ordinal() && kind!=Kind.POI) {
                    int y=b.readUnsignedByte(); boolean north=b.readBoolean();
                    Rig pose=b.readEnum(Rig.class);int value=b.readUnsignedShort();
                    d=new Device(y,north,pose,b.readBoolean()?b.readUUID():null,value);
                }
                sites.add(new Site(x,z,kind,primary,progress,step,steps,done,d));
            }
            n=b.readUnsignedByte();
            if(n>MEMBERS)throw new IllegalArgumentException("team size");
            var peers=new ArrayList<Peer>();
            for(int i=0;i<n;i++)peers.add(new Peer(b.readUUID(),b.readUtf(32),
                    new Badge(b.readUnsignedByte(),b.readEnum(Tint.class)),b.readInt(),b.readInt(),
                    b.readUnsignedByte(),b.readBoolean(),b.readBoolean()?new Drop(b.readShort(),b.readShort()):null));
            n=b.readUnsignedByte();
            if(n>EQUIPMENT_CAP)throw new IllegalArgumentException("equipment count");
            var equipment=new ArrayList<Equipment>();
            for(int i=0;i<n;i++)equipment.add(new Equipment(b.readShort(),b.readShort(),b.readUtf(32),b.readUtf(48)));
            return new Snapshot(attempt,session,rev,new View(pool,seconds,sites,peers,equipment));
        });
    }
    private static volatile Consumer<Snapshot> client=ignored->{};
    @EventBusSubscriber(modid=HD2Mission.MOD_ID,value=Dist.CLIENT)
    public static final class Registration {
        @SubscribeEvent public static void setup(FMLClientSetupEvent event){
            client=com.myhd2.hd2mission.client.TacticalClient::accept;
        }
    }
    public static void register(RegisterPayloadHandlersEvent event){
        var r=event.registrar("1");
        r.playToServer(TYPE,CODEC,(p,c)->c.enqueueWork(()->{
            if(c.player() instanceof ServerPlayer sender)TacticalServer.pin(sender,p);
        }));
        r.playToClient(Snapshot.TYPE,Snapshot.CODEC,(p,c)->c.enqueueWork(()->client.accept(p)));
    }
}
