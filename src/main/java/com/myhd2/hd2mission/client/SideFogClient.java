package com.myhd2.hd2mission.client;

import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.network.SideFogPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.FogRenderer;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.level.material.FogType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;

/** A short lease cannot follow a player to the ship, into spectate or through a disconnect. */
@EventBusSubscriber(modid = HD2Mission.MOD_ID, value = Dist.CLIENT)
public final class SideFogClient {
    private static SideFogPayload active;
    private static final SideFogProfile PROFILE = new SideFogProfile();
    private SideFogClient() {}

    @SubscribeEvent
    public static void register(FMLClientSetupEvent event) {
        SideFogPayload.receive(p -> {
            if (p.kind() == SideFogPayload.CLEAR) {
                if (active != null && active.world().equals(p.world()) && active.origin().equals(p.origin())) PROFILE.release();
            } else {
                active = p;
                PROFILE.renew();
            }
        });
    }

    private static void clear() { active = null; PROFILE.clear(); }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event) { clear(); }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        if (active == null) return;
        var player = Minecraft.getInstance().player;
        if (player == null || !player.level().dimension().location().equals(active.world())
                || !player.isAlive() || player.isSpectator()) {
            clear();
            return;
        }
        double dist = player.position().distanceTo(Vec3.atBottomCenterOf(active.origin()));
        if (!PROFILE.step(dist)) clear();
    }

    private static boolean visible(ViewportEvent event) {
        var player = Minecraft.getInstance().player;
        return active != null && PROFILE.density() > 0 && player != null && player.level().dimension().location().equals(active.world())
                && event.getCamera().getEntity() == player && event.getCamera().getFluidInCamera() == FogType.NONE
                && !player.hasEffect(MobEffects.BLINDNESS) && !player.hasEffect(MobEffects.DARKNESS);
    }

    // Apply after the general basalt vista event, including its already-adjusted terrain distance.
    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void render(ViewportEvent.RenderFog event) {
        if (event.getMode() != FogRenderer.FogMode.FOG_TERRAIN || !visible(event)) return;
        float original = event.getFarPlaneDistance();
        float far = PROFILE.visibility(active.kind(), original);
        if (far >= original) return;
        float near = PROFILE.start(event.getNearPlaneDistance(), far);
        event.setNearPlaneDistance(near);
        event.setFarPlaneDistance(far);
        event.setCanceled(true);
    }

    @SubscribeEvent
    public static void tint(ViewportEvent.ComputeFogColor event) {
        if (!visible(event)) return;
        int color = switch (active.kind()) {
            case SideFogPayload.SPORES -> 0x9ca764;
            case SideFogPayload.ASH -> 0x967567;
            default -> 0xc3d4d9;
        };
        float t = PROFILE.density() * .73f;
        event.setRed(Mth.lerp(t, event.getRed(), (color >> 16 & 255) / 255f));
        event.setGreen(Mth.lerp(t, event.getGreen(), (color >> 8 & 255) / 255f));
        event.setBlue(Mth.lerp(t, event.getBlue(), (color & 255) / 255f));
    }
}
