package com.myhd2.hd2mission.client.cape;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.client.SupplyPackClient;
import com.myhd2.hd2mission.client.SupplyPackRenderer;
import com.myhd2.hd2mission.client.armory.ArmoryClient;
import com.myhd2.hd2mission.client.armory.SupplyPackActor;
import net.minecraft.world.entity.Entity;
import org.joml.Matrix4f;
import com.myhd2.hd2mission.client.launch.BoardingScene;
import com.myhd2.hd2mission.client.starmap.StarCamera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static com.myhd2.hd2mission.client.cape.CapeCloth.*;

/** Draw independently of PlayerRenderer. YSM can replace or cancel that renderer. */
@EventBusSubscriber(modid = HD2Mission.MOD_ID, value = Dist.CLIENT)
public final class CapeRenderer {
    private static final RenderType GOLD = material("gold");
    private static final RenderType GREEN = material("green");
    private static final RenderType[] GOLD_BLOOD = {
            material("gold_blood_1"), material("gold_blood_2"), material("gold_blood_3")
    };
    private static final RenderType[] GREEN_BLOOD = {
            material("green_blood_1"), material("green_blood_2"), material("green_blood_3")
    };
    private static final RenderType[] MATERIALS = {
            GOLD, GREEN,
            GOLD_BLOOD[0], GOLD_BLOOD[1], GOLD_BLOOD[2],
            GREEN_BLOOD[0], GREEN_BLOOD[1], GREEN_BLOOD[2]
    };
    private static final int RANGE = 40, LIMIT = 24;
    private static final Map<UUID, State> TRACKED = new HashMap<>();
    private static int levelId, frame;

    private CapeRenderer() {}

    private static RenderType material(String name) {
        return RenderType.entityCutoutNoCull(ResourceLocation.fromNamespaceAndPath(
                HD2Mission.MOD_ID, "textures/cape/" + name + ".png"));
    }

    private static final class State {
        final CapeCloth cloth = new CapeCloth();
        final CapeMount mount = new CapeMount();
        final YsmShoulders shoulders = new YsmShoulders();
        int seen;
        RenderType material;
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        TRACKED.clear();
    }

    private static RenderType selected(String cape) {
        return switch (cape) {
            case "gold" -> GOLD;
            case "green" -> GREEN;
            default -> null;
        };
    }

    public static RenderType capeMaterial(String cape, int bloodLevel) {
        RenderType base = selected(cape);
        return base == null ? null : MATERIALS[materialIndex(base, bloodLevel)];
    }

    /** One cloth per boarding shot, rooted on the animated pilot rather than the stationary player. */
    public static final class Boarding {
        private final CapeCloth cloth = new CapeCloth();
        private final CapeMount mount = new CapeMount();

        public void step(double x, double y, double z, float yaw, float scale) {
            cloth.tick(x, y, z, Math.toRadians(yaw), scale, false);
        }

        public void render(PoseStack poses, net.minecraft.world.phys.Vec3 offset,
                           float yaw, float scale, float fraction, int light, String cape) {
            RenderType base = selected(cape);
            if (base == null) return;
            var player = Minecraft.getInstance().player;
            int blood = player == null ? 0 : com.myhd2.hd2mission.client.medic.FieldBodyClient.bloodLevel(player.getUUID());
            RenderType type = MATERIALS[materialIndex(base, blood)];
            var buffers = Minecraft.getInstance().renderBuffers().bufferSource();
            poses.pushPose();
            try {
                poses.translate(offset.x, offset.y, offset.z);
                poses.mulPose(Axis.YP.rotationDegrees(180 - yaw));
                poses.scale(scale,scale,scale);
                mount.update(cloth, fraction, null);
                draw(mount, poses.last(), buffers.getBuffer(type), light);
                buffers.endBatch(type);
            } finally {
                poses.popPose();
            }
        }
    }

