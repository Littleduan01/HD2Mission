package com.myhd2.hd2mission.client;

import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.entity.HellpodEntity;
import com.myhd2.hd2mission.network.SpectateSwitchPayload;
import com.myhd2.hd2mission.network.SquadNudgePayload;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 *  #5: while the server has us spectating squadmates (waiting for a
 * reinforcement), A/D steps to the previous/next living teammate and Space nudges them.
 * Edge-triggered (not per tick) so one press is one packet. Only the server knows the
 * waiting state, sent by the server when the teammate controls become available.
 */
@EventBusSubscriber(modid = HD2Mission.MOD_ID, value = Dist.CLIENT)
public final class MissionSpectateClient {
    private static boolean active;
    private static boolean leftWasDown;
    private static boolean rightWasDown;
    private static boolean jumpWasDown;
    private static long lastNudgeAt;
    private static final long NUDGE_COOLDOWN_MS = 2000L;
    private MissionSpectateClient() {}

    /** Called from the WaitingSpectatePayload handler on the render thread. */
    public static void onWaitingSpectate(boolean nowActive) {
        active = nowActive;
        if (!active) {
            leftWasDown = rightWasDown = jumpWasDown = false;
        }
    }

    @SubscribeEvent
    public static void onTick(ClientTickEvent.Post event) {
        if (!active) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.options == null) {
            active = false;
            return;
        }
        boolean left = mc.options.keyLeft.isDown();
        boolean right = mc.options.keyRight.isDown();
        boolean jump = mc.options.keyJump.isDown();
        // Flight steering also uses A/D. Keep the key history during flight so a held key is
        // not read as a fresh spectator input if an aborted drop returns to waiting.
        if (mc.player.isSpectator() && !(mc.getCameraEntity() instanceof HellpodEntity)) {
            if (left && !leftWasDown) {
                PacketDistributor.sendToServer(new SpectateSwitchPayload(-1));
            }
            if (right && !rightWasDown) {
                PacketDistributor.sendToServer(new SpectateSwitchPayload(1));
            }
            long now = System.currentTimeMillis();
            if (jump && !jumpWasDown && now - lastNudgeAt >= NUDGE_COOLDOWN_MS) {
                PacketDistributor.sendToServer(new SquadNudgePayload());
                lastNudgeAt = now;
            }
        }
        leftWasDown = left;
        rightWasDown = right;
        jumpWasDown = jump;
    }
}
