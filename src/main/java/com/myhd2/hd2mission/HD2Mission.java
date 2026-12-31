package com.myhd2.hd2mission;

import com.mojang.logging.LogUtils;
import com.myhd2.hd2mission.registry.HD2MissionEntities;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.config.ModConfig;
import org.slf4j.Logger;

@Mod(HD2Mission.MOD_ID)
public final class HD2Mission {
    public static final String MOD_ID = "hd2mission";
    public static final String FALLBACK_VERSION = "0.1.0";
    private static final Logger LOGGER = LogUtils.getLogger();

    public HD2Mission(IEventBus modBus, ModContainer modContainer) {
        HD2MissionEntities.register(modBus);
        com.myhd2.hd2mission.server.EscortTask.connect(modBus);
        com.myhd2.hd2weapons.combat.DeploymentStatus.install(
                com.myhd2.hd2mission.server.MissionLifeServer::awaitingInitialDrop);
        if (net.neoforged.fml.ModList.get().isLoaded("hd2objectives"))
            com.myhd2.hd2mission.server.RadarAccess.connect();
        com.myhd2.hd2mission.grenade.MissionGrenades.register(modBus);
        modBus.addListener(com.myhd2.hd2mission.network.WristPayload::register);
        modBus.addListener(com.myhd2.hd2mission.network.FieldPayload::register);
        modBus.addListener(com.myhd2.hd2mission.network.DivePayload::register);
        modBus.addListener(com.myhd2.hd2mission.network.ClimbPayload::register);
        modBus.addListener(com.myhd2.hd2mission.network.HitFlinchPayload::register);
        modBus.addListener(com.myhd2.hd2mission.network.BloodSyncPayload::register);
        modBus.addListener(com.myhd2.hd2mission.network.TacticalPayload::register);
        modBus.addListener(com.myhd2.hd2mission.network.EnemyMarkPayload::register);
        modBus.addListener(com.myhd2.hd2mission.network.ScorePayload::register);
        modBus.addListener(com.myhd2.hd2mission.network.HomecomingPayload::register);

        modContainer.registerConfig(ModConfig.Type.COMMON, SupplyConfig.SPEC, "hd2mission-supply.toml");
        modBus.addListener(com.myhd2.hd2mission.network.ArmoryPayload::register);
        modBus.addListener(com.myhd2.hd2mission.network.HellpodSteeringPayload::register);
        //  #5: waiting-spectate UX (server switch/nudge + client state flag).
        modBus.addListener(com.myhd2.hd2mission.network.WaitingSpectatePayload::register);
        modBus.addListener(com.myhd2.hd2mission.network.SpectateSwitchPayload::register);
        modBus.addListener(com.myhd2.hd2mission.network.SquadNudgePayload::register);
        modBus.addListener(com.myhd2.hd2mission.network.EvacPanelInputPayload::register);
        modBus.addListener(com.myhd2.hd2mission.network.EvacPanelStatePayload::register);
        modBus.addListener(com.myhd2.hd2mission.network.StarMapInputPayload::register);
        modBus.addListener(com.myhd2.hd2mission.network.StarMapStatePayload::register);
        modBus.addListener(com.myhd2.hd2mission.network.LaunchPayload::register);
        modBus.addListener(com.myhd2.hd2mission.network.SocialPayload::register);
        modBus.addListener(com.myhd2.hd2mission.network.SupplyTakePayload::register);
        modBus.addListener(com.myhd2.hd2mission.network.SupplyPackPayload::register);
        modBus.addListener(com.myhd2.hd2mission.network.DropGearPayload::register);
        modBus.addListener(com.myhd2.hd2mission.network.MissionBannerPayload::register);
        modContainer.registerConfig(ModConfig.Type.COMMON, HD2MissionConfig.SPEC);
        LOGGER.info("[HD2Mission] {} initialised - mission life runtime ready", version());
    }

    public static Logger logger() { return LOGGER; }

    public static String version() {
        try {
            return net.neoforged.fml.ModList.get().getModContainerById(MOD_ID)
                    .map(c -> String.valueOf(c.getModInfo().getVersion()))
                    .orElse(FALLBACK_VERSION);
        } catch (Throwable ignored) {
            return FALLBACK_VERSION;
        }
    }
}
