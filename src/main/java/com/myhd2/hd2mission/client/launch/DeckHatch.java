package com.myhd2.hd2mission.client.launch;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.myhd2.hd2mission.client.HellpodLidModel;
import com.myhd2.hd2mission.launch.Bays;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Display;
import net.minecraft.world.item.ItemStack;
import software.bernie.geckolib.cache.GeckoLibCache;
import software.bernie.geckolib.util.RenderUtil;

/** The bay owns the lid. A shell waiting on a transport sled has none. */
final class DeckHatch {
    private DeckHatch() {}

    // R3.1 packs each display by rotation, so both hatch batches contain other hardware.
    // Keep the six faces of the rim after the four diagonal corner inserts on 32216.
    private record Cut(String texture, int count, int from, int to) {}
    private static final Cut FRAME = new Cut("item/bridge", 61, 33, 55);
    private static final Cut DISC = new Cut("item/reserve", 570, 462, 486);
    private static final Cut CORNERS = new Cut("item/reserve", 30, 0, 24);

    static boolean atMount(Display.ItemDisplay entity) {
        if (!entity.level().dimension().location().getPath().startsWith("hd2deck_r31_")) return false;
        for (int bay = 0; bay < 4; bay++) {
            if (entity.position().distanceToSqr(Bays.center(bay)) <= .0001) return true;
        }
        return false;
    }

    static boolean drawReserve(Display.ItemDisplay entity, ItemStack item, PoseStack pose,
                               MultiBufferSource buffers, int light, int id) {
        // The four reserve assemblies travel with their sleds. Do not key on a parking position.
        if (!entity.level().dimension().location().getPath().startsWith("hd2deck_r31_")) return false;
        return withoutPlate(entity, item, pose, buffers, light, id == 32195 ? DISC : CORNERS);
    }

    private static boolean withoutPlate(Display.ItemDisplay entity, ItemStack item, PoseStack pose,
                                        MultiBufferSource buffers, int light, Cut cut) {
        var frame = Minecraft.getInstance().getItemRenderer().getModel(item, entity.level(), null, entity.getId());
        var quads = frame.getQuads(null, null, RandomSource.create(42));
        // Preserve the original mount intact if an unrelated resource pack changes its layout.
        if (quads.size() != cut.count()) return false;
        var texture = quads.get(0).getSprite().contents().name();
        if (!texture.getNamespace().equals("eclipse") || !texture.getPath().equals(cut.texture())) return false;
        var metal = buffers.getBuffer(RenderType.entityCutoutNoCull(TextureAtlas.LOCATION_BLOCKS));
        pose.pushPose();
        try {
            pose.mulPose(Axis.YP.rotationDegrees(180));
            pose.translate(-.5, -.5, -.5);
            for (int i = 0; i < quads.size(); i++) {
                if (i < cut.from() || i >= cut.to()) {
                    metal.putBulkData(pose.last(), quads.get(i), 1, 1, 1, 1, light, OverlayTexture.NO_OVERLAY);
                }
            }
        } finally {
            pose.popPose();
        }
        return true;
    }

    static boolean draw(Display.ItemDisplay entity, ItemStack item, PoseStack pose,
                        MultiBufferSource buffers, int light) {
        var model = GeckoLibCache.getBakedModels().get(HellpodLidModel.GEOMETRY);
        if (model == null) return false;
        var plate = model.getBone("top_hatch_disc").orElse(null);
        if (plate == null || plate.getCubes().isEmpty()) return false;
        if (!withoutPlate(entity, item, pose, buffers, light, FRAME)) return false;
        // Same baked lid as the ejected entity. Its root and disc have identity transforms.
        // The item display already has scale 16/9. Centre the 0.7-pixel-thick disc
        // between the two clamp faces at y=1.5625 in the closed bay frame.
        var skin = buffers.getBuffer(RenderType.entityCutoutNoCull(HellpodLidModel.TEXTURE));
        pose.pushPose();
        try {
            pose.translate(0, .0615234375, 0);
            pose.scale(1.725f, 1.725f, 1.725f);
            pose.translate(0, -.3 / 16, 0);
            for (var cube : plate.getCubes()) {
                pose.pushPose();
                try {
                    RenderUtil.translateToPivotPoint(pose, cube);
                    RenderUtil.rotateMatrixAroundCube(pose, cube);
                    RenderUtil.translateAwayFromPivotPoint(pose, cube);
                    for (var quad : cube.quads()) {
                        if (quad == null) continue;
                        var n = quad.normal();
                        for (var v : quad.vertices()) {
                            skin.addVertex(pose.last(), v.position()).setColor(-1).setUv(v.texU(), v.texV())
                                    .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light)
                                    .setNormal(pose.last(), n.x, n.y, n.z);
                        }
                    }
                } finally {
                    pose.popPose();
                }
            }
        } finally {
            pose.popPose();
        }
        return true;
    }
}
