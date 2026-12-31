package com.myhd2.hd2mission.launch;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** R3.1 mount order, from port outboard to starboard outboard, in deck coordinates. */
public final class Bays {
    private static final Vec3[] CENTERS = {
        new Vec3(30.466,74.168,16.428), new Vec3(35.492,74.168,12.910),
        new Vec3(49.534,74.168,12.890), new Vec3(54.570,74.168,16.416)
    };
    private Bays() {}
    public static Vec3 center(int bay) { return CENTERS[bay]; }
    public static Vec3 front(int bay) {
        double a = Math.toRadians(bay < 2 ? 35 : -35);
        return new Vec3(Math.sin(a),0,Math.cos(a));
    }

    public static int near(Player p) {
        if (p == null || !p.level().dimension().location().getPath().startsWith("hd2deck_r31_")
                || !p.isAlive() || p.isPassenger() || p.isSpectator() || !p.onGround()
                || p.getY() < 73.85 || p.getY() > 75.2) return -1;
        int best = -1;
        double distance = 4.15 * 4.15;
        for (int i = 0; i < 4; i++) {
            Vec3 from = p.position().subtract(center(i));
            double along = from.dot(front(i)), d = from.horizontalDistanceSqr();
            if (along < 1.85 || d > distance || d - along*along > 1.65 * 1.65) continue;
            var anchor = BlockPos.containing(center(i).add(0,-1,0));
            if (!p.level().getBlockState(anchor).is(Blocks.BARRIER)) continue;
            if (p.level().clip(new ClipContext(p.getEyePosition(), center(i).add(0,1.5,0),
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p)).getType() != HitResult.Type.MISS) continue;
            distance = d;
            best = i;
        }
        return best;
    }
}
