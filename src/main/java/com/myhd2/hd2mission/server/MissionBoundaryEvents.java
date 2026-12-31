package com.myhd2.hd2mission.server;

import com.myhd2.hd2core.mission.MissionWorldLayout;
import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.core.MissionBoundaryCountdown;
import com.myhd2.hd2mission.core.MissionLifeState;
import com.myhd2.hd2mission.entity.HellpodEntity;
import com.myhd2.hd2weapons.stratagem.StratagemService;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** The mission area is a logical X/Z boundary; it never controls player motion or the camera. */
@EventBusSubscriber(modid = HD2Mission.MOD_ID)
public final class MissionBoundaryEvents {
    private record Excursion(ResourceKey<Level> level, MissionBoundaryCountdown clock) {}

    private static final Map<UUID, Excursion> EXCURSIONS = new HashMap<>();

    private MissionBoundaryEvents() {}

    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        UUID id = player.getUUID();
        ServerLevel level = player.serverLevel();
        if (!eligible(player, level)) {
            clearWarning(player, removeExcursion(id));
            return;
        }

        Excursion excursion = EXCURSIONS.get(id);
        if (excursion != null && !excursion.level().equals(level.dimension())) {
            clearWarning(player, removeExcursion(id));
            excursion = null;
        }
        MissionWorldLayout layout = MissionWorldLayout.get(level);
        if (layout == null || (layout.contains(player.getX(), player.getZ())
                && (excursion == null || !excursion.clock().isTraitor()))) {
            clearWarning(player, removeExcursion(id));
            return;
        }

        long now = level.getGameTime();
        if (excursion == null) {
            excursion = new Excursion(level.dimension(), new MissionBoundaryCountdown(now));
            EXCURSIONS.put(id, excursion);
        }
        MissionBoundaryCountdown timer = excursion.clock();
        int seconds = timer.displayUpdate(now);
        if (seconds > 0) {
            player.displayClientMessage(Component.translatable("hd2mission.boundary.return", seconds)
                    .withStyle(ChatFormatting.RED, ChatFormatting.BOLD), true);
        } else if (seconds == 0) {
            player.displayClientMessage(Component.empty(), true);
            player.connection.send(new ClientboundSetTitlesAnimationPacket(0, 40, 10));
            player.connection.send(new ClientboundSetTitleTextPacket(
                    Component.translatable("hd2mission.boundary.traitor")
                            .withStyle(ChatFormatting.RED, ChatFormatting.BOLD)));
        }
        UUID pendingShot = timer.pendingShot();
        if (pendingShot != null && !StratagemService.isBoundaryPenaltyPending(pendingShot)) {
            timer.shotSettled();
        }
        if (timer.takeFireAttempt(now)) {
            UUID shot = StratagemService.fireBoundaryPenalty(player);
            if (shot != null) timer.shotLaunched(shot);
        }
    }

    private static boolean eligible(ServerPlayer player, ServerLevel level) {
        if (!player.isAlive() || player.isSpectator()
                || player.getVehicle() instanceof HellpodEntity) return false;
        var squad = MissionLifeServer.peek(level);
        if (squad == null || squad.missionLifeState() != MissionLifeState.ACTIVE) return false;
        var state = squad.playerLifeState(player.getUUID());
        return state != null && state.countsLiving();
    }

    private static void clearWarning(ServerPlayer player, Excursion excursion) {
        if (excursion != null && excursion.clock().displayingWarning()) {
            player.displayClientMessage(Component.empty(), true);
        }
    }

    private static Excursion removeExcursion(UUID playerId) {
        Excursion excursion = EXCURSIONS.remove(playerId);
        if (excursion != null) cancelShot(excursion);
        return excursion;
    }

    private static void cancelShot(Excursion excursion) {
        UUID shot = excursion.clock().pendingShot();
        if (shot != null) StratagemService.cancelBoundaryPenalty(shot);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onDeath(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            clearWarning(player, removeExcursion(player.getUUID()));
        }
    }

    @SubscribeEvent
    public static void onChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            clearWarning(player, removeExcursion(player.getUUID()));
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        removeExcursion(event.getEntity().getUUID());
    }

    @SubscribeEvent
    public static void onUnload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level) {
            EXCURSIONS.values().removeIf(excursion -> {
                if (!excursion.level().equals(level.dimension())) return false;
                cancelShot(excursion);
                return true;
            });
        }
    }

    @SubscribeEvent
    public static void onStopping(ServerStoppingEvent event) {
        EXCURSIONS.clear();
    }
}
