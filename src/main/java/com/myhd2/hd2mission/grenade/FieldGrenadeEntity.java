package com.myhd2.hd2mission.grenade;

import com.myhd2.hd2mission.server.ExtractionServer;
import com.myhd2.hd2mission.server.FieldMedic;
import com.myhd2.hd2weapons.combat.BlastEntity;
import com.myhd2.hd2weapons.combat.KillCredit;
import com.myhd2.hd2weapons.combat.ShrapnelEntity;
import com.myhd2.hd2weapons.registry.HD2WeaponEntities;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import java.util.List;
import java.util.UUID;

/**
 * Grenade-only port of Yori3o's Explosives 1.1.0 (GrenadeItem, GrenadeProjectile,
 * ExplosiveProjectile.tickMovement). Copyright (c) 2026 yori3o, MIT, see
 * META-INF/licenses/yo_bombs-MIT.txt. Movement uses the vanilla swept box directly.
 * No vanilla terrain explosion, sticky behaviour, secondary items or upstream mixin.
 */
public final class FieldGrenadeEntity extends Entity {
    private static final EntityDataAccessor<Boolean> IS_IMPACT = SynchedEntityData.defineId(
            FieldGrenadeEntity.class, EntityDataSerializers.BOOLEAN);
    private UUID owner,attempt;
    private long start;
    private GrenadeType type;

    public FieldGrenadeEntity(EntityType<? extends FieldGrenadeEntity> entity,Level level){super(entity,level);}
    @Override protected void defineSynchedData(SynchedEntityData.Builder b){b.define(IS_IMPACT,false);}
    public boolean isImpact(){return entityData.get(IS_IMPACT);}
    @Override protected void readAdditionalSaveData(CompoundTag tag){}
    @Override protected void addAdditionalSaveData(CompoundTag tag){}

    public static boolean launch(ServerPlayer p,UUID attempt,GrenadeType type){
        ServerLevel level=p.serverLevel();
        if(!attempt.equals(FieldMedic.attempt(level)) || !FieldMedic.canThrowGrenade(p))return false;
        var entity=new FieldGrenadeEntity(MissionGrenades.TYPE.get(),level);
        entity.setPos(p.getX(),p.getEyeY()-.1,p.getZ());
        if(!level.getWorldBorder().isWithinBounds(entity.getBoundingBox()) ||
                level.getBlockCollisions(entity,entity.getBoundingBox()).iterator().hasNext())return false;
        entity.owner=p.getUUID();
        entity.type=type;
        entity.entityData.set(IS_IMPACT,type==GrenadeType.IMPACT);
        entity.attempt=attempt;
        entity.start=level.getGameTime();
        Vec3 baseVel=p.getLookAngle().scale(GrenadePhysics.VELOCITY);
        entity.setDeltaMovement(com.myhd2.hd2weapons.combat.PlayerCombatModifiers.applyDiveGrenadeBoost(p.getUUID(),baseVel));
        return level.addFreshEntity(entity) && !entity.isRemoved();
    }

    @Override public void tick(){
        super.tick();
        if(isRemoved() || !(level() instanceof ServerLevel level))return;
        if(attempt==null || !attempt.equals(FieldMedic.attempt(level)) || ExtractionServer.result(level)!=null){
            discard();return;
        }
        long age=level.getGameTime()-start;
        if(age>type.lifetime+1 || age<0){discard();return;}
        advance(level,age);
    }
    private void advance(ServerLevel level,long age){
        if(isRemoved())return;
        Vec3 incoming=getDeltaMovement().add(0,-.04,0).scale(isInWater()?.8:.99);
        var box=getBoundingBox();
        Vec3 from=position();
        Vec3 movement=Entity.collideBoundingBox(this,incoming,box,level,List.of(level.getWorldBorder().getCollisionShape()));
        Vec3 end=from.add(movement);
        var response=GrenadePhysics.resolve(incoming.x,incoming.y,incoming.z,movement.x,movement.y,movement.z);
        boolean touched=response.touched();
        if(type==GrenadeType.IMPACT){
            var hit=ProjectileUtil.getEntityHitResult(level,this,from,end,box.expandTowards(movement).inflate(1),
                    e->!e.isSpectator() && e.isAlive() && e.isPickable() && !owner.equals(e.getUUID()));
            if(hit!=null && level.clip(new ClipContext(from,hit.getLocation(),ClipContext.Block.COLLIDER,
                    ClipContext.Fluid.NONE,this)).getType()==HitResult.Type.MISS){
                end=hit.getLocation();touched=true;
            }
        }
        setPos(end);
        horizontalCollision=response.wall();verticalCollision=response.vertical();
        verticalCollisionBelow=response.floor();
        setOnGround(response.floor());
        setDeltaMovement(response.x(),response.y(),response.z());
        if(type.detonates(age,touched))detonate(level);
        else if(age>=type.lifetime)discard();
    }

    private void detonate(ServerLevel level){
        if(isRemoved())return;
        var source=level.getEntity(owner);
        var centre=position().add(0,getBbHeight()/2,0);
        var id=MissionGrenades.ID.withSuffix(type==GrenadeType.FRAG?"_frag":"_impact");
        var credit=KillCredit.of(id,id);
        discard();
        BlastEntity.armCredited(level,centre,type.damage,type.radius,type.inner,
                GrenadeType.PENETRATION,GrenadeType.DEMOLITION,source,credit);
        // A fixed number of non-pickup HD2 shards; the existing shard entity owns collision and expiry.
        for(int i=0;i<type.shards;i++){
            var shard=new ShrapnelEntity(HD2WeaponEntities.SHRAPNEL.get(),level);
            if(source!=null)shard.setOwner(source);
            shard.setKillCredit(credit);
            shard.setPenetration(GrenadeType.PENETRATION);
            shard.setPos(centre);
            double angle=level.random.nextDouble()*Math.PI*2;
            double y=level.random.nextDouble()*2-1, horizontal=Math.sqrt(1-y*y);
            shard.shoot(Math.cos(angle)*horizontal,y,Math.sin(angle)*horizontal,1.25f,0);
            level.addFreshEntity(shard);
        }
    }
}
