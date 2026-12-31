package com.myhd2.hd2mission.server;

import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.core.PodState;
import com.myhd2.hd2mission.entity.HellpodEntity;
import com.myhd2.hd2mission.registry.HD2MissionEntities;
import com.myhd2.hd2weapons.combat.HD2BlastEvent;
import com.tacz.guns.api.event.common.EntityHurtByGunEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;

/**
 * 2026-12-19: supply pod damage. TaCZ gun hits (the pod is pickable so the bullet raycast finds it)
 * and HD2 explosions both feed {@link HellpodEntity#hurtSupply}. The pod owns its own armour model,
 * so the TaCZ pre-event is cancelled instead of letting vanilla damage land on a non-living entity.
 */
@EventBusSubscriber(modid = HD2Mission.MOD_ID)
public final class SupplyDamage {
    private SupplyDamage() {}

    @SubscribeEvent
    public static void onGunHit(EntityHurtByGunEvent.Pre event) {
        if (!(event.getHurtEntity() instanceof HellpodEntity pod)) return;
        if (pod.getType() != HD2MissionEntities.SUPPLY.get()) return;
        if (!(pod.level() instanceof ServerLevel level) || pod.podState() != PodState.DEPLOYED
                || pod.supplyBroken()) return;
        event.setCanceled(true);
        float dmg = event.getBaseAmount();
        if (event.isHeadShot()) dmg *= Math.max(1.0F, event.getHeadshotMultiplier());
        pod.hurtSupply(level, dmg, event.getAttacker());
    }

    @SubscribeEvent
    public static void onBlast(HD2BlastEvent event) {
        ServerLevel level = event.level();
        if (level == null || !(event.radius() > 0.0F) || !(event.damage() > 0.0F)) return;
        var centre = event.centre();
        double r = event.radius();
        AABB area = new AABB(centre, centre).inflate(r + 2.5D);
        for (Entity e : level.getEntities((Entity) null, area)) {
            if (!(e instanceof HellpodEntity pod)) continue;
            if (pod.getType() != HD2MissionEntities.SUPPLY.get()) continue;
            if (pod.podState() != PodState.DEPLOYED || pod.supplyBroken()) continue;
            double dist = pod.position().add(0.0D, 3.8D, 0.0D).distanceTo(centre);
            if (dist > r) continue;
            float falloff = (float) Math.max(0.0D, 1.0D - dist / r);
            pod.hurtSupply(level, event.damage() * falloff, null);
        }
    }
}
