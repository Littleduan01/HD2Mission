package com.myhd2.hd2mission.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.myhd2.hd2mission.entity.DroppedWeaponEntity;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;

import java.util.HashMap;
import java.util.Map;

/**
 * Renders a dropped support weapon lying flat on the ground, using the same
 * per-weapon normalization scale as EquipmentPodRenderer and a readable light floor.
 */
public final class DroppedWeaponRenderer extends EntityRenderer<DroppedWeaponEntity> {
    private static final Map<String, ItemStack> STACK_CACHE = new HashMap<>();

    public DroppedWeaponRenderer(EntityRendererProvider.Context ctx) {
        super(ctx);
        this.shadowRadius = 0.42F;
    }

    @Override
    public void render(DroppedWeaponEntity entity, float entityYaw, float partialTick,
                       PoseStack pose, MultiBufferSource buffers, int packedLight) {
        BlockPos litPos = BlockPos.containing(entity.getX(), entity.getY() + 0.5D, entity.getZ());
        int surfaceLight = entity.level() != null
                ? LevelRenderer.getLightColor(entity.level(), litPos)
                : packedLight;
        int lit = LightTexture.pack(
                Math.max(8, LightTexture.block(surfaceLight)),
                Math.max(10, LightTexture.sky(surfaceLight)));

        if (entity.isSupplyPack()) {
            SupplyPackRenderer.renderDropped(pose, buffers, lit, entity.packBoxes(), entity.restYaw());
            super.render(entity, entityYaw, partialTick, pose, buffers, packedLight);
            return;
        }

        String rawId = entity.gunId();
        ItemStack gun = cachedStack(rawId, entity.level());
        if (gun.isEmpty()) return;

        var fit = EquipmentPodRenderer.fitFor(rawId);
        // Slightly larger than pod-mounted scale so it reads clearly lying on terrain.
        float scale = fit.scale() * 1.15F;

        pose.pushPose();
        // Rest flat just above the ground plane to prevent z-fighting.
        pose.translate(0.0F, Math.max(0.08F, fit.halfThick() * 0.50F), 0.0F);
        pose.mulPose(Axis.YP.rotationDegrees(-entity.restYaw()));
        // TaCZ FIXED places the flat side along ±Z and barrel along +X; rotating +90° around X lays it flat on the floor.
        pose.mulPose(Axis.XP.rotationDegrees(90.0F));
        pose.scale(scale, scale, scale);
        pose.translate(fit.shiftAlongBarrel(), 0.0F, 0.0F);

        Minecraft.getInstance().getItemRenderer().renderStatic(
                gun, ItemDisplayContext.FIXED, lit, OverlayTexture.NO_OVERLAY,
                pose, buffers, entity.level(), entity.getId());
        pose.popPose();

        // Only flush the last batch instead of flushing the entire world BufferSource twice per frame.
        if (buffers instanceof MultiBufferSource.BufferSource bs) {
            bs.endLastBatch();
        }
        super.render(entity, entityYaw, partialTick, pose, buffers, packedLight);
    }

    @Override
    public ResourceLocation getTextureLocation(DroppedWeaponEntity entity) {
        return ResourceLocation.withDefaultNamespace("textures/misc/white.png");
    }

    private static ItemStack cachedStack(String rawId, net.minecraft.world.level.Level level) {
        if (rawId == null || rawId.isEmpty() || level == null) return ItemStack.EMPTY;
        return STACK_CACHE.computeIfAbsent(rawId, idStr -> {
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
