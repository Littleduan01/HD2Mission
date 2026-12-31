package com.myhd2.hd2mission.client.pose;

import com.myhd2.hd2mission.client.EvacPanelClient;
import com.myhd2.hd2mission.client.HomecomingClient;
import com.myhd2.hd2mission.client.TacticalClient;
import com.myhd2.hd2mission.client.armory.ArmoryClient;
import com.myhd2.hd2mission.client.armory.LocalAppearance;
import com.myhd2.hd2mission.client.armory.RagdollYsmRenderer;
import com.myhd2.hd2mission.client.armory.WristActor;
import com.myhd2.hd2mission.client.cape.CapeRenderer;
import com.myhd2.hd2mission.client.launch.BoardingScene;
import com.myhd2.hd2mission.client.medic.DiveClient;
import com.myhd2.hd2mission.client.medic.FieldBodyClient;
import com.myhd2.hd2mission.client.medic.MedicClient;
import com.myhd2.hd2mission.client.starmap.StarCamera;
import com.myhd2.hd2mission.entity.PelicanEntity;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

/**
 * Central pose / body-render ownership predicates and ordered PlayerModel pose stack.
 * Pure condition collection only — every condition list is moved verbatim from its former call site.
 */
public final class ClientPoseArbiter {
    private ClientPoseArbiter() {
    }

    /** Owner of first-person hand rendering in renderHandsWithItems. */
    public enum HandOwner {
        VANILLA,
        EVAC_REACH,
        WRIST
    }

    /**
     * First-person hand ownership. Original Sponge Mixin priority: EvacPanelFirstPersonMixin (1100)
     * runs before WristHandMixin (1230) and cancels at HEAD, so a non-null handOffset suppresses the
     * wrist hand; otherwise an active wrist reading draws the wrist hand; otherwise vanilla hands.
     */
    public static HandOwner handOwner(LocalPlayer player, float partialTick) {
        if (player != null && EvacPanelClient.handOffset(player, partialTick) != null) return HandOwner.EVAC_REACH;
        if (TacticalClient.reading()) return HandOwner.WRIST;
        return HandOwner.VANILLA;
    }

    /** Former BoardPlayerMixin 8-condition OR (all predicates take Entity). */
    public static boolean suppressPlayerRender(Entity entity) {
        return HomecomingClient.riding(entity)
                || BoardingScene.suppresses(entity) || StarCamera.posed(entity)
                || MedicClient.posed(entity)
                || FieldBodyClient.climbPosed(entity)
                || DiveClient.backDivePosed(entity)
                || WristActor.posed(entity)
                || CapeRenderer.takingSupply(entity);
    }

    /**
     * Former FieldBodyClient.renderBodyBlood YSM blood-overlay skip conditions:
     * RagdollYsmRenderer + LocalAppearance.replaced + the 7-scene SuitActor-own pass list.
     * (Alive/spectator/invisible/first-person-camera/range checks in renderBodyBlood stay at their
     * original sites because they depend on camera state and loop order.)
     */
    public static boolean shouldSkipBodyBlood(Entity player) {
        return LocalAppearance.replaced(player)
                || RagdollYsmRenderer.isRagdolled(player)
                || MedicClient.posed(player) || WristActor.posed(player)
                || CapeRenderer.takingSupply(player)
                || DiveClient.backDivePosed(player)
                || StarCamera.posed(player) || BoardingScene.suppresses(player)
                || HomecomingClient.riding(player);
    }

    /** Former CapeRenderer 5-condition posed OR (controls cape torso sample suppression). */
    public static boolean shouldSuppressCape(Entity player) {
        return StarCamera.posed(player)
                || WristActor.posed(player)
                || MedicClient.posed(player)
                || FieldBodyClient.climbPosed(player)
                || DiveClient.backDivePosed(player);
    }

