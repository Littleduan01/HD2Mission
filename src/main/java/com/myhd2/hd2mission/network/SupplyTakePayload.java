package com.myhd2.hd2mission.network;

import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.entity.HellpodEntity;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/**
 * One interact request for a supply box. The client only says which pod it looked at and where;
 * the server resolves the entity, re-clips the ray and applies every existing rule itself.
 */
public record SupplyTakePayload(int entityId,double x,double y,double z) implements CustomPacketPayload {
    private static final Type<SupplyTakePayload> TYPE=new Type<>(
            ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID,"supply_take"));
    static final StreamCodec<FriendlyByteBuf,SupplyTakePayload> CODEC=StreamCodec.of((b,p)->{
        b.writeInt(p.entityId);b.writeDouble(p.x);b.writeDouble(p.y);b.writeDouble(p.z);
    },b->new SupplyTakePayload(b.readInt(),b.readDouble(),b.readDouble(),b.readDouble()));
    public Type<SupplyTakePayload> type(){return TYPE;}

    public static void register(RegisterPayloadHandlersEvent event){
        event.registrar("1").playToServer(TYPE,CODEC,(p,c)->{
            if(!Double.isFinite(p.x) || !Double.isFinite(p.y) || !Double.isFinite(p.z))return;
            c.enqueueWork(()->{
                if(!(c.player() instanceof ServerPlayer sender))return;
                var entity = sender.serverLevel().getEntity(p.entityId);
                if(entity instanceof HellpodEntity pod) {
                    if(pod.isEquipmentPod()) pod.takeEquipment(sender);
                    else pod.takeSupply(sender,new Vec3(p.x,p.y,p.z));
                } else if(entity instanceof com.myhd2.hd2mission.entity.SupplyCrateEntity crate) {
                    com.myhd2.hd2mission.server.SupplyPayload.takeCrate(sender, crate);
                } else if(entity instanceof com.myhd2.hd2mission.entity.DroppedWeaponEntity dropped) {
                    com.myhd2.hd2mission.server.EquipmentPodPayload.takeDropped(sender, dropped);
                }
            });
        });
    }
}
