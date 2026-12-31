package com.myhd2.hd2mission.server;

import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2weapons.stratagem.StratagemUtilityLandingEvent;
import com.myhd2.hd2weapons.stratagem.StratagemUtilityResolveEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;

/** One-way dependency boundary: HD2Weapons publishes, HD2Mission decides. */
@EventBusSubscriber(modid = HD2Mission.MOD_ID)
public final class ReinforceUtilityListener {
    private ReinforceUtilityListener() {}

    @SubscribeEvent
    public static void onUtilityLanding(StratagemUtilityLandingEvent event) {
        MissionLifeServer.onUtilityLanding(event);
    }

    @SubscribeEvent
    public static void onUtility(StratagemUtilityResolveEvent event) {
        MissionLifeServer.onUtilityResolved(event);
    }
}
