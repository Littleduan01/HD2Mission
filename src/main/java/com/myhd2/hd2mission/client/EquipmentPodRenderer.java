package com.myhd2.hd2mission.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import com.myhd2.hd2mission.entity.HellpodEntity;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import software.bernie.geckolib.cache.object.GeoBone;
import software.bernie.geckolib.model.GeoModel;
import software.bernie.geckolib.renderer.GeoEntityRenderer;

import java.util.HashMap;
import java.util.Map;

/**
 * Equipment transport pod renderer (HELLPOD_EquipmentTransport.bbmodel).
 * Mounts the carried TaCZ support weapon vertically onto both faces of
 * equipment_laminated_panel so it rises smoothly with equipment_carriage and
 * remains visible from either side.
 *
 * The weapon is drawn AFTER super.render(...) using the captured bone matrix
 * and flushed immediately so GeckoLib's active BufferSource never drops or
 * corrupts TaCZ's BedrockGunModel pass (which switches RenderTypes & stencil state).
 */
public final class EquipmentPodRenderer extends GeoEntityRenderer<HellpodEntity> {
    private static final Map<String, ItemStack> GUN_STACK_CACHE = new HashMap<>();

    // Per-weapon normalization computed from zeta_helldivers geo + display fixed scale:
    //   scale: fits longest dimension to ~1.04 m inside the 0.81 m x 1.20 m blue panel.
    //   shiftAlongBarrel: centers bounding box midpoint onto panel center (compensating fixed pivot offset).
    //   halfThick: half weapon thickness along panel normal (world Z) so it sits flush outside the panel.
    record GunFit(float scale, float shiftAlongBarrel, float halfThick) {}

    private static final GunFit DEFAULT_FIT = new GunFit(0.32F, 0.0F, 0.14F);
    static GunFit fitFor(String rawId) {
        return GUN_FITS.getOrDefault(rawId, DEFAULT_FIT);
    }
    private static final Map<String, GunFit> GUN_FITS = Map.ofEntries(
            Map.entry("zeta:ac7",     new GunFit(0.285F,  0.029F, 0.087F)),
            Map.entry("zeta:apw1",    new GunFit(0.200F, -0.908F, 0.074F)),
            Map.entry("zeta:eat411",  new GunFit(0.215F, -0.257F, 0.146F)),
            Map.entry("zeta:gl21",    new GunFit(0.375F, -0.089F, 0.278F)),
            Map.entry("zeta:gr8",     new GunFit(0.232F, -0.452F, 0.200F)),
            Map.entry("zeta:las98",   new GunFit(0.340F, -0.081F, 0.162F)),
            Map.entry("zeta:m1000",   new GunFit(0.268F,  0.025F, 0.175F)),
            Map.entry("zeta:m105",    new GunFit(0.475F, -0.044F, 0.105F)),
            Map.entry("zeta:m206",    new GunFit(0.415F, -0.092F, 0.168F)),
            Map.entry("zeta:mgx42",   new GunFit(0.670F, -0.026F, 0.163F)),
            Map.entry("zeta:plas45",  new GunFit(0.312F, -0.206F, 0.156F)),
            Map.entry("zeta:quasar",  new GunFit(0.305F,  0.111F, 0.151F)),
            Map.entry("zeta:railgun", new GunFit(0.338F, -0.205F, 0.101F)),
            Map.entry("zeta:rl77",    new GunFit(0.146F, -0.566F, 0.128F)),
            Map.entry("zeta:s11",     new GunFit(0.370F, -0.061F, 0.070F))
    );

    // equipment_laminated_panel bounds in Blockbench pixels:
    //   x: [-6.4824, 6.4824] (0.81 m wide), y: [35.073, 54.3056] (1.20 m tall), z: [-0.74, 0.74]
    // GeckoLib's RenderUtil.prepMatrixForBone calls translateAwayFromPivotPoint after rotation,
    // so bone space origin is still model [0, 0, 0] — do NOT subtract equipment_carriage's pivot (34.925)!
    // Front frame outer corner bolt caps reach z = ±1.288 px (±0.0805 m).
    private static final float PANEL_CENTER_Y = ((35.073F + 54.3056F) * 0.5F) / 16.0F;
    private static final float PANEL_FACE_OFFSET = 1.288F / 16.0F + 0.025F;
    private static final java.util.Set<Integer> LOGGED_PODS = java.util.Collections.newSetFromMap(
            new java.util.WeakHashMap<>());

