package com.myhd2.hd2mission.client.cape;

import com.mojang.blaze3d.vertex.PoseStack;
import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.client.armory.YsmCompatFacade;
import net.minecraft.world.entity.player.Player;

import java.util.Map;

/**
 * Client-only adapter for YSM 2.6.5 via {@link YsmCompatFacade}. Uses the shared public player
 * attachment and pose handles. No YSM class in a field descriptor or mixin target.
 */
final class YsmShoulders {
    private static final String[] CHAIN = YsmCompatFacade.SHOULDER_CHAIN;
    private static boolean failed;
    // Keep only numeric IDs, never the player's model, native buffers or bones.
    private final Object[] keys = new Object[CHAIN.length];
    private final PoseStack pose = new PoseStack();
    private final float[] matrix = new float[16];

    // AFTER_ENTITIES sees the final animated pose, including blended animation
    // transitions. Sampling the clip JSON would miss blends and other overlays.
    float[] sample(Player player) {
        if (!YsmCompatFacade.available() || failed) return null;
        try {
            Object attachment = YsmCompatFacade.attachment(player);
            if (attachment == null) return null;
            Object rig = YsmCompatFacade.rig(attachment);
            if (rig == null) return null;
            Map<?, ?> bones = YsmCompatFacade.bones(rig);
            if (bones == null || bones.isEmpty()) return null;
            pose.setIdentity();
            pose.translate(0, .01f, 0); // YSM's model-space origin after getScale() and body yaw
            // Translates to each pivot, rotates ZYX, scales, then translates back.
            if (!YsmCompatFacade.applyChainTransforms(pose, bones, CHAIN, keys)) return null;
            var transform = pose.last().pose();
            if (!transform.isFinite() || transform.determinant3x3() < .01f) return null;
            return transform.get(matrix);
        } catch (ReflectiveOperationException | LinkageError | ClassCastException e) {
            failed = true;
            HD2Mission.logger().warn("[Cape] YSM pose read failed, using body pose", e);
            return null;
        }
    }
}
