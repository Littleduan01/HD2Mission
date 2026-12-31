package com.myhd2.hd2mission.client.medic;

import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.PoseStack;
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

@EventBusSubscriber(modid=HD2Mission.MOD_ID,value=Dist.CLIENT)
public final class StimModel {
    private static final ResourceLocation GEO=ResourceLocation.fromNamespaceAndPath("hd2mission","geo/stim.geo.json");
    private static final ResourceLocation TEX=ResourceLocation.fromNamespaceAndPath("hd2mission","textures/entity/stim.png");
    record Parts(PropPart body,PropPart button) {}
    private static volatile Parts loaded;
    private StimModel() {}

    static Parts bake(Reader reader) {
        var g=JsonParser.parseReader(reader).getAsJsonObject().getAsJsonArray("minecraft:geometry").get(0).getAsJsonObject();
        var desc=g.getAsJsonObject("description");
        var parts=new HashMap<String,PropPart>();
        for(var bone:g.getAsJsonArray("bones")) {
            var b=bone.getAsJsonObject();
            parts.put(b.get("name").getAsString(),new PropPart(b,desc.get("texture_width").getAsInt(),desc.get("texture_height").getAsInt()));
        }
        if(!parts.keySet().equals(java.util.Set.of("root","press")))throw new IllegalArgumentException("Invalid stim geometry");
        return new Parts(parts.get("root"),parts.get("press"));
    }

    @SubscribeEvent public static void register(RegisterClientReloadListenersEvent e) {
        e.registerReloadListener(new SimplePreparableReloadListener<Parts>() {
            @Override protected Parts prepare(ResourceManager manager, ProfilerFiller profiler) {
                try(var reader=manager.openAsReader(GEO)){ return bake(reader); }
                catch(IOException | RuntimeException ex){HD2Mission.logger().error("Cannot load field stim",ex);return null;}
            }
            @Override protected void apply(Parts parts, ResourceManager manager, ProfilerFiller profiler){loaded=parts;}
        });
    }

    public static void draw(PoseStack pose, MultiBufferSource buffers, int light, float progress) {
        var parts=loaded;
        if(parts==null)return;
        var out=buffers.getBuffer(RenderType.entityCutoutNoCull(TEX));
        parts.body.draw(pose,out,light);
        pose.pushPose();
        try {
            pose.translate(0,-Math.clamp(progress,0,1)*.065,0);
            parts.button.draw(pose,out,light);
        } finally {pose.popPose();}
    }
}