    private Matrix4f capturedPose;
    private Matrix3f capturedNormal;

    private static final class Model extends GeoModel<HellpodEntity> {
        @Override public ResourceLocation getModelResource(HellpodEntity pod) {
            return ResourceLocation.fromNamespaceAndPath("hd2mission", "geo/equipment.geo.json");
        }
        @Override public ResourceLocation getTextureResource(HellpodEntity pod) {
            return ResourceLocation.fromNamespaceAndPath("hd2mission", "textures/entity/equipment.png");
        }
        @Override public ResourceLocation getAnimationResource(HellpodEntity pod) {
            return ResourceLocation.fromNamespaceAndPath("hd2mission", "animations/equipment.animation.json");
        }

        @Override public void setCustomAnimations(HellpodEntity pod, long instanceId,
                software.bernie.geckolib.animation.AnimationState<HellpodEntity> state) {
            super.setCustomAnimations(pod, instanceId, state);
            // The gun panels are children of this root, so the displayed weapon follows the shell.
            HellpodGeoModel.applyTilt(getAnimationProcessor().getBone("root"), pod, state.getPartialTick());
        }
    }

    public EquipmentPodRenderer(EntityRendererProvider.Context ctx) {
        super(ctx, new Model());
        shadowRadius = 0.72F;
    }

    @Override
    protected void applyRotations(HellpodEntity pod, PoseStack pose, float age, float yaw, float partial, float scale) {
        // World-aligned, matching SupplyRenderer.
    }

    @Override
    public void render(HellpodEntity pod, float entityYaw, float partialTick, PoseStack pose,
                       MultiBufferSource bufferSource, int packedLight) {
        capturedPose = null;
        capturedNormal = null;
        super.render(pod, entityYaw, partialTick, pose, bufferSource, packedLight);
        if (capturedPose == null || pod.equipmentTaken()) return;

        if ("hd2mission:supply_pack".equals(pod.equipmentGunId())) {
            pose.pushPose();
            try {
                pose.last().pose().set(capturedPose);
                pose.last().normal().set(capturedNormal);
                pose.translate(0, PANEL_CENTER_Y, -PANEL_FACE_OFFSET);
                SupplyPackRenderer.renderPod(pose, bufferSource, equipmentLight(pod, packedLight));
            } finally { pose.popPose(); }
            return;
        }
        if(pod.modulePod()){
            pose.pushPose();
            try {
                pose.last().pose().set(capturedPose);
                pose.last().normal().set(capturedNormal);
                boolean recorder=pod.recorderPod();
                pose.translate(0,PANEL_CENTER_Y-(recorder?.22:.35),-PANEL_FACE_OFFSET-(recorder?.15:.20));
                float scale=recorder?.8f:.70f;
                pose.scale(scale,scale,scale);
                float open=pod.podState()==com.myhd2.hd2mission.core.PodState.DEPLOYED?
                        pod.phaseAge(partialTick)/HellpodEntity.RECORDER_RISE_REMAINING:0;
                EchoModels.module(pod.equipmentGunId(),open,pose,bufferSource,packedLight);
            } finally {pose.popPose();}
            return;
        }
        String rawId = pod.equipmentGunId();
        ItemStack gun = cachedGunStack(rawId, pod.level());
        if (gun.isEmpty()) return;

        // Isolate GeckoLib's pending batch without flushing the entire world BufferSource.
        if (bufferSource instanceof MultiBufferSource.BufferSource bs) {
            bs.endLastBatch();
        }

        int lit = equipmentLight(pod, packedLight);

        GunFit fit = GUN_FITS.getOrDefault(rawId, DEFAULT_FIT);
        float faceZ = PANEL_FACE_OFFSET + fit.halfThick() * 0.55F;

        // Single-sided mount on the -Z front face only (matches single-weapon pickup rule).
        renderMountedFace(pose, bufferSource, pod, gun, fit, lit, -faceZ, false);

        if (bufferSource instanceof MultiBufferSource.BufferSource bs) {
            bs.endLastBatch();
        }
        if (LOGGED_PODS.size() < 64 && LOGGED_PODS.add(pod.getId())) {
            com.myhd2.hd2mission.HD2Mission.logger().info(
                    "[EquipmentRender] pod={} gun={} panelY={} faceZ={} scale={} shift={} lit={}",
                    pod.getId(), rawId, PANEL_CENTER_Y, faceZ, fit.scale(), fit.shiftAlongBarrel(), lit);
        }
    }

