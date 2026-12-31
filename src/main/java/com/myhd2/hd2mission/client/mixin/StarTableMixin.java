package com.myhd2.hd2mission.client.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.myhd2.hd2mission.client.starmap.StarMapClient;
import com.myhd2.hd2mission.starmap.DeckGeometry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.DisplayRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.core.component.DataComponents;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Display;
import net.minecraft.world.item.Items;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Suppress just the R3.1 preview hemisphere, never the pedestal or five switches.
 * The server checks map tags and layout. Clients get position and item data, not scoreboard tags. */
@Mixin(DisplayRenderer.ItemDisplayRenderer.class)
abstract class StarTableMixin {
    @Inject(method = "renderInner(Lnet/minecraft/world/entity/Display$ItemDisplay;Lnet/minecraft/world/entity/Display$ItemDisplay$ItemRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;IF)V",
            at = @At("HEAD"), cancellable = true)
    private void hd2mission$hidePreview(Display.ItemDisplay entity, Display.ItemDisplay.ItemRenderState state,
            PoseStack pose, MultiBufferSource buffers, int light, float time, CallbackInfo callback) {
        if (!StarMapClient.enabled() || entity.position().distanceToSqr(DeckGeometry.ROOT) > .0001) return;
        var item = state.itemStack();
        var custom = item.get(DataComponents.CUSTOM_MODEL_DATA);
        if (!item.is(Items.PAPER) || custom == null) return;
        int id = custom.value();
        if (id >= 32164 && id <= 32174) callback.cancel();
        if (id != 32154) return;
        // 32154 combines the 5 glass segments at y=.62..1.301 model units
        // with 11 hemisphere pieces starting at 1.793. Keep the original baked glass.
        var model = Minecraft.getInstance().getItemRenderer().getModel(item, entity.level(), null, entity.getId());
        var sink = buffers.getBuffer(RenderType.entityCutoutNoCull(TextureAtlas.LOCATION_BLOCKS));
        pose.pushPose();
        try {
            pose.mulPose(Axis.YP.rotationDegrees(180));
            pose.translate(-.5, -.5, -.5);
            for (var quad : model.getQuads(null, null, RandomSource.create(42))) {
                int[] vertices = quad.getVertices();
                if (Float.intBitsToFloat(vertices[1]) <= 1.5f/16)
                    sink.putBulkData(pose.last(), quad, 1, 1, 1, 1, light, OverlayTexture.NO_OVERLAY);
            }
        } finally {
            pose.popPose();
        }
        callback.cancel();
    }
}
