package com.myhd2.hd2mission.network;

import com.myhd2.hd2mission.server.FieldMedic;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import java.util.UUID;

/** No client position, velocity, pose or stamina. */
public record DivePayload(UUID attempt, long epoch, int life, long sequence, int forward, int left, boolean sprintRise)
        implements CustomPacketPayload {
    private static final Type<DivePayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("hd2mission","dive_v2"));
    static final StreamCodec<FriendlyByteBuf,DivePayload> CODEC = StreamCodec.of((b,p)->{
        b.writeUUID(p.attempt); b.writeLong(p.epoch); b.writeInt(p.life);
        b.writeLong(p.sequence); b.writeByte(p.forward); b.writeByte(p.left); b.writeBoolean(p.sprintRise);
    }, b->new DivePayload(b.readUUID(),b.readLong(),b.readInt(),b.readLong(),b.readByte(),b.readByte(),b.readBoolean()));
    public Type<DivePayload> type(){return TYPE;}
    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToServer(TYPE,CODEC,(p,c)->{
            if (p.sequence>0 && Math.abs(p.forward)<=1 && Math.abs(p.left)<=1)
                c.enqueueWork(()->{ if(c.player() instanceof ServerPlayer sender) FieldMedic.dive(sender,p); });
        });
    }
}