    private static boolean track(AbstractClientPlayer player) {
        if (!player.isAlive() || player.isSpectator() || player.isInvisible() || player.isSleeping()
                || player.isVisuallySwimming() || player.isFallFlying()
                || com.myhd2.hd2mission.client.armory.RagdollYsmRenderer.isRagdolled(player)) return false;
        var outfit = ArmoryClient.outfit(player.getUUID());
        RenderType type = outfit == null ? null : selected(outfit.cape());
        if (type == null && SupplyPackClient.boxes(player) < 0) return false;
        State state = TRACKED.computeIfAbsent(player.getUUID(), unused -> new State());
        state.seen = frame;
        state.material = type;
        double heading = StarCamera.posed(player) ? Math.toRadians(StarCamera.bodyYaw(1f))
                : state.mount.heading(player.yBodyRot);
        state.cloth.tick(player.getX(), player.getY(), player.getZ(), heading,
                player.getScale(), player.isCrouching());
        return true;
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        int next = System.identityHashCode(mc.level);
        if (levelId != next || mc.player == null) TRACKED.clear();
        levelId = next;
        if (mc.player == null || mc.level == null || mc.isPaused()) return;
        frame++;
        int count = track(mc.player) ? 1 : 0;
        for (AbstractClientPlayer player : mc.level.players()) {
            if (count >= LIMIT) break;
            if (player != mc.player && player.distanceToSqr(mc.player) < RANGE * RANGE && track(player)) count++;
        }
        TRACKED.values().removeIf(state -> state.seen != frame);
    }

