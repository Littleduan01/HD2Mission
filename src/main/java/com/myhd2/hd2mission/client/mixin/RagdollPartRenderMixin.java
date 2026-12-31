package com.myhd2.hd2mission.client.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import com.myhd2.hd2mission.client.armory.RagdollYsmRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Intercepts Sable: Ragdolls' RagdollPartBlockEntityRenderer dispatch to render each ragdoll
 * and death-corpse limb with the Helldiver YSM armor/cape geometry and Terminid blood stains.
 */
@Mixin(BlockEntityRenderDispatcher.class)
abstract class RagdollPartRenderMixin {
    @WrapOperation(
            method = "setupAndRender",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/blockentity/BlockEntityRenderer;render(Lnet/minecraft/world/level/block/entity/BlockEntity;FLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;II)V"))
    private static <T extends BlockEntity> void hd2mission$renderYsmRagdoll(
            BlockEntityRenderer<T> renderer, T blockEntity, float partialTick,
            PoseStack pose, MultiBufferSource buffers, int packedLight, int packedOverlay,
            Operation<Void> original) {
        if (RagdollYsmRenderer.render(blockEntity, partialTick, pose, buffers, packedLight)) {
            return;
        }
        original.call(renderer, blockEntity, partialTick, pose, buffers, packedLight, packedOverlay);
    }
}
