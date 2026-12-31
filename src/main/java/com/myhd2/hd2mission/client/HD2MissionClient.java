package com.myhd2.hd2mission.client;

import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.registry.HD2MissionEntities;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.neoforged.api.distmarker.Dist;
import net.minecraft.client.renderer.entity.NoopRenderer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;

@EventBusSubscriber(modid = HD2Mission.MOD_ID, value = Dist.CLIENT)
public final class HD2MissionClient {
    private HD2MissionClient() {}

    @SubscribeEvent
    public static void onRegisterRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(HD2MissionEntities.SUPPLY.get(), SupplyRenderer::new);
        event.registerEntityRenderer(HD2MissionEntities.EQUIPMENT.get(), EquipmentPodRenderer::new);
        event.registerEntityRenderer(HD2MissionEntities.SUPPLY_CRATE.get(), SupplyCrateRenderer::new);
        event.registerEntityRenderer(HD2MissionEntities.DROPPED_WEAPON.get(), DroppedWeaponRenderer::new);
        event.registerEntityRenderer(HD2MissionEntities.HELLPOD.get(),
                HellpodRenderer::new);
        event.registerEntityRenderer(HD2MissionEntities.HELLPOD_LID.get(),
                HellpodLidRenderer::new);
        event.registerEntityRenderer(HD2MissionEntities.PELICAN.get(),
                PelicanRenderer::new);
        event.registerEntityRenderer(HD2MissionEntities.PELICAN_HULL.get(), NoopRenderer::new);
    }

    /** E (keyInventory) is disabled: the vanilla backpack screen never opens. */
    @SubscribeEvent
    public static void onScreenOpening(ScreenEvent.Opening event) {
        if (event.getNewScreen() instanceof InventoryScreen) event.setCanceled(true);
    }

    /** Swallow the inventory key click so nothing downstream reacts to it either. */
    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        while (mc.options.keyInventory.consumeClick()) { }
    }
}
