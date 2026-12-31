package com.myhd2.hd2mission.client.armory;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.client.HomecomingClient;
import com.myhd2.hd2mission.client.SupplyPackClient;
import com.myhd2.hd2mission.client.SupplyPackRenderer;
import com.myhd2.hd2mission.client.launch.BoardingScene;
import com.myhd2.hd2mission.client.medic.DiveClient;
import com.myhd2.hd2mission.client.medic.FieldBodyClient;
import com.myhd2.hd2mission.client.medic.MedicClient;
import com.myhd2.hd2mission.client.starmap.StarCamera;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import org.joml.Quaternionf;

import java.util.function.Consumer;

/** Only the take animation replaces YSM. Normal wear stays on its evaluated torso. */
@EventBusSubscriber(modid = HD2Mission.MOD_ID, value = Dist.CLIENT)
public final class SupplyPackActor {
    private static SuitActor actor;
    private SupplyPackActor() {}

    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event) { actor = null; }

    public static boolean posed(AbstractClientPlayer p) {
        return SupplyPackClient.boxes(p) > 0 && SupplyPackClient.progress(p, 0) >= 0
                && p.isAlive() && !p.isInvisible() && !p.isSpectator() && !p.isPassenger()
                && !p.isSleeping() && !p.isVisuallySwimming() && !p.isFallFlying()
                && ArmorStandModel.hasModels() && ArmoryClient.outfit(p.getUUID()) != null
                && !RagdollYsmRenderer.isRagdolled(p) && !HomecomingClient.riding(p)
                && !BoardingScene.suppresses(p) && !StarCamera.posed(p) && !MedicClient.posed(p)
                && !WristActor.posed(p) && !FieldBodyClient.climbPosed(p) && !DiveClient.backDivePosed(p);
    }

    /** Input already includes world translation, body yaw and player scale. Returns the preview count only. */
    public static int draw(AbstractClientPlayer p, PoseStack poses, MultiBufferSource.BufferSource buffers,
                           int light, float partial, int boxes) {
        if (actor == null) actor = new SuitActor();
        var model = actor.model;
        var suit = ArmoryClient.outfit(p.getUUID());
        float walk = .7f * p.walkAnimation.speed(partial) * Mth.cos(p.walkAnimation.position(partial) * .6662f);
        var motion = SupplyPackMotion.sample(SupplyPackClient.progress(p, partial), walk);
        float yaw = Mth.rotLerp(partial, p.yBodyRotO, p.yBodyRot);
        float look = Mth.wrapDegrees(Mth.rotLerp(partial, p.yHeadRotO, p.yHeadRot) - yaw);
        model.head.setRotation(Mth.lerp(motion.look(), p.getViewXRot(partial) * Mth.DEG_TO_RAD, .35f),
                Mth.lerp(motion.look(), look * Mth.DEG_TO_RAD, -.42f), 0);
        model.leftLeg.setRotation(walk, 0, 0);
        model.rightLeg.setRotation(-walk, 0, 0);
        model.rightArm.setRotation(Mth.lerp(motion.look(), walk, -.42f), 0, .1f);
        model.leftArm.setRotation(-motion.armX(), 0, motion.armZ());
        var forearm = new Quaternionf().rotationZYX(motion.foreZ(), 0, motion.foreX());
        var relative = new Quaternionf().rotationZYX(motion.armZ(), 0, motion.armX()).invert().mul(forearm);
        Consumer<PoseStack> elbow = stack -> {
            stack.translate(-6f/16, 17.5f/16, 0);
            stack.mulPose(relative);
            stack.translate(6f/16, -17.5f/16, 0);
        };
        poses.pushPose();
        try {
            SuitActor.transform(poses, Vec3.ZERO, 180, 1);
            ArmorStandModel.drawPosed(poses, buffers, light, suit.helmet(), suit.armor(), model, elbow);
            int blood = FieldBodyClient.bloodLevel(p.getUUID());
            if (blood > 0) {
                ArmorStandModel.drawPosedBlood(poses, buffers, light, suit.helmet(), suit.armor(), model, elbow, blood);
                buffers.endBatch(ArmorStandModel.bloodRenderType(blood));
            }
            if (motion.size() > 0) {
                ArmorStandModel.Joint.LEFT_FOREARM.align(poses, model.leftArm);
                elbow.accept(poses);
                poses.translate(-6f/16, 10.54f/16, 0);
                poses.mulPose(forearm.invert()); // wrist keeps the box level as the elbow swings
                poses.mulPose(Axis.YP.rotationDegrees(180 * (1 - motion.turn())));
                float scale = motion.size() / SuitActor.PLAYER_SCALE;
                poses.scale(scale, scale, scale);
                SupplyPackRenderer.renderBox(poses, buffers, light);
            }
        } finally { poses.popPose(); }
        return motion.extracted() ? boxes - 1 : boxes;
    }
}