    /**
     * Prepared for main-agent wiring into LocalAppearance.draw (LocalAppearance.java is owned by
     * the main agent in Phase 3). Reproduces the non-owner/non-bone visibility block of
     * LocalAppearance.draw verbatim; owner UUID, entityId identity and bone sampling stay local.
     */
    public static boolean shouldDrawLocalAppearance(LocalPlayer player, boolean rendererIsPlayer,
                                                    boolean activePresent, boolean ownerMatches,
                                                    boolean cameraOnSelf, boolean firstPerson,
                                                    boolean outfitPresent) {
        if (!rendererIsPlayer || !activePresent || !ownerMatches || !cameraOnSelf || firstPerson
                || player == null || !outfitPresent || !player.isAlive() || player.isSpectator()
                || player.isInvisible() || player.isSleeping() || player.isPassenger()
                || player.isVisuallySwimming() || player.isFallFlying()) return false;
        return !(DiveClient.isDiving() || DiveClient.backDivePosed(player) || MedicClient.posed(player)
                || FieldBodyClient.climbPosed(player) || WristActor.posed(player) || RagdollYsmRenderer.isRagdolled(player)
                || BoardingScene.suppresses(player) || StarCamera.posed(player) || HomecomingClient.riding(player)
                || CapeRenderer.takingSupply(player));
    }

    /**
     * Ordered PlayerModel.setupAnim TAIL pose application, replacing BoardPoseMixin (1000),
     * EvacPanelPlayerModelMixin (1000) and WristPoseMixin (1000). Order is verbatim:
     * BoardingScene.pose -> Pelican boarding leg swing -> DiveClient.pose -> FieldBodyClient.poseClimb
     * -> EvacPanelClient.pose -> Wrist read-arm lerp.
     */
    public static void applyModelPose(LivingEntity actor, PlayerModel<?> model, float age) {
        // 1) Former BoardPoseMixin
        BoardingScene.pose(actor, model);

        // 2) Former EvacPanelPlayerModelMixin (in original internal order)
        if (actor.getVehicle() instanceof PelicanEntity ship) {
            float progress = ship.boardingProgress(actor, 0);
            if (progress < 1) {
                float step = (float) (0.55 * Math.sin(progress * Math.PI * 4) * Math.sin(progress * Math.PI));
                model.leftLeg.xRot = step;
                model.rightLeg.xRot = -step;
                model.leftArm.xRot = -step * 0.70F;
                model.rightArm.xRot = step * 0.70F;
                model.leftPants.copyFrom(model.leftLeg);
                model.rightPants.copyFrom(model.rightLeg);
                model.leftSleeve.copyFrom(model.leftArm);
                model.rightSleeve.copyFrom(model.rightArm);
            }
        }
        DiveClient.pose(actor, model);
        FieldBodyClient.poseClimb(actor, model);
        EvacPanelClient.pose(actor, model);

        // 3) Former WristPoseMixin
        if (!actor.isAlive() || actor.isPassenger() || actor.isSpectator()) return;
        float t = TacticalClient.wrist(actor.getUUID(), age - (float) Math.floor(age));
        if (t <= 0 || ArmoryClient.outfit(actor.getUUID()) != null) return;
        model.leftArm.xRot = Mth.lerp(t, model.leftArm.xRot, -1.31f);
        model.leftArm.yRot = Mth.lerp(t, model.leftArm.yRot, .51f);
        model.leftArm.zRot = Mth.lerp(t, model.leftArm.zRot, -.45f);
        model.rightArm.xRot = Mth.lerp(t, model.rightArm.xRot, -.19f);
        model.rightArm.yRot = Mth.lerp(t, model.rightArm.yRot, -.17f);
        model.head.xRot = Mth.lerp(t, model.head.xRot, .6f);
        model.head.yRot = Mth.lerp(t, model.head.yRot, .23f);
        model.hat.copyFrom(model.head);
        model.leftSleeve.copyFrom(model.leftArm);
        model.rightSleeve.copyFrom(model.rightArm);
    }
}
