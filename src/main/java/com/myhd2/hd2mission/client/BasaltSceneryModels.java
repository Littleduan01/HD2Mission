package com.myhd2.hd2mission.client;

import com.myhd2.hd2mission.HD2Mission;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.FogRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.client.resources.model.WeightedBakedModel;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FogType;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import net.neoforged.neoforge.client.model.BakedModelWrapper;
import net.neoforged.neoforge.client.model.data.ModelData;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;

/** Selects basalt scenery only while rendering a generated mission dimension. */
@EventBusSubscriber(modid = HD2Mission.MOD_ID, value = Dist.CLIENT)
public final class BasaltSceneryModels {
    private static final int VARIANTS = 3;
    private static final Map<String, String> MATERIALS = Map.of(
            "dead_tube_coral_block", "basalt",
            "dead_brain_coral_block", "slate",
            "dead_bubble_coral_block", "ash",
            "dead_fire_coral_block", "scoria");
    private static volatile boolean inMissionCached;
    private static int cachedLevelIdentity;

    private BasaltSceneryModels() {}

    @SubscribeEvent
    public static void register(ModelEvent.RegisterAdditional event) {
        for (String material : MATERIALS.values()) {
            for (int variant = 0; variant < VARIANTS; variant++) event.register(model(material, variant));
        }
    }

    @SubscribeEvent
    public static void wrap(ModelEvent.ModifyBakingResult event) {
        Map<ModelResourceLocation, BakedModel> models = event.getModels();
        MATERIALS.forEach((carrier, material) -> {
            ModelResourceLocation state = ModelResourceLocation.vanilla(carrier, "");
            BakedModel original = models.get(state);
            if (original == null) return;
            var builder = new WeightedBakedModel.Builder();
            for (int variant = 0; variant < VARIANTS; variant++) builder.add(models.get(model(material, variant)), 1);
            BakedModel mission = builder.build();
            if (mission != null) models.put(state, new MissionSurfaceModel(original, mission));
        });
    }

    private static ModelResourceLocation model(String material, int variant) {
        return ModelResourceLocation.standalone(ResourceLocation.fromNamespaceAndPath(
                HD2Mission.MOD_ID, "block/horizon/" + material + "_" + variant));
    }

    private static boolean inMission() {
        return inMissionCached;
    }

    @SubscribeEvent
    public static void onLevelLoad(LevelEvent.Load event) {
        if (event.getLevel() instanceof net.minecraft.client.multiplayer.ClientLevel level) {
            cachedLevelIdentity = System.identityHashCode(level);
            inMissionCached = missionDimension(level.dimension().location());
        }
    }

    @SubscribeEvent
    public static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof net.minecraft.client.multiplayer.ClientLevel level
                && System.identityHashCode(level) == cachedLevelIdentity) {
            cachedLevelIdentity = 0;
            inMissionCached = false;
        }
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        cachedLevelIdentity = 0;
        inMissionCached = false;
    }

    @SubscribeEvent
    public static void onTick(ClientTickEvent.Post event) {
        var client = Minecraft.getInstance();
        var level = client == null ? null : client.level;
        int id = level == null ? 0 : System.identityHashCode(level);
        if (id != cachedLevelIdentity) {
            cachedLevelIdentity = id;
            inMissionCached = level != null && missionDimension(level.dimension().location());
        }
    }

    /** Push terrain fog gently back in mission worlds so distant wilderness mountains stay clearly visible. */
    @SubscribeEvent
    public static void onRenderFog(ViewportEvent.RenderFog event) {
        if (event.getMode() != FogRenderer.FogMode.FOG_TERRAIN || !inMission()) return;
        if (event.getCamera().getFluidInCamera() != FogType.NONE) return;
        var player = Minecraft.getInstance().player;
        if (player == null || player.hasEffect(MobEffects.BLINDNESS) || player.hasEffect(MobEffects.DARKNESS)) return;
        float far = Math.max(event.getFarPlaneDistance(), 420.0F);
        float near = Math.max(event.getNearPlaneDistance(), far * 0.72F);
        if (far > event.getFarPlaneDistance() + 1.0F || near > event.getNearPlaneDistance() + 1.0F) {
            event.setNearPlaneDistance(near);
            event.setFarPlaneDistance(far);
            event.setCanceled(true);
        }
    }

    private static boolean missionDimension(ResourceLocation id) {
        if (!id.getNamespace().equals("minecraft")) return false;
        String path = id.getPath();
        if (path.length() != 16 || !path.startsWith("mission_")) return false;
        for (int i = 8; i < path.length(); i++) {
            char ch = path.charAt(i);
            if ((ch < '0' || ch > '9') && (ch < 'a' || ch > 'f')) return false;
        }
        return true;
    }

    private static final class MissionSurfaceModel extends BakedModelWrapper<BakedModel> {
        private final BakedModel missionModel;

        MissionSurfaceModel(BakedModel original, BakedModel missionModel) {
            super(original);
            this.missionModel = missionModel;
        }

        private BakedModel select(@Nullable BlockState state) {
            return state != null && inMission() ? missionModel : originalModel;
        }

        @Override
        @SuppressWarnings("deprecation")
        public List<BakedQuad> getQuads(@Nullable BlockState state, @Nullable Direction side, RandomSource random) {
            return select(state).getQuads(state, side, random);
        }

        @Override
        public List<BakedQuad> getQuads(@Nullable BlockState state, @Nullable Direction side, RandomSource random,
                                      ModelData data, @Nullable RenderType renderType) {
            return select(state).getQuads(state, side, random, data, renderType);
        }

        @Override
        public TextureAtlasSprite getParticleIcon(ModelData data) {
            return (inMission() ? missionModel : originalModel).getParticleIcon(data);
        }
    }
}
