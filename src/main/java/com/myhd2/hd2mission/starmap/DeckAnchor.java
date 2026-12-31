package com.myhd2.hd2mission.starmap;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Identical eye ray and obstruction checks for the prompt and the server's authority. */
public final class DeckAnchor {
    private static final BlockPos PEDESTAL = new BlockPos(42, 73, 26);

    public static boolean matches(Player player, boolean requireAim) {
        if (!player.isAlive() || player.isSpectator() || player.isPassenger()
                || !DeckGeometry.standing(player.position())
                || !player.level().dimension().location().getPath().startsWith("hd2deck_r31_")
                || !player.level().getBlockState(PEDESTAL).is(Blocks.BARRIER)) return false;
        Vec3 eye = player.getEyePosition();
        Vec3 look = player.getLookAngle();
        for (var panel : DeckGeometry.PANELS) {
            Vec3 point = panel.hit(eye, look, requireAim);
            if (point != null && player.level().clip(new ClipContext(eye, point, ClipContext.Block.COLLIDER,
                    ClipContext.Fluid.NONE, player)).getType() == HitResult.Type.MISS) return true;
        }
        return false;
    }

    private DeckAnchor() {}
}
