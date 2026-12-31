package com.myhd2.hd2mission.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.core.EvacCountdownState;
import com.myhd2.hd2mission.core.EvacCountdownState.Mode;
import com.myhd2.hd2mission.core.EvacPanelSequence;
import com.myhd2.hd2mission.core.EvacPanelGeometry;
import com.myhd2.hd2mission.network.EvacPanelAim;
import com.myhd2.hd2mission.network.EvacPanelInputPayload;
import com.myhd2.hd2mission.network.EvacPanelStatePayload;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.MovementInputUpdateEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.joml.Matrix4f;
import org.lwjgl.glfw.GLFW;

/** Scoped WASD input and in-world display of the server's evacuation panel. */
@EventBusSubscriber(modid = HD2Mission.MOD_ID, value = Dist.CLIENT)
public final class EvacPanelClient {
    private static final int MAX_SNAPSHOT_AGE = 24;
    private static final int ERROR_WAVE_LENGTH = 12;
    private static final String[] ARROWS = {"↑", "←", "↓", "→"};
    private static final Vec3 UP = new Vec3(0, 1, 0);
    private static final float PIXEL = 0.011F;
    private static final float CODE_SPACING = 9F;
    private static final float SCREEN_HALF_WIDTH = 0.31F;
    private static final float SCREEN_HALF_HEIGHT = 0.17F;
    private static final int LIGHT = 0x00F000F0;

    private static ResourceKey<Level> dimension;
    private static Vec3 available;
    private static int availableAt;
    private static EvacPanelStatePayload active;
    private static int activeAt;
    private static int tick;

    private EvacPanelClient() {}

    public static void accept(EvacPanelStatePayload packet) {
        Minecraft minecraft = Minecraft.getInstance();
        updateWorld(minecraft);
        if (minecraft.level == null) return;
        switch (packet.kind()) {
            case EvacPanelStatePayload.AVAILABLE -> {
                available = packet.center();
                availableAt = tick;
            }
            case EvacPanelStatePayload.ACTIVE -> {
                active = packet;
                activeAt = tick;
            }
            case EvacPanelStatePayload.CLOSED -> {
                if (active != null && active.sessionId() == packet.sessionId()) active = null;
                if (packet.center().equals(available)) available = null;
            }
            default -> { }
        }
    }

    /** Returns true only when the physical key belongs to the current panel context. */
    public static boolean key(int key, int action) {
        return key(key, 0, action);
    }

    public static boolean key(int key, int scan, int action) {
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.screen != null) return false;
        updateWorld(minecraft);

        boolean operating = ownsEvac(player);
        if (!operating && hasRadar() && Radar.key(player, key, scan, action)) return true;
        if (com.myhd2.hd2mission.client.input.ClientInputRouter.interactMatches(key, scan)) {
            if (!operating && (available == null || !aiming(player, available))) return false;
            if (action == GLFW.GLFW_PRESS) {
                PacketDistributor.sendToServer(operating
                        ? new EvacPanelInputPayload(EvacPanelInputPayload.CLOSE, active.sessionId())
                        : new EvacPanelInputPayload(net.minecraft.client.gui.screens.Screen.hasShiftDown()
                                ? EvacPanelInputPayload.OPEN_LONG : EvacPanelInputPayload.OPEN, 0));
            }
            return true;
        }