    /** Never suppress a player outside the tracked render set (distance, cap or world change). */
    public static boolean takingSupply(Entity entity) {
        return entity instanceof AbstractClientPlayer player && TRACKED.containsKey(player.getUUID())
                && levelId == System.identityHashCode(player.level()) && SupplyPackActor.posed(player);
    }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES || TRACKED.isEmpty()) return;
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || levelId != System.identityHashCode(mc.level)) return;
        var camera = event.getCamera();
        var eye = camera.getPosition();
        var poses = event.getPoseStack();
        var buffers = mc.renderBuffers().bufferSource();
        float t = event.getPartialTick().getGameTimeDeltaPartialTick(true);
        int usedMask = 0;
        for (AbstractClientPlayer player : mc.level.players()) {
            boolean riding = com.myhd2.hd2mission.client.HomecomingClient.riding(player);
            State state = TRACKED.get(player.getUUID());
            boolean star = StarCamera.posed(player);
            if (state == null || (!star && player == camera.getEntity() && !camera.isDetached())
                    || BoardingScene.suppresses(player) || player.isInvisibleTo(mc.player)
                    || !riding && !event.getFrustum().isVisible(player.getBoundingBox().inflate(2))) continue;
            var pos = riding ? com.myhd2.hd2mission.client.HomecomingClient.riderPosition(t) : player.getPosition(t);
            float scale = player.getScale();
            int light = mc.getEntityRenderDispatcher().getPackedLightCoords(player, t);
            poses.pushPose();
            try {
                poses.translate(pos.x - eye.x, pos.y - eye.y, pos.z - eye.z);
                float yaw = star ? StarCamera.bodyYaw(t) : Mth.rotLerp(t, player.yBodyRotO, player.yBodyRot);
                poses.mulPose(Axis.YP.rotationDegrees(180 - yaw));
                poses.scale(scale, scale, scale);
                boolean posed = com.myhd2.hd2mission.client.pose.ClientPoseArbiter.shouldSuppressCape(player);
                int boxes = SupplyPackClient.boxes(player);
                boolean taking = boxes > 0 && takingSupply(player);
                float[] torso = posed || taking ? null : state.shoulders.sample(player);
                state.mount.update(state.cloth, t, torso, boxes >= 0);
                if (boxes >= 0) {
                    poses.pushPose();
                    try {
                        if (taking) {
                            if (player.isCrouching()) poses.translate(0, -.16f, 0);
                            boxes = SupplyPackActor.draw(player, poses, buffers, light, t, boxes);
                        } else if (torso != null) {
                            poses.mulPose(new Matrix4f().set(torso));
                        } else {
                            poses.translate(0, state.cloth.y(0, t) - 1.4f, state.cloth.z(0, t) - BACK);
                        }
                        SupplyPackRenderer.renderBack(poses, buffers, light, boxes);
                    } finally { poses.popPose(); }
                }
                if (state.material != null && !com.myhd2.hd2mission.client.armory.LocalAppearance.replaced(player)) {
                    int b = com.myhd2.hd2mission.client.medic.FieldBodyClient.bloodLevel(player.getUUID());
                    int matIdx = materialIndex(state.material, b);
                    draw(state.mount, poses.last(), buffers.getBuffer(MATERIALS[matIdx]), light);
                    usedMask |= 1 << matIdx;
                }
            } finally {
                poses.popPose();
            }
        }
        for (int i = 0; i < MATERIALS.length; i++) {
            if ((usedMask & (1 << i)) != 0) buffers.endBatch(MATERIALS[i]);
        }
    }

    private static int materialIndex(RenderType base, int bloodLevel) {
        boolean isGreen = base == GREEN;
        if (bloodLevel <= 0) return isGreen ? 1 : 0;
        int tier = Math.clamp(bloodLevel - 1, 0, 2);
        return (isGreen ? 5 : 2) + tier;
    }

    private static void draw(CapeMount cloth, PoseStack.Pose pose, VertexConsumer mesh, int light) {
        // A short yoke tucks into the upper back. The simulated row sits just
        // outside the largest breastplate and would otherwise appear detached.
        for (int col = 0; col < COLS - 1; col++) {
            collar(cloth, col, pose, mesh, light, true);
            collar(cloth, col, pose, mesh, light, false);
            collar(cloth, col + 1, pose, mesh, light, false);
            collar(cloth, col + 1, pose, mesh, light, true);
        }
        for (int row = 0; row < ROWS - 1; row++) {
            for (int col = 0; col < COLS - 1; col++) {
                int i = row * COLS + col;
                float dx = cloth.x(i + 1) - cloth.x(i);
                float dy = cloth.y(i + 1) - cloth.y(i);
                float dz = cloth.z(i + 1) - cloth.z(i);
                float ax = cloth.x(i + COLS) - cloth.x(i);
                float ay = cloth.y(i + COLS) - cloth.y(i);
                float az = cloth.z(i + COLS) - cloth.z(i);
                float nx = ay * dz - az * dy, ny = az * dx - ax * dz, nz = ax * dy - ay * dx;
                float inv = 1 / (float)Math.sqrt(Math.max(1e-12f, nx * nx + ny * ny + nz * nz));
                nx *= inv; ny *= inv; nz *= inv;
                vertex(cloth, i, pose, mesh, light, nx, ny, nz);
                vertex(cloth, i + COLS, pose, mesh, light, nx, ny, nz);
                vertex(cloth, i + COLS + 1, pose, mesh, light, nx, ny, nz);
                vertex(cloth, i + 1, pose, mesh, light, nx, ny, nz);
            }
        }
    }

    private static void collar(CapeMount cloth, int col, PoseStack.Pose pose, VertexConsumer mesh,
                               int light, boolean inside) {
        int i = inside ? N + col : col;
        mesh.addVertex(pose, cloth.x(i), cloth.y(i), cloth.z(i)).setColor(0xffffffff)
                .setUv(col / (COLS - 1f), inside ? 0f : .04f)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(pose, 0f, .99f, .14f);
    }

    private static void vertex(CapeMount cloth, int i, PoseStack.Pose pose, VertexConsumer mesh,
                               int light, float nx, float ny, float nz) {
        mesh.addVertex(pose, cloth.x(i), cloth.y(i), cloth.z(i)).setColor(0xffffffff)
                .setUv((i % COLS) / (COLS - 1f), .04f + .96f * (i / COLS) / (ROWS - 1f))
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(pose, nx, ny, nz);
    }
}
