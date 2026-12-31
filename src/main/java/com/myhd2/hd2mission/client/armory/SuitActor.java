package com.myhd2.hd2mission.client.armory;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.world.phys.Vec3;

/** Private pose rig for a directed shot. Never mutate the live player, shared
 * PlayerRenderer model or YSM state. Discard the rig with its owning scene. */
public final class SuitActor {
    public static final float PLAYER_SCALE = .9375f;
    public final PlayerModel<AbstractClientPlayer> model =
            new PlayerModel<>(PlayerModel.createMesh(CubeDeformation.NONE,false).getRoot().bake(64,64),false);

    public static void transform(PoseStack pose, Vec3 offset, float yaw, float scale) {
        pose.translate(offset.x,offset.y,offset.z);
        pose.mulPose(Axis.YP.rotationDegrees(180-yaw));
        float s=scale*PLAYER_SCALE;
        pose.scale(-s,-s,s);
        pose.translate(0,-1.501,0);
    }

    public void draw(PoseStack pose, Vec3 offset, float yaw, float partial) {
        var mc=Minecraft.getInstance();
        var player=mc.player;
        var outfit=ArmoryClient.self();
        if(player==null || outfit==null)return;
        int light=mc.getEntityRenderDispatcher().getPackedLightCoords(player,partial);
        int blood=com.myhd2.hd2mission.client.medic.FieldBodyClient.bloodLevel(player.getUUID());
        drawFor(pose,offset,yaw,player.getScale(),light,outfit,blood);
    }

    public void drawFor(PoseStack pose, Vec3 offset, float yaw, float scale, int light,
                        com.myhd2.hd2mission.armory.Outfit outfit, int blood) {
        if (outfit == null) return;
        var mc = Minecraft.getInstance();
        pose.pushPose();
        try {
            transform(pose, offset, yaw, scale);
            var buffers = mc.renderBuffers().bufferSource();
            ArmorStandModel.drawPosed(pose, buffers, light, outfit.helmet(), outfit.armor(), model);
            if (blood > 0) {
                ArmorStandModel.drawPosedBlood(pose, buffers, light, outfit.helmet(), outfit.armor(), model, 0f, blood);
                var rt = ArmorStandModel.bloodRenderType(blood);
                if (rt != null) buffers.endBatch(rt);
            }
        } finally {
            pose.popPose();
        }
    }
}
