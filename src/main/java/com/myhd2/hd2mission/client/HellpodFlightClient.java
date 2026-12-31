package com.myhd2.hd2mission.client;

import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.entity.HellpodEntity;
import com.myhd2.hd2mission.network.HellpodSteeringPayload;
import net.minecraft.Util;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/** Client controls only intent and view presentation. All movement is server-authoritative. */
@EventBusSubscriber(modid = HD2Mission.MOD_ID, value = Dist.CLIENT)
public final class HellpodFlightClient {
    private static long fadeStartMs;
    private static long fadeDurationMs;
    private static final Object CAMERA_TOKEN = new Object();
    private static boolean inPodCamera;
    private static boolean previousCamera;
    private static int lastMask = -1;
    private static float lastSentYaw;
    private static long lastSteerSentAt = Long.MIN_VALUE;
    private static float cameraYaw;
    private static boolean hasCameraYaw;
    private HellpodFlightClient() {}

    /** Seamless single crossfade from full-black LaunchCinema tail (alpha 255 -> 0 over 260ms). */
    public static void reveal() {
        fadeStartMs = Util.getMillis();
        fadeDurationMs = 260L;
    }

    @SubscribeEvent
    public static void onTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) {
            if (previousCamera) {
                com.myhd2.hd2core.client.camera.ClientCameraArbiter.popCameraType(CAMERA_TOKEN);
                previousCamera = false;
            }
            inPodCamera = false;
            fadeDurationMs = 0L;
            lastMask = -1;
            return;
        }
        boolean nowPod = mc.getCameraEntity() instanceof HellpodEntity;
        if (nowPod != inPodCamera) {
            // Do not fire a redundant mid-cinema darken while LaunchCinema already covers the screen;
            // LaunchClient.frame() hands off seamlessly via reveal().
            if (!com.myhd2.hd2mission.client.launch.LaunchClient.departing()) {
                fadeStartMs = Util.getMillis();
                fadeDurationMs = 450L;
            }
            if (nowPod) {
                previousCamera = true;
                com.myhd2.hd2core.client.camera.ClientCameraArbiter.pushCameraType(CAMERA_TOKEN, CameraType.THIRD_PERSON_BACK);
            } else if (previousCamera) {
                com.myhd2.hd2core.client.camera.ClientCameraArbiter.popCameraType(CAMERA_TOKEN);
                previousCamera = false;
            }
            inPodCamera = nowPod;
            lastMask = -1;
            hasCameraYaw = false;
        }
        if (!nowPod || !(mc.getCameraEntity() instanceof HellpodEntity pod)
                || !pod.podState().descending()) return;
        int mask = 0;
        if (mc.options.keyUp.isDown()) mask |= 1;
        if (mc.options.keyDown.isDown()) mask |= 2;
        if (mc.options.keyLeft.isDown()) mask |= 4;
        if (mc.options.keyRight.isDown()) mask |= 8;
        // Send the actual top-down camera yaw (pod orientation), NOT mc.player.getYRot(),
        // which stays frozen at whatever direction the player faced before entering the pod.
        float sendYaw = hasCameraYaw ? cameraYaw : pod.getYRot();
        long now = mc.level.getGameTime();
        boolean keepaliveDue = lastSteerSentAt == Long.MIN_VALUE || now - lastSteerSentAt >= 4;
        boolean yawChanged = mask != 0
                && Math.abs(net.minecraft.util.Mth.wrapDegrees(sendYaw - lastSentYaw)) > 1.0F;
        if (mask != lastMask || yawChanged || (mask != 0 && keepaliveDue)) {
            PacketDistributor.sendToServer(new HellpodSteeringPayload(mask, sendYaw));
            lastMask = mask;
            lastSentYaw = sendYaw;
            lastSteerSentAt = now;
        }
    }

    @SubscribeEvent
    public static void onComputeCameraAngles(ViewportEvent.ComputeCameraAngles event) {
        // 2026-11-29 实机反馈：-90° 实测呈现为仰视（从下往上），翻转成 +90° 俯视。
        // 下降期间强制俯视，HD2 原版同款：从头顶往下看舱下坠。
        Minecraft mc = Minecraft.getInstance();
        if (mc.getCameraEntity() instanceof HellpodEntity pod && pod.podState().descending()) {
            cameraYaw = event.getYaw();
            hasCameraYaw = true;
            event.setPitch(90.0F);
        }
    }

    @SubscribeEvent
    public static void onRenderGui(RenderGuiEvent.Post event) {
        if (fadeDurationMs <= 0L) return;
        long elapsed = Util.getMillis() - fadeStartMs;
        if (elapsed >= fadeDurationMs) {
            fadeDurationMs = 0L;
            return;
        }
        float t = Math.clamp(1.0F - elapsed / (float) fadeDurationMs, 0.0F, 1.0F);
        float smooth = t * t * (3.0F - 2.0F * t);
        int alpha = Math.round(255.0F * smooth);
        if (alpha <= 0) return;
        Minecraft mc = Minecraft.getInstance();
        int w = mc.getWindow().getGuiScaledWidth();
        int h = mc.getWindow().getGuiScaledHeight();
        event.getGuiGraphics().fill(0, 0, w, h, (alpha << 24));
    }
}
