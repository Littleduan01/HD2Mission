package com.myhd2.hd2mission.server;

import com.myhd2.hd2mission.core.*;
import com.myhd2.hd2weapons.combat.DirectImpactDamageSource;
import com.myhd2.hd2weapons.combat.KillCredit;
import com.myhd2.hd2weapons.stratagem.BeaconSurface;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.entity.PartEntity;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

import java.util.Comparator;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.BinaryOperator;

/** First formal payload. Player restoration and claim validation stay outside the pod entity. */
public final class ReinforcementHellpodPayload implements HellpodPayload {
    public static final String TYPE = "hd2mission:player_reinforcement";
    private static final float IMPACT_DAMAGE = 2000.0F;
    private static final int IMPACT_PENETRATION = 6;
    private static final ResourceLocation IMPACT_ID =
            ResourceLocation.fromNamespaceAndPath("hd2mission", "hellpod_impact");
    private static final KillCredit IMPACT_CREDIT = KillCredit.of(IMPACT_ID, IMPACT_ID);

    public static HellpodPayloadDescriptor descriptor(UUID occupant, UUID claimId) {
        return new HellpodPayloadDescriptor(TYPE, claimId, Map.of("occupantUuid", occupant.toString()));
    }

    private static UUID occupant(HellpodContext context) {
        return UUID.fromString(context.descriptor().data().get("occupantUuid"));
    }

    @Override public UUID occupantUuid(HellpodContext context) { return occupant(context); }
    private static ServerLevel level(HellpodContext context) {
        var server = ServerLifecycleHooks.getCurrentServer();
        var id = ResourceLocation.tryParse(context.missionKey());
        return server == null || id == null ? null
                : server.getLevel(ResourceKey.create(Registries.DIMENSION, id));
    }
    private static boolean validClaim(HellpodContext context, ServerLevel level, UUID occupant) {
        if (level == null || !TYPE.equals(context.descriptor().typeId())
                || !context.podInstanceId().equals(context.descriptor().claimId())) return false;
        MissionSquadRuntime runtime = MissionLifeServer.peek(level);
        MissionSquadRuntime.ActivePod claim = runtime == null ? null : runtime.activePod(occupant);
        return claim != null && claim.podInstanceId().equals(context.descriptor().claimId())
                && runtime.missionKey().equals(context.missionKey())
                && runtime.playerLifeState(occupant) == PlayerLifeState.POD_INBOUND
                && MissionLifeServer.belongsToMission(occupant, level.dimension());
    }

    @Override public boolean validateBeforeLaunch(HellpodContext context) {
        UUID occupant = occupant(context);
        ServerLevel level = level(context);
        if (!validClaim(context, level, occupant)) return false;
        ServerPlayer player = level.getServer().getPlayerList().getPlayer(occupant);
        return player != null && player.isAlive() && player.level() == level;
    }
    @Override public void onPodSpawned(HellpodContext context) {
        ServerLevel level = level(context);
        UUID occupant = occupant(context);
        if (!validClaim(context, level, occupant)) throw new IllegalStateException("reinforcement claim expired");
        MissionLifeServer.trackReinforcementPod(occupant, context.podInstanceId());
        MissionLifeServer.peek(level).markPodDescending(occupant);
    }
    @Override public void onImpact(HellpodContext context) {
        ServerLevel level = level(context);
        UUID occupant = occupant(context);
        if (!validClaim(context, level, occupant)) throw new IllegalStateException("reinforcement claim expired at impact");
        if (MissionLifeServer.peek(level).markPodLanding(occupant)) {
            damageContacts(level, context, occupant);
        }
    }

