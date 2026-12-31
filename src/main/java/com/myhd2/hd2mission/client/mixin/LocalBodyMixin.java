package com.myhd2.hd2mission.client.mixin;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.myhd2.hd2mission.client.armory.LocalAppearance;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;

/** YSM 2.6.5. Gate only the final geometry call, after animation and before
 * render-state cleanup. Leave the attachment, native model and item layers intact. */
@Pseudo
@Mixin(targets = "com.elfmcys.yesstevemodel.ooo0000oO0O0ooOO0ooOO0o0", remap = false)
public interface LocalBodyMixin {
    @WrapWithCondition(method = "oOo0OO0O0o000OO0O000oo0o("
            + "Lcom/elfmcys/yesstevemodel/o0ooO0ooO00oo0o00Oo00000;"
            + "Lcom/elfmcys/yesstevemodel/OoO0oo0o0o0oOoo0oOOO0Ooo;FLnet/minecraft/client/renderer/RenderType;"
            + "Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;"
            + "ILcom/mojang/blaze3d/vertex/VertexConsumer;IIFFFF)V",
            at = @At(value = "INVOKE", target = "Lcom/elfmcys/yesstevemodel/OoooOoo0o0000O0o00o0O0Oo;"
                    + "oOo0OO0O0o000OO0O000oo0o(Lcom/mojang/blaze3d/vertex/VertexConsumer;"
                    + "Lcom/mojang/blaze3d/vertex/PoseStack$Pose;Lcom/elfmcys/yesstevemodel/O0OOo0OoOoo0o0o0oO000o00;"
                    + "[F[FIIIIFFFF)V"), require = 0, remap = false)
    private boolean hd2mission$drawIssuedBody(VertexConsumer output, PoseStack.Pose transform,
            @Coerce Object mesh, float[] matrices, float[] normals, int texture, int pass,
            int light, int overlay, float red, float green, float blue, float alpha,
            @Coerce Object rig, @Coerce Object attachment, float partial, RenderType type,
            PoseStack pose, MultiBufferSource buffers) {
        return !LocalAppearance.draw(this, attachment, rig, pose, buffers, light, overlay);
    }
}