        int direction = switch (key) {
            case GLFW.GLFW_KEY_W -> 0;
            case GLFW.GLFW_KEY_A -> 1;
            case GLFW.GLFW_KEY_S -> 2;
            case GLFW.GLFW_KEY_D -> 3;
            default -> -1;
        };
        if (!operating || direction < 0) return false;
        if (action == GLFW.GLFW_PRESS) {
            PacketDistributor.sendToServer(new EvacPanelInputPayload(direction, active.sessionId()));
        }
        return true;
    }

    private static boolean aiming(LocalPlayer player, Vec3 center) {
        return tick - availableAt <= MAX_SNAPSHOT_AGE && EvacPanelAim.matches(player, center);
    }

    private static boolean hasRadar() {
        return net.neoforged.fml.ModList.get().isLoaded("hd2objectives");
    }

    private static final class Radar {
        static boolean key(LocalPlayer p, int key, int scan, int action) {
            return com.myhd2.hd2objectives.client.RadarPanelClient.key(p, key, scan, action);
        }
        static boolean owns(LocalPlayer p) {
            return com.myhd2.hd2objectives.client.RadarPanelClient.owns(p);
        }
        static Vec3 target(LivingEntity actor, float partial) {
            return com.myhd2.hd2objectives.client.RadarPanelClient.handTarget(actor, partial);
        }
    }

    public static boolean ownsPanel(LocalPlayer player) {
        return player != null && (ownsEvac(player) || hasRadar() && Radar.owns(player));
    }

    private static boolean ownsEvac(LocalPlayer player) {
        return active != null && player.level().dimension() == dimension && tick - activeAt <= MAX_SNAPSHOT_AGE && player.isAlive()
                && !player.isSpectator() && player.getUUID().equals(active.operator())
                && EvacPanelAim.canOperate(player, active.center());
    }

    @SubscribeEvent
    public static void onMovement(MovementInputUpdateEvent event) {
        // Keeps shiftKeyDown untouched (ClientInputRouter.evacPanelMovementLock excludes SHIFT).
        if (!(event.getEntity() instanceof LocalPlayer player)
                || com.myhd2.hd2mission.client.input.ClientInputRouter.evacPanelMovementLock(ownsPanel(player)) == 0) return;
        var input = event.getInput();
        input.forwardImpulse = 0;
        input.leftImpulse = 0;
        input.up = false;
        input.down = false;
        input.left = false;
        input.right = false;
        input.jumping = false;
    }

    @SubscribeEvent
    public static void onTick(ClientTickEvent.Post event) {
        tick++;
        Minecraft minecraft = Minecraft.getInstance();
        updateWorld(minecraft);
        if (active != null && tick - activeAt > MAX_SNAPSHOT_AGE) active = null;
        if (available != null && tick - availableAt > MAX_SNAPSHOT_AGE) available = null;
        if (minecraft.player != null && ownsPanel(minecraft.player)) {
            minecraft.options.keyUp.setDown(false);
            minecraft.options.keyDown.setDown(false);
            minecraft.options.keyLeft.setDown(false);
            minecraft.options.keyRight.setDown(false);
        }
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        dimension = null;
        available = null;
        active = null;
    }

    private static void updateWorld(Minecraft minecraft) {
        ResourceKey<Level> next = minecraft.level == null ? null : minecraft.level.dimension();
        if (dimension == next) return;
        dimension = next;
        available = null;
        active = null;
    }

    @SubscribeEvent
    public static void onRender(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        Minecraft minecraft = Minecraft.getInstance();
        Vec3 camera = event.getCamera().getPosition();
        var poses = event.getPoseStack();
        var buffer = minecraft.renderBuffers().bufferSource();

        if (active != null) {
            Vec3 center = active.center();
            if (center == null || center.distanceToSqr(camera) > 32 * 32 || camera.z <= center.z) return;
            poses.pushPose();
            poses.translate(center.x - camera.x, center.y - camera.y, center.z - camera.z);
            poses.translate(0, 0, 0.002);
            solid(poses.last().pose(), buffer, SCREEN_HALF_WIDTH, SCREEN_HALF_HEIGHT, 0xFF000000);
            // Text belongs in front of its own background and behind scenery in front of the panel.
            poses.translate(0, 0, 0.001);
            poses.scale(PIXEL, -PIXEL, PIXEL);
            int age = tick - activeAt;
            int red = active.failureTicks() - age;
            float shake = red > 0 ? (float) (Math.sin((ERROR_WAVE_LENGTH - red) * 2.4) * red / 6.0) : 0;
            for (int i = 0; i < EvacPanelSequence.LENGTH; i++) {
                int direction = EvacPanelSequence.directionAt(active.sequence(), i);
                int color = red > 0 ? 0xFFFF4242 : i < active.progress() ? 0xFFFFDD40 : 0xFFFFFFFF;
                draw(minecraft.font, poses.last().pose(), buffer, ARROWS[direction], (i - 2) * CODE_SPACING + shake, -4, color);
            }
            poses.popPose();
            buffer.endBatch();
            return;
        }

        boolean rendered = false;
        Vec3 screenCenter = EvacCountdownClient.screenCenter();
        EvacCountdownState countdown = EvacCountdownClient.currentState();
        if (screenCenter != null && countdown != null
                && screenCenter.distanceToSqr(camera) <= 32 * 32 && camera.z > screenCenter.z) {
            renderCountdownScreen(minecraft.font, poses, buffer, camera, screenCenter,
                    countdown, EvacCountdownClient.remainingTicks());
            rendered = true;
        }

        if (available != null && available.distanceToSqr(camera) <= 32 * 32
                && minecraft.player != null && EvacPanelAim.canSeePrompt(minecraft.player, available)) {
            poses.pushPose();
            poses.translate(available.x - camera.x, available.y - camera.y, available.z - camera.z);
            poses.translate(EvacPanelGeometry.PROMPT_X, EvacPanelGeometry.PROMPT_Y, EvacPanelGeometry.PROMPT_Z);
            poses.mulPose(event.getCamera().rotation());
            solid(poses.last().pose(), buffer, EvacPanelGeometry.PROMPT_HALF_SIZE,
                    EvacPanelGeometry.PROMPT_HALF_SIZE, 0xFFFFFFFF);
            poses.translate(0, 0, 0.001);
            poses.scale(PIXEL, -PIXEL, PIXEL);
            String interactLabel = com.myhd2.hd2mission.client.input.ClientInputRouter.interactLabel();
            draw(minecraft.font, poses.last().pose(), buffer, interactLabel, 0, -4, 0xFF000000);
            if (aiming(minecraft.player, available)) {
                drawScaled(minecraft.font, poses, buffer,
                        com.myhd2.hd2mission.client.input.ClientInputRouter.evacShortPrompt(interactLabel), 0, -30, .8F, 0xFFFFFFFF);
                drawScaled(minecraft.font, poses, buffer,
                        com.myhd2.hd2mission.client.input.ClientInputRouter.evacLongPrompt(interactLabel), 0, -20, .8F, 0xFFFFDD40);
            }
            poses.popPose();
            rendered = true;
        }
        if (rendered) buffer.endBatch();
    }

    /** Displays the exact top-of-screen synchronized extraction countdown on the beacon's physical 3D screen. */
    private static void renderCountdownScreen(Font font, PoseStack poses, MultiBufferSource.BufferSource buffer,
                                              Vec3 camera, Vec3 center, EvacCountdownState state, int remainingTicks) {
        Mode mode = state.mode();
        boolean urgent = mode == Mode.ABSENCE_WARNING || mode == Mode.ABORTED
                || (state.hasPrimaryClock() && EvacCountdownState.displaySeconds(remainingTicks) <= 10);
        float pulse = urgent ? (0.72F + 0.28F * (float) Math.sin(Util.getMillis() * 0.012D)) : 1.0F;
        int accentRgb = switch (mode) {
            case ABSENCE_WARNING, ABORTED -> 0xFF4448;
            case BOARDING_READY, BOARDING_COUNTDOWN -> 0xFFD23F;
            default -> 0x4AD8FF;
        };
        int bgColor = (mode == Mode.ABSENCE_WARNING || mode == Mode.ABORTED) ? 0xFF200608 : 0xFF060C12;
        int accentColor = scaleRgb(accentRgb, pulse);
        int solidAccent = 0xFF000000 | accentRgb;

        poses.pushPose();
        poses.translate(center.x - camera.x, center.y - camera.y, center.z - camera.z);

        // Backing plate
        poses.translate(0, 0, 0.002);
        solid(poses.last().pose(), buffer, SCREEN_HALF_WIDTH, SCREEN_HALF_HEIGHT, bgColor);

        // Top LED accent bar and bottom progress track
        poses.translate(0, 0, 0.001);
        var quad = buffer.getBuffer(RenderType.debugQuads());
        Matrix4f barMatrix = poses.last().pose();
        rect(quad, barMatrix, -0.305F, 0.152F, 0.305F, 0.165F, accentColor);
        rect(quad, barMatrix, -0.285F, -0.160F, 0.285F, -0.136F, 0xFF1A2530);
        float fillX1 = -0.285F + 0.570F * state.progress(remainingTicks);
        if (fillX1 > -0.285F) {
            rect(quad, barMatrix, -0.285F, -0.160F, fillX1, -0.136F, solidAccent);
        }
        buffer.endBatch(RenderType.debugQuads());

        // Self-lit screen text centered inside the 56x31 px virtual terminal surface
        poses.translate(0, 0, 0.001);
        poses.scale(PIXEL, -PIXEL, PIXEL);
        int titleColor = (mode == Mode.ABSENCE_WARNING || mode == Mode.ABORTED) ? 0xFFFFD6D6
                : (mode == Mode.BOARDING_READY || mode == Mode.BOARDING_COUNTDOWN) ? 0xFFFFE680 : 0xFFDDF6FF;
        if (state.hasPrimaryClock()) {
            String clock = EvacCountdownState.formatClock(remainingTicks);
            int clockColor = urgent ? scaleRgb(0xFFE866, Math.max(0.82F, pulse)) : 0xFFF4FAFF;
            String secondary = state.screenSecondaryLabel();
            if (!secondary.isEmpty()) {
                drawScaled(font, poses, buffer, state.screenTitle(), 0, -12.0F, 0.68F, titleColor);
                drawScaled(font, poses, buffer, clock, 0, -5.6F, 1.22F, clockColor);
                drawScaled(font, poses, buffer, secondary, 0, 5.8F, 0.56F, 0xFFFFB86C);
            } else {
                drawScaled(font, poses, buffer, state.screenTitle(), 0, -11.4F, 0.68F, titleColor);
                drawScaled(font, poses, buffer, clock, 0, -3.8F, 1.45F, clockColor);
            }
        } else {
            drawScaled(font, poses, buffer, state.screenTitle(), 0, -4.5F, 0.90F, titleColor);
        }
        poses.popPose();
    }

    private static void solid(Matrix4f matrix, MultiBufferSource.BufferSource buffer, float halfWidth,
                              float halfHeight, int color) {
        rect(buffer.getBuffer(RenderType.debugQuads()), matrix, -halfWidth, -halfHeight, halfWidth, halfHeight, color);
        buffer.endBatch(RenderType.debugQuads());
    }

    private static void rect(com.mojang.blaze3d.vertex.VertexConsumer quad, Matrix4f matrix,
                             float x0, float y0, float x1, float y1, int color) {
        quad.addVertex(matrix, x0, y0, 0).setColor(color);
        quad.addVertex(matrix, x1, y0, 0).setColor(color);
        quad.addVertex(matrix, x1, y1, 0).setColor(color);
        quad.addVertex(matrix, x0, y1, 0).setColor(color);
    }

    private static int scaleRgb(int rgb, float factor) {
        int r = Math.clamp(Math.round(((rgb >> 16) & 0xFF) * factor), 0, 255);
        int g = Math.clamp(Math.round(((rgb >> 8) & 0xFF) * factor), 0, 255);
        int b = Math.clamp(Math.round((rgb & 0xFF) * factor), 0, 255);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    private static void draw(Font font, Matrix4f matrix, MultiBufferSource buffer, String text,
                             float x, float y, int color) {
        font.drawInBatch(text, x - font.width(text) / 2F, y, color, false, matrix, buffer,
                Font.DisplayMode.NORMAL, 0, LIGHT);
    }

    private static void drawScaled(Font font, PoseStack poses, MultiBufferSource buffer,
                                   String text, float x, float y, float scale, int color) {
        if (text.isEmpty()) return;
        poses.pushPose();
        poses.translate(x, y, 0);
        poses.scale(scale, scale, 1.0F);
        font.drawInBatch(text, -font.width(text) / 2F, 0, color, false, poses.last().pose(), buffer,
                Font.DisplayMode.NORMAL, 0, LIGHT);
        poses.popPose();
    }

    /** First-person offset of the reaching hand in the player's view space. */
    public static Vec3 handOffset(LocalPlayer player, float partialTick) {
        boolean evac = ownsEvac(player);
        Vec3 target = evac ? handTarget(partialTick) : hasRadar() ? Radar.target(player, partialTick) : null;
        if (target == null) return null;

        Vec3 forward = player.getViewVector(partialTick);
        Vec3 right = forward.cross(UP).normalize();
        Vec3 up = right.cross(forward).normalize();
        Vec3 offset = target.subtract(player.getEyePosition(partialTick));
        return new Vec3(Mth.clamp(offset.dot(right), -0.48, 0.48),
                Mth.clamp(offset.dot(up), -0.48, 0.48), evac ? -0.12 * reachWeight(partialTick) : -.08);
    }

    /** Driven by packets to tracking clients, including observers without control of the panel. */
    public static void pose(LivingEntity player, PlayerModel<?> model) {
        if (!player.isAlive()) return;
        boolean evac = active != null && player.level().dimension() == dimension && tick - activeAt <= MAX_SNAPSHOT_AGE
                && player.getUUID().equals(active.operator());
        Vec3 target = evac ? handTarget(0) : hasRadar() ? Radar.target(player, 0) : null;
        if (target == null) return;
        Minecraft minecraft = Minecraft.getInstance();
        if (player == minecraft.player && minecraft.options.getCameraType().isFirstPerson()) return;

        boolean rightHand = player.getMainArm() == HumanoidArm.RIGHT;
        double yaw = Math.toRadians(player.yBodyRot);
        Vec3 forward = new Vec3(-Math.sin(yaw), 0, Math.cos(yaw));
        Vec3 right = new Vec3(-Math.cos(yaw), 0, -Math.sin(yaw));
        Vec3 shoulder = player.position().add(right.scale(rightHand ? 0.30 : -0.30))
                .add(0, player.getEyeHeight() - 0.28, 0);
        Vec3 towardPanel = target.subtract(shoulder).normalize();
        double localX = -towardPanel.dot(right);
        double localY = -towardPanel.y;
        double localZ = -towardPanel.dot(forward);
        var arm = rightHand ? model.rightArm : model.leftArm;
        arm.xRot = (float) Math.asin(Mth.clamp(localZ, -1, 1));
        arm.yRot = 0;
        arm.zRot = (float) Math.atan2(-localX, localY);
        (rightHand ? model.rightSleeve : model.leftSleeve).copyFrom(arm);
    }

    private static Vec3 handTarget(float partialTick) {
        double shift = 0.14 * reachWeight(partialTick);
        return switch (active.gesture()) {
            case 0 -> active.center().add(0, shift, 0);
            case 1 -> active.center().add(-shift, 0, 0);
            case 2 -> active.center().add(0, -shift, 0);
            case 3 -> active.center().add(shift, 0, 0);
            default -> active.center();
        };
    }

    private static double reachWeight(float partialTick) {
        float remaining = active.gestureTicks() - (tick - activeAt) - partialTick;
        return Math.sin(Math.PI * Mth.clamp(remaining / 8F, 0, 1));
    }
}
