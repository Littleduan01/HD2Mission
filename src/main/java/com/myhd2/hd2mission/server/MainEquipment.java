package com.myhd2.hd2mission.server;

import com.mojang.math.Transformation;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Small, animated machines built from vanilla display parts. Nothing is an inventory item.
 * Render parts have a deterministic identity and never survive chunk unload or world cleanup. */
final class MainEquipment {
    private static final int LIMIT=192;
    private final Map<String,UUID> pieces=new HashMap<>();
    private final Set<String> live=new HashSet<>();
    private final UUID attempt;
    MainEquipment(UUID attempt){this.attempt=attempt;}
    private static final class Part extends Display.BlockDisplay {
        private Block block;
        private float w,h,d,angle;
        Part(ServerLevel level,UUID id) {
            super(EntityType.BLOCK_DISPLAY,level);
            setUUID(id);
            setInvulnerable(true);
            setNoGravity(true);
            setSilent(true);
        }
        @Override public boolean shouldBeSaved(){return false;}
        void configure(Block material,float width,float height,float depth,float yaw) {
            if(block==material && w==width && h==height && d==depth && angle==yaw)return;
            var tag=new CompoundTag();
            tag.put("block_state",NbtUtils.writeBlockState(material.defaultBlockState()));
            tag.putInt("teleport_duration",4);
            tag.putInt("interpolation_duration",block==null?0:4);
            tag.putInt("start_interpolation",0);
            tag.putFloat("view_range",2.0f);
            var brightness=new CompoundTag();
            brightness.putInt("sky",14);
            brightness.putInt("block",material==Blocks.SEA_LANTERN || material==Blocks.SHROOMLIGHT?15:10);
            tag.put("brightness",brightness);
            var turn=new Quaternionf().rotationY(yaw);
            var origin=turn.transform(new Vector3f(-width/2,-height/2,-depth/2));
            var matrix=new Transformation(origin,turn,new Vector3f(width,height,depth),null);
            tag.put("transformation",Transformation.EXTENDED_CODEC.encodeStart(NbtOps.INSTANCE,matrix).getOrThrow());
            readAdditionalSaveData(tag);
            block=material;
            w=width;h=height;d=depth;angle=yaw;
        }
    }

    static boolean loaded(ServerLevel level,BlockPos at) {
        return level.getChunkSource().getChunkNow(at.getX()>>4,at.getZ()>>4)!=null;
    }
    boolean seen(FieldAccess c,String slot) {
        if(!c.visible(slot))return false;
        BlockPos at=c.at(slot);
        return loaded(c.level(),at) && c.members().stream().anyMatch(p->c.near(p,slot,104));
    }
    void put(FieldAccess c,String key,Block block,Vec3 center,double w,double h,double d) {
        put(c,key,block,center,w,h,d,0);
    }
    void put(FieldAccess c,String key,Block block,Vec3 center,double w,double h,double d,double angle) {
        var level=c.level();
        if(!loaded(level,BlockPos.containing(center)) || pieces.size()>=LIMIT && !pieces.containsKey(key))return;
        var id=pieces.computeIfAbsent(key,k->UUID.nameUUIDFromBytes(
                (attempt+"/main/"+k).getBytes(StandardCharsets.UTF_8)));
        var previous=level.getEntity(id);
        if(previous!=null && !(previous instanceof Part))return;
        var part=previous instanceof Part p?p:new Part(level,id);
        if(previous==null || part.distanceToSqr(center)>.00001)part.setPos(center.x,center.y,center.z);
        part.configure(block,(float)w,(float)h,(float)d,(float)angle);
        if(previous==null && !level.addFreshEntity(part))return;
        live.add(key);
    }
    void lamp(FieldAccess c,String key,Vec3 pos,boolean lit) {
        put(c,key,lit?Blocks.SEA_LANTERN:Blocks.REDSTONE_BLOCK,pos,.34,.23,.34);
    }
    void finishFrame(ServerLevel level) {
        pieces.entrySet().removeIf(e->{
            if(live.contains(e.getKey()))return false;
            if(level.getEntity(e.getValue()) instanceof Part part)part.discard();
            return true;
        });
        live.clear();
    }
    void close(ServerLevel level) {
        live.clear();
        finishFrame(level);
    }
}