    static void damageContacts(ServerLevel level, HellpodContext context, UUID occupant) {
        var pod = HellpodService.findPod(level, context.podInstanceId());
        if (pod == null) return;
        LandingPoint landing = context.target();
        // The capsule ends embedded. Test its landing footprint at the original surface.
        AABB footprint = MissionLandingSafety.envelope(landing.x(), landing.y(), landing.z());
        Vec3 top = new Vec3(landing.x(), footprint.maxY, landing.z());
        Comparator<Entity> firstContact = Comparator
                .<Entity>comparingDouble(hitbox -> Math.min(footprint.maxY, hitbox.getBoundingBox().maxY))
                .reversed()
                .thenComparingDouble(hitbox -> hitbox.getBoundingBox().distanceToSqr(top))
                .thenComparingInt(Entity::getId);
        BinaryOperator<Entity> chooseFirstContact = BinaryOperator.minBy(firstContact);
        Map<Integer, Entity> contacts = new TreeMap<>();
        for (Entity hitbox : level.getEntities(pod, footprint, Entity::isPickable)) {
            var target = contactOwner(hitbox);
            if (target == null || !target.isAlive() || target.isSpectator()
                    || target.getUUID().equals(occupant)) continue;
            contacts.merge(target.getId(), hitbox, chooseFirstContact);
        }

        // The capsule descends from above. Clipping every child to the 3.5-block planted
        // envelope hides high shells and can make a tall head win a tie under the back.
        // Only replace a contact when this column actually crosses a live dorsal surface.
        Map<Integer, Vec3> backs = new TreeMap<>();
        Vec3 column = new Vec3(landing.x(), landing.y(), landing.z());
        for (LivingEntity owner : level.getEntitiesOfClass(LivingEntity.class, footprint,
                e -> e instanceof BeaconSurface && e.isAlive() && !e.isSpectator()
                        && !e.getUUID().equals(occupant))) {
            var dorsal = ((BeaconSurface) owner).hd2$podContact(column);
            if (dorsal == null || contactOwner(dorsal.part()) != owner
                    || !dorsal.part().isPickable() || dorsal.point().x != column.x
                    || dorsal.point().z != column.z || !(dorsal.point().y > column.y
                    && dorsal.point().y <= column.y + 14)) continue;
            contacts.put(owner.getId(), dorsal.part());
            backs.put(owner.getId(), dorsal.point());
        }

        UUID ownerId = context.callerId() == null ? occupant : context.callerId();
        ServerPlayer owner = level.getServer().getPlayerList().getPlayer(ownerId);
        if (owner != null && owner.level() != level) owner = null;
        for (Entity hitbox : contacts.values()) {
            LivingEntity target = contactOwner(hitbox);
            if (target == null || !target.isAlive()) continue;
            AABB box = hitbox.getBoundingBox();
            Vec3 contact = new Vec3(Mth.clamp(landing.x(), box.minX, box.maxX),
                    Math.min(footprint.maxY, box.maxY), Mth.clamp(landing.z(), box.minZ, box.maxZ));
            contact = backs.getOrDefault(target.getId(), contact);
            target.invulnerableTime = 0; // Match existing HD2 weapon impacts.
            hitbox.hurt(new DirectImpactDamageSource(pod, owner, hitbox, contact,
                    IMPACT_PENETRATION, IMPACT_CREDIT), IMPACT_DAMAGE);
        }
    }

    private static LivingEntity contactOwner(Entity hitbox) {
        if (hitbox instanceof PartEntity<?> part && part.getParent() instanceof LivingEntity living) {
            return living;
        }
        // Use the actual parts, never the broad collision box of a multipart target.
        return hitbox instanceof LivingEntity living && !living.isMultipartEntity() ? living : null;
    }
    @Override public boolean deploy(HellpodContext context) {
        ServerLevel level = level(context);
        UUID occupant = occupant(context);
        if (!validClaim(context, level, occupant)) return false;
        // 2026-11-29 修复：deploy 前必须回填竖井支撑方块 —— canRelease 检查 sturdy 落脚。
        // 旧实现把回填挂在 liftOccupant 的相位上，entityData 相位滞后 1 tick 导致 t>=1
        // 永远差一拍 → canRelease 必败 → abort → 玩家被推回旁观并立即再降一次、空壳秒清。
        ServerPlayer player = level.getServer().getPlayerList().getPlayer(occupant);
        // A player still on the death screen must respawn into waiting first, never become a living corpse.
        if (player == null || !player.isAlive() || player.level() != level) return false;
        LandingPoint releaseAt = context.target();
        if (!HellpodService.canReleasePlayer(level, context, player)) {
            // Never abort an already-landed pod and re-drop the player a second time from orbit
            // just because a slab/corpse/crater block failed the exact-tile check.
            LandingPoint fallback = MissionLandingSafety.insertionColumn(level, context.target(), 8, 0.0D)
                    .orElse(context.target());
            com.myhd2.hd2mission.HD2Mission.logger().warn(
                    "[HD2Mission] reinforcement pod {} exact release blocked at {}; releasing at {} instead of re-dropping",
                    context.podInstanceId(), context.target(), fallback);
            releaseAt = fallback;
        }
        MissionSquadRuntime runtime = MissionLifeServer.peek(level);
        if (!HellpodService.releasePlayer(player, releaseAt)) {
            MissionLifeServer.applyWaitingPresentation(player);
            return false;
        }
        if (!runtime.onPodLanded(occupant, context.gameTick())) {
            MissionLifeServer.applyWaitingPresentation(player);
            return false;
        }
        //  #5: waiting is over — release the spectate camera and the client UX.
        MissionStats.reinforced(level, context.callerId());
        FieldMedic.reinforced(player,context.podInstanceId());
        MissionLifeServer.endWaitingSpectate(player);
        MissionLifeServer.clearWaitingAnchor(occupant);
        MissionLifeServer.reinforcementChanged(level, runtime);
        return true;
    }
    @Override public void abort(HellpodContext context) {
        ServerLevel level = level(context);
        UUID occupant = occupant(context);
        if (validClaim(context, level, occupant)) {
            MissionSquadRuntime runtime = MissionLifeServer.peek(level);
            runtime.abortPod(occupant, context.gameTick());
            MissionLifeServer.reinforcementChanged(level, runtime);
        }
    }
    @Override public void cleanup(HellpodContext context) {
        // Also covers exceptional removal; an older shell cannot abort a newer claim for this UUID.
        abort(context);
        MissionLifeServer.forgetReinforcementPod(occupant(context), context.podInstanceId());
    }
}