    private static int equipmentLight(HellpodEntity pod, int packedLight) {
        // Sample light ABOVE ground (entity origin is buried 3.25 blocks underground!).
        BlockPos litPos = BlockPos.containing(pod.getX(), pod.getY() + 4.2D, pod.getZ());
        int surfaceLight = pod.level() != null
                ? LevelRenderer.getLightColor(pod.level(), litPos)
                : packedLight;
        int blk = Math.max(10, LightTexture.block(surfaceLight));
        int sky = Math.max(12, LightTexture.sky(surfaceLight));
        return LightTexture.pack(blk, sky);
    }

    private void renderMountedFace(PoseStack pose, MultiBufferSource buffers, HellpodEntity pod,
                                   ItemStack gun, GunFit fit, int lit, float zOffset, boolean rearFace) {
        pose.pushPose();
        pose.last().pose().set(capturedPose);
        pose.last().normal().set(capturedNormal);
        pose.translate(0.0F, PANEL_CENTER_Y, zOffset);
        if (rearFace) {
            pose.mulPose(Axis.YP.rotationDegrees(180.0F));
        }
        // TaCZ FIXED already applies fixed.rotation=[0, 90, 0] (barrel along +X, flat side along ±Z).
        // Rotating +90° around Z stands the barrel straight UP (+Y) while keeping the flat side outward.
        pose.mulPose(Axis.ZP.rotationDegrees(90.0F));
        pose.scale(fit.scale(), fit.scale(), fit.scale());
        pose.translate(fit.shiftAlongBarrel(), 0.0F, 0.0F);
        Minecraft.getInstance().getItemRenderer().renderStatic(
                gun, ItemDisplayContext.FIXED, lit, OverlayTexture.NO_OVERLAY,
                pose, buffers, pod.level(), pod.getId());
        pose.popPose();
    }

    @Override
    public void renderCubesOfBone(PoseStack pose, GeoBone bone, VertexConsumer buffer,
                                  int packedLight, int packedOverlay, int colour) {
        super.renderCubesOfBone(pose, bone, buffer, packedLight, packedOverlay, colour);
        if ("equipment_carriage".equals(bone.getName())) {
            capturedPose = new Matrix4f(pose.last().pose());
            capturedNormal = new Matrix3f(pose.last().normal());
        }
    }

    private static ItemStack cachedGunStack(String rawId, net.minecraft.world.level.Level level) {
        if (rawId == null || rawId.isEmpty() || level == null) return ItemStack.EMPTY;
        return GUN_STACK_CACHE.computeIfAbsent(rawId, idStr -> {
            ResourceLocation id = ResourceLocation.tryParse(idStr);
            if (id == null) return ItemStack.EMPTY;
            var opt = TimelessAPI.getCommonGunIndex(id);
            if (opt.isEmpty()) return ItemStack.EMPTY;
            var modes = opt.get().getGunData().getFireModeSet();
            var builder = GunItemBuilder.create().setId(id);
            if (modes != null && !modes.isEmpty()) builder.setFireMode(modes.get(0));
            return builder.build(level.registryAccess());
        });
    }
}
