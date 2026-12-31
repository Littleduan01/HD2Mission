package com.myhd2.hd2mission.client;

import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.client.armory.ArmorStandModel.PropPart;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;

import java.io.IOException;
import java.io.Reader;
import java.util.HashMap;
import java.util.List;

/** One immutable bake shared by the equipment carriage, torso and both hand views. */
@EventBusSubscriber(modid = HD2Mission.MOD_ID, value = Dist.CLIENT)
public final class SupplyPackRenderer {
    private static final ResourceLocation MODEL = ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID, "armory/supply_pack.json");
    private static final RenderType MATERIAL = RenderType.entityCutout(ResourceLocation.fromNamespaceAndPath(
            HD2Mission.MOD_ID, "armory/supply_pack.png"));
    // Draw a prefix: consume the top pair, then the middle and finally the lower pouch.
    private static final List<String> SLOTS = List.of("plate_lower_r", "plate_lower_l", "plate_mid_r",
            "plate_mid_l", "plate_upper_r", "plate_upper_l");
    record Parts(PropPart frame, List<PropPart> plates, PropPart box) {}
    private static volatile Parts loaded;

    private SupplyPackRenderer() {}

    static Parts bake(Reader reader) {
        var geometry = JsonParser.parseReader(reader).getAsJsonObject().getAsJsonArray("minecraft:geometry").get(0).getAsJsonObject();
        var desc = geometry.getAsJsonObject("description");
        int width = desc.get("texture_width").getAsInt(), height = desc.get("texture_height").getAsInt();
        var parts = new HashMap<String, PropPart>();
        for (var element : geometry.getAsJsonArray("bones")) {
            var bone = element.getAsJsonObject();
            String key = bone.get("name").getAsString();
            if (parts.put(key, new PropPart(bone, width, height)) != null)
                throw new IllegalArgumentException("Duplicate supply pack part: " + key);
        }
        if (parts.size() != 8 || !parts.containsKey("frame") || !parts.containsKey("box") || !parts.keySet().containsAll(SLOTS))
            throw new IllegalArgumentException("Invalid supply pack geometry");
        return new Parts(parts.get("frame"), SLOTS.stream().map(parts::get).toList(), parts.get("box"));
    }

    @SubscribeEvent
    public static void reload(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener(new SimplePreparableReloadListener<Parts>() {
            @Override protected Parts prepare(ResourceManager resources, ProfilerFiller profiler) {
                try (var input = resources.openAsReader(MODEL)) {
                    return bake(input);
                } catch (IOException | RuntimeException ex) {
                    HD2Mission.logger().error("Cannot load supply pack", ex);
                    return null;
                }
            }
            @Override protected void apply(Parts parts, ResourceManager resources, ProfilerFiller profiler) {
                loaded = parts;
            }
        });
    }

    /** Centered at the origin, +Y up, yellow label facing -Z, 0.22 x 0.22 x 0.16 blocks. */
    public static void renderBox(PoseStack poses, MultiBufferSource buffers, int packedLight) {
        Parts parts = loaded;
        if (parts != null) parts.box.draw(poses, buffers.getBuffer(MATERIAL), packedLight);
    }

    /** Origin is the front face of the carriage. The folded straps reach Z=20.35 px. */
    static void renderPod(PoseStack poses, MultiBufferSource buffers, int light) {
        poses.pushPose();
        try {
            poses.scale(.46f, .46f, .46f);
            poses.translate(-8f/16, -14.75f/16, -20.5f/16);
            draw(poses, buffers, light, 6);
        } finally { poses.popPose(); }
    }

    /** Feet-origin YSM body coordinates: +Z points away from the back. */
    public static void renderBack(PoseStack poses, MultiBufferSource buffers, int light, int boxes) {
        if (boxes < 0) return;
        poses.pushPose();
        try {
            poses.translate(0, 1.08f, .265f);
            poses.mulPose(Axis.YP.rotationDegrees(180));
            poses.scale(.42f, .42f, .42f);
            poses.translate(-8f/16, -16f/16, -11.5f/16);
            draw(poses, buffers, light, boxes);
        } finally { poses.popPose(); }
    }

    /** Resting flat on the ground for a dropped supply pack, pouches facing upward. */
    static void renderDropped(PoseStack poses, MultiBufferSource buffers, int light, int boxes, float restYaw) {
        if (boxes < 0) return;
        poses.pushPose();
        try {
            poses.translate(0.0F, 0.14F, 0.0F);
            poses.mulPose(Axis.YP.rotationDegrees(-restYaw));
            poses.mulPose(Axis.XP.rotationDegrees(-90.0F));
            poses.scale(0.45F, 0.45F, 0.45F);
            poses.translate(-8.0F / 16.0F, -14.0F / 16.0F, -11.5F / 16.0F);
            draw(poses, buffers, light, boxes);
        } finally { poses.popPose(); }
    }

    private static void draw(PoseStack poses, MultiBufferSource buffers, int light, int boxes) {
        Parts parts = loaded;
        if (parts == null) return;
        var out = buffers.getBuffer(MATERIAL);
        parts.frame.draw(poses, out, light);
        for (int i = 0; i < Math.min(boxes, parts.plates.size()); i++) parts.plates.get(i).draw(poses, out, light);
    }
}
