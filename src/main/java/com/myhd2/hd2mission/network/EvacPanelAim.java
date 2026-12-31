package com.myhd2.hd2mission.network;

import com.myhd2.hd2mission.core.EvacPanelGeometry;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Crosshair and block-visibility checks for the panel and its viewer-facing E cue. */
public final class EvacPanelAim {
    private EvacPanelAim() {}

    public static boolean canSeePrompt(Player player, Vec3 center) {
        Vec3 offset = player.getEyePosition().subtract(center);
        double reach = EvacPanelGeometry.PROMPT_REACH;
        return EvacPanelGeometry.distanceToScreenSqr(offset.x, offset.y, offset.z) <= reach * reach;
    }

    /** An operator may look aside, but must stay within reach of the same panel. */
    public static boolean canOperate(Player player, Vec3 center) {
        Vec3 offset = player.getEyePosition().subtract(center);
        double reach = EvacPanelGeometry.OPERATING_REACH;
        return offset.z > 0 && EvacPanelGeometry.distanceToScreenSqr(offset.x, offset.y, offset.z) <= reach * reach;
    }

    public static boolean matches(Player player, Vec3 center) {
        Vec3 eye = player.getEyePosition();
        Vec3 offset = eye.subtract(center);
        Vec3 look = player.getLookAngle();
        double reach = EvacPanelGeometry.interactionDistance(offset.x, offset.y, offset.z, look.x, look.y, look.z);
        if (Double.isNaN(reach)) return false;
        Vec3 hit = eye.add(look.scale(reach));
        return player.level().clip(new ClipContext(eye, hit, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, player)).getType() != HitResult.Type.BLOCK;
    }
}
