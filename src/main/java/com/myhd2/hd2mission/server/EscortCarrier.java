package com.myhd2.hd2mission.server;

import com.myhd2.hd2mission.entity.EscortVehicle;
import com.myhd2.hd2mission.escort.EscortArmor;
import com.myhd2.hd2mission.escort.EscortRoute;
import com.myhd2.hd2mission.escort.EscortRun;
import com.myhd2.hd2weapons.data.HD2WeaponRegistry;
import com.tacz.guns.api.event.common.EntityHurtByGunEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;

import java.util.UUID;

/** Physical adapter for the native autonomous vehicle. Never stores a level or an entity. */
@EventBusSubscriber(modid="hd2mission")
public final class EscortCarrier implements EscortTask.Transport {
    @Override public boolean spawn(ServerLevel level,EscortRun run,long now) {
        var vehicle=new EscortVehicle(EscortTask.TYPE.get(),level);
        if (!run.bind(vehicle.getUUID(),now)) return false;
        vehicle.bind(run);
        if (level.addFreshEntity(vehicle)) return true;
        run.lose(vehicle.getUUID(), EscortRun.Loss.UNLOADED, now);
        vehicle.discard();
        return false;
    }

    @Override public boolean present(ServerLevel level,EscortRun run) {
        return run.vehicle()!=null && level.getEntity(run.vehicle()) instanceof EscortVehicle vehicle
                && vehicle.belongsTo(run) && vehicle.isAlive();
    }

    @Override public void move(ServerLevel level,EscortRun run) {
        if (run.vehicle()!=null && level.getEntity(run.vehicle()) instanceof EscortVehicle vehicle && vehicle.belongsTo(run))
            vehicle.sync(run.pose());
    }

    @Override public void retire(ServerLevel level,UUID old) {
        if (old!=null && level.getEntity(old) instanceof EscortVehicle vehicle) vehicle.discard();
    }

    /** Cover both current and next hull, including the overhang swept around a bend.
     * The road datum is reconstructed from the frozen plan. A player-placed step
     * is an obstacle even if it has the same material as a legal bridge ramp. */
    @Override public EscortRun.Road probe(ServerLevel level,EscortRun run,EscortRoute.Pose next) {
        var here=run.pose();
        AABB area=EscortVehicle.bounds(here).minmax(EscortVehicle.bounds(next)).inflate(.025);
        int minX=(int)Math.floor(area.minX),maxX=(int)Math.floor(area.maxX);
        int minZ=(int)Math.floor(area.minZ),maxZ=(int)Math.floor(area.maxZ);
        for (int x=minX>>4;x<=maxX>>4;x++) for(int z=minZ>>4;z<=maxZ>>4;z++)
            if (!level.getChunkSource().hasChunk(x,z)) return EscortRun.Road.UNLOADED;
        BlockPos.MutableBlockPos pos=new BlockPos.MutableBlockPos();
        for(int x=minX;x<=maxX;x++) for(int z=minZ;z<=maxZ;z++) {
            int roadY=run.lane().roadY(x,z);
            pos.set(x,roadY-1,z);
            if (!level.getBlockState(pos).isFaceSturdy(level,pos,Direction.UP)) return EscortRun.Road.BLOCKED;
            for(int y=roadY;y<Math.ceil(area.maxY);y++) {
                pos.set(x,y,z);
                var state=level.getBlockState(pos);
                if (!state.isAir() && (!state.getCollisionShape(level,pos).isEmpty() || !state.getFluidState().isEmpty()))
                    return EscortRun.Road.BLOCKED;
            }
        }
        boolean moving=run.vehicle()!=null;
        for (var actor : level.getEntitiesOfClass(LivingEntity.class,area,
                e->e.isAlive() && !e.isSpectator() && !(e instanceof EscortVehicle))) {
            double dx=actor.getX()-next.x(),dz=actor.getZ()-next.z();
            double margin=actor.getBbWidth()*.5;
            double along=next.along(dx,dz);
            if (moving && along<0 || Math.abs(along)>EscortRoute.LENGTH*.5+margin+.08
                    || Math.abs(next.lateral(dx,dz))>EscortRoute.WIDTH*.5+margin+.08) continue;
            if (moving && EscortVehicle.hostile(actor) && level.getGameTime()%20==0
                    && level.getEntity(run.vehicle()) instanceof EscortVehicle vehicle) {
                // A physical ram by a Terminid shares its hit window with its native
                // attack, so touching the same bumper cannot add two damage paths.
                var attribute=actor.getAttribute(Attributes.ATTACK_DAMAGE);
                float contact=(float)Math.clamp(attribute==null?8:attribute.getValue(),1,300);
                vehicle.impact(EscortVehicle.contactId(actor.getUUID(),level.getGameTime()), EscortArmor.Kind.CONTACT,
                        actor.getBoundingBox().getCenter(),actor.getBbWidth()>=2?4:2,contact,contact,actor.getUUID());
            }
            return EscortRun.Road.BLOCKED;
        }
        return EscortRun.Road.FREE;
    }

    /** Let the normal-priority HD2 impact-fuze listener arm its separate explosion.
     * The non-living equivalent in SupplyDamage does not provide per-panel AV. */
    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void gun(EntityHurtByGunEvent.Pre event) {
        if (!(event.getHurtEntity() instanceof EscortVehicle vehicle) || !(vehicle.level() instanceof ServerLevel)) return;
        event.setCanceled(true);
        var bullet=event.getBullet();
        var id=event.getGunId();
        if (bullet==null || id==null) return;
        var definition=HD2WeaponRegistry.get(id).orElse(null);
        if (definition==null) return;
        UUID shooter=event.getAttacker()==null ? null : event.getAttacker().getUUID();
        float base=HD2WeaponRegistry.effectiveStandardDamage(id,shooter);
        float damage=base>0 ? base : event.getBaseAmount();
        if (base>0 && definition.gunpackScaling() && event.getAttacker() instanceof LivingEntity user)
            damage=HD2WeaponRegistry.applyGunpackDamageScaling(user,id,damage);
        if (bullet instanceof com.tacz.guns.entity.EntityKineticBullet kinetic)
            damage*=kinetic.getRicochetDamageScale();
        Vec3 point=event.getHitLocation();
        if (point==null) {
            Vec3 current=bullet.position(),delta=bullet.getDeltaMovement();
            point=vehicle.getBoundingBox().clip(current.subtract(delta),current.add(delta)).orElse(current);
        }
        vehicle.impact(bullet.getUUID(),EscortArmor.Kind.DIRECT,point,
                HD2WeaponRegistry.effectivePenetration(id,shooter),damage,
                HD2WeaponRegistry.effectiveDurableDamage(id,shooter),shooter);
    }
}
