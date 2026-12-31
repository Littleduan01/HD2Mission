package com.myhd2.hd2mission.server;

import com.myhd2.hd2core.mission.MissionWorldLayout;
import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.core.EvacCountdownState;
import com.myhd2.hd2mission.core.ExtractionResult;
import com.myhd2.hd2mission.core.ExtractionRun;
import com.myhd2.hd2mission.core.ExtractionRun.Phase;
import com.myhd2.hd2mission.core.MissionLifeSnapshot;
import com.myhd2.hd2mission.core.MissionSquadRuntime;
import com.myhd2.hd2mission.core.PelicanFlight;
import com.myhd2.hd2mission.core.PelicanDive;
import com.myhd2.hd2mission.core.PelicanHoverMotion;
import com.myhd2.hd2mission.entity.PelicanEntity;
import com.myhd2.hd2mission.entity.PelicanHullPart;
import com.myhd2.hd2mission.registry.HD2MissionEntities;
import com.myhd2.hd2mission.network.EvacCountdownPayload;
import com.myhd2.hd2mission.network.EvacPanelAim;
import com.myhd2.hd2mission.network.EvacBeamPayload;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Server-thread owner of the extraction point, ship and transient result for a mission world. */
public final class ExtractionServer {
    private static final String RECOVERY = "hd2mission:pelican_recovery";
    private static final Map<ResourceKey<Level>, Mission> MISSIONS = new HashMap<>();
    private static final Set<UUID> DISMOUNTING = new HashSet<>();

    private ExtractionServer() {}

    private static final class Mission {
        final PelicanSite site;
        final ExtractionBeacon beacon;
        final Map<UUID, Long> lastAction = new HashMap<>();
        ExtractionRun run;
        ExtractionResult result;
        ExtractionObjectives.Gate gate;
        UUID shipId;
        UUID caller;
        final PelicanGunner gunner = new PelicanGunner();
        final Set<UUID> hull = new HashSet<>();
        final Set<UUID> hudViewers = new HashSet<>();
        boolean siteVerified;
        int totalArrivalTicks;
        boolean stowing;
        Vec3 supportVelocity = Vec3.ZERO;
        PelicanHoverMotion hoverMotion;
        PelicanDive dive;
        PelicanFlight.Pose pose;
        PelicanFlight.Homeward homeward;
        boolean smoke;
        boolean boardedAlertSent;
        boolean closed;
        String outcome = "none";

        Mission(PelicanSite site, ExtractionBeacon beacon) {
            this.site = site;
            this.beacon = beacon;
        }
    }

    public static ExtractionResult result(ServerLevel level) {
        Mission mission = MISSIONS.get(level.dimension());
        return mission == null ? null : mission.result;
    }

    static String configure(ServerLevel level, BlockPos block, boolean quick) {
        return configure(level, block, quick, null);
    }

    static String configure(ServerLevel level, BlockPos block, boolean quick, UUID testOwner) {
        if (!MissionLifeServer.isMissionWorld(level)) return "Extraction works in a mission world.";
        if (MISSIONS.containsKey(level.dimension())) return "This mission already has an extraction point.";
        PelicanSite site = new PelicanSite(block.immutable(), quick, false, testOwner);
        if (!site.safeLanding(level) || !site.routeClear(level, true)) {
            return "Landing or departure path is blocked, unsupported, outside the world, or unloaded.";
        }
        ExtractionBeacon beacon = ExtractionBeacon.findPad(level, block);
        if (beacon == null) return "The Destroyer needs a clear beacon drop at the centre of the Pelican site.";
        Mission installed = new Mission(site, beacon);
        installed.siteVerified = true;
        MISSIONS.put(level.dimension(), installed);
        return null;
    }

    static void considerGeneratedSite(ServerPlayer player, MissionWorldLayout.Site site) {
        ServerLevel level = player.serverLevel();
        if (!player.isAlive() || player.isSpectator()) return;
        Mission existing = MISSIONS.get(level.dimension());
        if (existing != null) {
            if (!existing.closed && !existing.smoke && !existing.stowing
                    && eligible(player, level, MissionLifeServer.peek(level))
                    && ExtractionObjectives.check(level, existing.site.allowNoPrimary()).allowed()) {
                PacketDistributor.sendToPlayer(player,
                        new EvacBeamPayload(level.dimension().location(), existing.beacon.position(), true));
            }
            return;
        }
        if (!"north".equals(site.facing())) return;
        BlockPos feet = site.feet();
        PelicanSite pelicanSite = new PelicanSite(feet.immutable(), false, false, null);
        PelicanSite.FlightSpace siteSpace = pelicanSite.landingSpace(level);
        if (siteSpace == PelicanSite.FlightSpace.BLOCKED) return;
        ExtractionBeacon beacon = ExtractionBeacon.forGeneratedPad(level, feet);
        if (beacon == null) return;
        Mission installed = new Mission(pelicanSite, beacon);
        installed.siteVerified = siteSpace == PelicanSite.FlightSpace.CLEAR;
        MISSIONS.put(level.dimension(), installed);
        HD2Mission.logger().info("[Extraction] Registered generated site in {} at {} (verified={})",
                level.dimension().location(), feet.toShortString(), installed.siteVerified);
        if (eligible(player, level, MissionLifeServer.peek(level))
                && ExtractionObjectives.check(level, false).allowed()) {
            PacketDistributor.sendToPlayer(player, new EvacBeamPayload(level.dimension().location(), feet, true));
        }
    }

    static String call(ServerPlayer player) {
        return "对准撤离信标屏幕：E 短撤离 02:00，Shift+E 长撤离 03:00。";
    }

    static Vec3 panelTarget(ServerPlayer player, boolean requireAim) {
        ServerLevel level = player.serverLevel();
        Mission mission = MISSIONS.get(level.dimension());
        if (mission == null || mission.closed || mission.result != null
                || (mission.run != null && !mission.run.isTerminal())
                || !mission.beacon.ready(level)
                || !eligible(player, level, MissionLifeServer.peek(level))) return null;
        Vec3 target = mission.beacon.screenCenter();
        if (!EvacPanelAim.canSeePrompt(player, target) || (requireAim && !EvacPanelAim.matches(player, target)))
            return null;
        return target;
    }

    static boolean callFromPanel(ServerPlayer player, ExtractionRun.Route route) {
        Vec3 panel = panelTarget(player, false);
        if (panel == null || !EvacPanelAim.canOperate(player, panel)) return false;
        ServerLevel level = player.serverLevel();
        Mission mission = MISSIONS.get(level.dimension());
        String error = start(level, mission, MissionLifeServer.now(level.getServer()), false, route);
        if (error != null) {
            player.displayClientMessage(Component.literal(error), true);
            return false;
        }
        mission.caller = player.getUUID();
        return true;
    }

    static String smoke(ServerLevel level) {
        Mission mission = MISSIONS.get(level.dimension());
        if (mission == null) return "Configure a test landing site first.";
        if (!mission.site.quick() || !level.players().isEmpty())
            return "The empty-ship smoke requires an empty quick-test mission.";
        return start(level, mission, MissionLifeServer.now(level.getServer()), true, ExtractionRun.Route.SHORT);
    }

    private static String start(ServerLevel level, Mission mission, long now, boolean smoke, ExtractionRun.Route route) {
        if (mission.closed || mission.result != null) return "This mission's extraction is closed.";
        if (mission.run != null && !mission.run.isTerminal()) return "Pelican is already on call.";
        var check = ExtractionObjectives.check(level, mission.site.allowNoPrimary());
        mission.gate = check.gate();
        if (!check.allowed()) return "Extraction locked: " + check.gate();
        if (!smoke && !mission.beacon.ready(level)) return "Await the Destroyer's evacuation beacon.";
        if (!mission.site.safeLanding(level) || !mission.site.routeClear(level, true)) {
            return "Pelican cannot clear the landing or departure route.";
        }
        Vec3 origin = mission.site.origin();
        Vec3 launch = smoke ? origin.add(0, 36, -16)
                : ExtractionLaunchOrigin.pelicanLaunchPoint(level, mission.site.testOwner());
        if (launch == null) return "正在等待可用的驱逐舰出发点。";
        var stable = PelicanFlight.hover(0);
        var anchor = origin.add(0, stable.y(), stable.z());
        if (launch.y <= anchor.y + 4) return "驱逐舰出发点太低，无法俯冲到该撤离点。";
        var dive = !smoke
                ? PelicanDive.aboveTerrain(point(launch), point(anchor))
                : new PelicanDive(point(launch), point(anchor));
        if (PelicanSite.diveSpace(level, dive.at(0), dive.at(0)) != PelicanSite.FlightSpace.CLEAR)
            return "驱逐舰周围没有可用的鹈鹕出发空间。";
        mission.dive = dive;
        MissionSquadRuntime life = MissionLifeServer.peek(level);
        boolean multiplayer = life != null && life.snapshot().players().size() > 1;
        int arrival = smoke ? 60 : mission.site.quick() ? 100 : route.arrivalTicks();
        int emptyBoard = smoke ? 80 : mission.site.quick() ? 400 : 1200;
        mission.totalArrivalTicks = arrival;
        mission.run = new ExtractionRun(UUID.randomUUID(), now,
                ExtractionRun.Timing.inbound(arrival, dive.ticks(), emptyBoard), multiplayer);
        mission.stowing = false;
        mission.gunner.stop();
        mission.smoke = smoke;
        mission.boardedAlertSent = false;
        mission.outcome = "none";
        com.myhd2.hd2core.mission.MissionPatrolSignals.setExtractionCalled(level.dimension(), true);
        announce(level, mission, "CALL_ACCEPTED");
        if (!smoke) {
            MissionAudio.extraction(level, mission.run, now, mission.site.origin());
            showHud(level, mission, now);
        }
        return null;
    }

    static String board(ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        Mission mission = MISSIONS.get(level.dimension());
        if (mission == null || mission.smoke || mission.run == null || mission.run.phase() != Phase.BOARDING)
            return "The ramp is not open.";
        long now = MissionLifeServer.now(level.getServer());
        if (!eligible(player, level, MissionLifeServer.peek(level)) || player.isPassenger()
                || !mission.site.inBoardingMouth(player.position()))
            return "Reach the tail ramp while alive and unseated.";
        if (!acceptAction(mission, player, now)) return null;
        PelicanEntity ship = ship(level, mission);
        if (ship == null || !PelicanSite.safePlayerPosition(level, mission.site.exit()))
            return "The boarding area is unavailable.";
        boolean firstBoarder = !mission.boardedAlertSent && !mission.run.hasBoarded();
        rememberRecovery(player, mission.site.exit());
        int seat = ship.boardSeat(player);
        if (seat < 0) {
            player.getPersistentData().remove(RECOVERY);
            return "鹈鹕-1 座位已满。";
        }
        player.displayClientMessage(Component.literal("已登上鹈鹕-1（" + (seat + 1) + " 号座）"), true);
        var life = MissionLifeServer.peek(level);
        if (firstBoarder && life != null && life.snapshot().players().size() > 1) {
            mission.boardedAlertSent = true;
            Component alert = Component.literal("[HD2] " + player.getGameProfile().getName()
                    + " 已登上鹈鹕-1，20 秒后起飞！请尽快登机！").withStyle(net.minecraft.ChatFormatting.GOLD);
            for (ServerPlayer mate : level.players()) {
                if (MissionLifeServer.belongsToMission(mate.getUUID(), level.dimension())) {
                    mate.sendSystemMessage(alert);
                }
            }
        }
        return null;
    }

    private static boolean acceptAction(Mission mission, ServerPlayer player, long now) {
        UUID playerId = player.getUUID();
        Long last = mission.lastAction.get(playerId);
        if (last != null && now - last < 8) return false;
        mission.lastAction.put(playerId, now);
        return true;
    }

    static boolean useTarget(ServerPlayer player, Entity target) {
        Mission mission = MISSIONS.get(player.serverLevel().dimension());
        if (mission == null || !mission.beacon.matches(target)) return false;
        player.displayClientMessage(Component.literal(call(player)), true);
        return true;
    }

    static void tick(MinecraftServer server) {
        long now = MissionLifeServer.now(server);
        EvacPanelServer.tick(server);
        for (UUID id : Set.copyOf(DISMOUNTING)) {
            DISMOUNTING.remove(id);
            ServerPlayer player = server.getPlayerList().getPlayer(id);
            if (player != null && !player.isPassenger()) relocate(player);
        }
        for (var iterator = MISSIONS.entrySet().iterator(); iterator.hasNext();) {
            var entry = iterator.next();
            ServerLevel level = server.getLevel(entry.getKey());
            if (level == null) {
                clearHud(server, entry.getValue(), entry.getKey());
                iterator.remove();
            } else if (!tickMission(level, entry.getValue(), now)) {
                iterator.remove();
            }
        }
    }

    private static void signal(ServerLevel level, Mission mission, boolean visible) {
        var packet = new EvacBeamPayload(level.dimension().location(), mission.beacon.position(), visible);
        var life = MissionLifeServer.peek(level);
        for (ServerPlayer player : level.players()) {
            if (!visible || eligible(player, level, life)) PacketDistributor.sendToPlayer(player, packet);
        }
    }

    private static void tickBeacon(ServerLevel level, Mission mission, MissionSquadRuntime life, long now) {
        if (mission.beacon.active()) {
            if (mission.beacon.tick(level, now)) {
                // The client uses the nearby white key icon before interaction and
                // reserves the screen surface for the arrows during interaction.
                HD2Mission.logger().info("[Extraction] world={} Evacuation beacon ready at {}",
                        level.dimension().location(), mission.beacon.position().toShortString());
            }
            if (now % 20 == 0 && !mission.smoke) signal(level, mission, true);
            return;
        }
        if (now % 20 != 0 || life == null || level.players().stream().noneMatch(player -> eligible(player, level, life)))
            return;
        var objective = ExtractionObjectives.check(level, mission.site.allowNoPrimary());
        if (!objective.allowed()) return;
        if (!mission.smoke) signal(level, mission, true);
        Vec3 muzzle = ExtractionLaunchOrigin.launchPoint(level, mission.site.testOwner());
        if (muzzle != null && mission.beacon.launch(level, now, muzzle)) {
            HD2Mission.logger().info("[Extraction] world={} Evacuation beacon launched from ship muzzle {} to {}",
                    level.dimension().location(), muzzle, mission.beacon.position().toShortString());
        }
    }

    private static boolean tickMission(ServerLevel level, Mission mission, long now) {
        MissionSquadRuntime life = MissionLifeServer.peek(level);
        boolean wiped = life != null && life.isSquadWiped();
        if (wiped && !mission.closed) close(level, mission, "SQUAD_WIPED", now);
        if (!mission.closed && !mission.siteVerified && now % 20 == 0) {
            PelicanSite.FlightSpace siteSpace = mission.site.landingSpace(level);
            if (siteSpace == PelicanSite.FlightSpace.CLEAR) {
                mission.siteVerified = true;
                HD2Mission.logger().info("[Extraction] Verified generated site in {} at {}",
                        level.dimension().location(), mission.site.block().toShortString());
            } else if (siteSpace == PelicanSite.FlightSpace.BLOCKED) {
                mission.beacon.clear(level);
                clearHud(level.getServer(), mission, level.dimension());
                HD2Mission.logger().warn("[Extraction] Discarded blocked generated site in {} at {}",
                        level.dimension().location(), mission.site.block().toShortString());
                return false;
            }
        }
        if (mission.closed) mission.beacon.clear(level);
        else if (mission.stowing) mission.beacon.tickRetraction(level, now);
        else tickBeacon(level, mission, life, now);
        ExtractionRun run = mission.run;
        if (run == null || run.isTerminal()) return true;
        if (mission.smoke && !level.players().isEmpty()) {
            abort(level, mission, "SMOKE_PLAYER_ENTERED");
            return true;
        }
        PelicanEntity ship = ship(level, mission);
        if (mission.shipId != null && ship == null && run.phase() != Phase.APPROACH) {
            abort(level, mission, "SHIP_MISSING");
            return true;
        }

        Set<UUID> living = new HashSet<>();
        boolean present = mission.smoke;
        ServerPlayer supportTarget = null;
        double nearest = Double.MAX_VALUE;
        for (ServerPlayer player : level.players()) {
            if (!eligible(player, level, life)) continue;
            living.add(player.getUUID());
            if (mission.site.insideHold(player.position())) present = true;
            double distance = mission.site.origin().distanceToSqr(player.position());
            if (player.getUUID().equals(mission.caller)
                    || ((supportTarget == null || !supportTarget.getUUID().equals(mission.caller))
                    && distance < nearest)) {
                supportTarget = player;
                nearest = distance;
            }
        }
        Phase previous = run.phase();
        boolean finishing = previous == Phase.DEPARTING && run.remaining(now) == 0;
        if (finishing && life == null) {
            abort(level, mission, "LIFE_SNAPSHOT_UNAVAILABLE");
            return true;
        }
        if (now % 20 == 0 || finishing || (previous == Phase.WAITING && present && run.remaining(now) <= 1)) {
            mission.gate = ExtractionObjectives.check(level, mission.site.allowNoPrimary()).gate();
        }
        if (mission.gate != ExtractionObjectives.Gate.READY) {
            abort(level, mission, "OBJECTIVE_" + mission.gate);
            return true;
        }

        boolean backAtApproach = true;
        // Once launched the ship is visible: its physical path must advance with the run clock.
        if (previous == Phase.APPROACH) {
            int age = run.approachElapsed() + 1;
            if (!advanceDive(level, mission, ship, age)) {
                abort(level, mission, "DIVE_ROUTE_OBSTRUCTED");
                return true;
            }
            ship = ship(level, mission);
            if (ship != null && !mission.smoke && (!present || mission.dive.inBankedDescent(age))) {
                // Outside the zone use repeating support immediately, without teleporting off the dive path.
                mission.gunner.tick(level, ship, !present, now);
            }
        } else if (ship != null) {
            if (previous == Phase.LANDING && present || previous == Phase.DEPARTING) {
                int age = (int) (now - run.phaseSince());
                PelicanFlight.Pose next = previous == Phase.LANDING
                        ? PelicanFlight.landing(age) : mission.homeward.at(age);
                if (!mission.site.stepClear(level, mission.pose, next)) {
                    abort(level, mission, "ROUTE_OBSTRUCTED");
                    return true;
                }
                mission.pose = next;
                ship.pose(mission.site.origin(), next, mission.site.exit());
            } else if (previous == Phase.HOVERING && present) {
                if (!tickHover(level, mission, ship, now)) {
                    abort(level, mission, "HOVER_ROUTE_OBSTRUCTED");
                    return true;
                }
                if (!mission.smoke) mission.gunner.tick(level, ship, false, now);
            } else if (previous == Phase.SUPPORTING) {
                backAtApproach = support(level, mission, ship, present, supportTarget, now);
            } else if (previous == Phase.BOARDING && !mission.smoke) {
                for (ServerPlayer player : level.players()) {
                    if (living.contains(player.getUUID()) && !player.isPassenger()
                            && mission.site.inBoardingMouth(player.position())) board(player);
                }
            }
        }

        Set<UUID> seated = new HashSet<>();
        boolean boardingInProgress = false;
        if (ship != null) {
            for (Entity rider : ship.getPassengers()) {
                if (rider instanceof ServerPlayer player && living.contains(player.getUUID())) {
                    if (ship.seated(player)) seated.add(player.getUUID());
                    else boardingInProgress = true;
                }
            }
        }
        if (life != null && (life.snapshot().players().size() > 1 || living.size() > 1)) {
            run.markMultiplayer();
        }
        boolean wasBoarded = run.hasBoarded();
        boolean hadAbsence = run.absenceRemaining() > 0;
        run.tick(now, present, true, wiped, living, seated, life != null && life.activePodCount() > 0,
                backAtApproach, boardingInProgress);
        if (previous != run.phase()) transition(level, mission, ship, life, now);
        if (!mission.smoke && (previous!=run.phase() || run.phase()==Phase.BOARDING))
            MissionAudio.extraction(level,run,now,mission.site.origin());
        if (previous == run.phase() && !run.isTerminal()
                && (now % 4 == 0 || wasBoarded != run.hasBoarded() || hadAbsence != (run.absenceRemaining() > 0))) {
            showHud(level, mission, now);
        }
        return true;
    }

    private static PelicanDive.Point point(Vec3 pos) {
        return new PelicanDive.Point(pos.x, pos.y, pos.z);
    }

    private static boolean advanceDive(ServerLevel level, Mission mission, PelicanEntity ship, int age) {
        PelicanDive.Frame frame = mission.dive.at(age);
        var space = PelicanSite.diveSpace(level, mission.dive.at(age - 1), frame);
        if (space == PelicanSite.FlightSpace.BLOCKED) return false;
        if (space == PelicanSite.FlightSpace.UNLOADED) {
            // The logical approach continues through idle regions without adding chunk tickets.
            // There is no colliding ship until it reaches the next actively loaded segment.
            if (ship != null) ship.discard();
            mission.shipId = null;
            return age > 0 && age < mission.dive.ticks();
        }
        boolean spawning = ship == null;
        if (spawning) ship = new PelicanEntity(HD2MissionEntities.PELICAN.get(), level);
        var at = frame.position();
        ship.pose(new Vec3(at.x(), at.y(), at.z()),
                new PelicanFlight.Pose(0, 0, frame.pitch(), PelicanFlight.VISUAL_APPROACH, frame.animationAge(),
                        0, frame.yaw(), frame.roll()),
                mission.site.exit());
        if (spawning) {
            if (!level.addFreshEntity(ship)) return false;
            mission.shipId = ship.getUUID();
        }
        return true;
    }

    private static boolean tickHover(ServerLevel level, Mission mission, PelicanEntity ship, long now) {
        int age = (int) (now - mission.run.phaseSince());
        var pose = PelicanFlight.hover(age);
        Vec3 origin = mission.site.origin();
        Vec3 anchor = origin.add(0, pose.y(), pose.z());
        var sample = mission.hoverMotion.sample(age);
        Vec3 next = anchor.add(sample.x(), sample.y(), sample.z());
        if (!mission.site.hoverStepClear(level, ship.position(), next)) {
            if (!mission.site.stepClear(level, ship.position(), anchor)) return false;
            sample = PelicanHoverMotion.NEUTRAL;
        }
        ship.hover(origin, age, mission.site.exit(), sample);
        mission.pose = pose;
        return true;
    }

    private static boolean support(ServerLevel level, Mission mission, PelicanEntity ship,
                                   boolean present, ServerPlayer target, long now) {
        long age = now - mission.run.phaseSince();
        PelicanFlight.Pose stable = PelicanFlight.hover(0);
        Vec3 anchor = mission.site.origin().add(0, stable.y(), stable.z());
        Vec3 current = ship.position();
        Vec3 destination = present || target == null ? anchor : supportDestination(level, current, target, age);
        Vec3 delta = destination.subtract(current);
        // Damp the steering input and limit vertical changes separately from the horizontal drift.
        Vec3 velocity = mission.supportVelocity.lerp(delta.scale(.12), .16);
        Vec3 flat = new Vec3(velocity.x, 0, velocity.z);
        if (flat.lengthSqr() > .42 * .42) flat = flat.normalize().scale(.42);
        velocity = flat.add(0, Math.clamp(velocity.y, -.18, .18), 0);
        Vec3 next = delta.lengthSqr() < .11 * .11 ? destination : current.add(velocity);
        if (!mission.site.stepClear(level, current, next)) {
            next = current.add(0, .16, 0);
            if (!mission.site.stepClear(level, current, next)) next = current;
        }
        mission.supportVelocity = next.subtract(current);
        ship.pose(next, new PelicanFlight.Pose(0, 0, 0, PelicanFlight.VISUAL_HOVER, (int) age),
                mission.site.exit());
        if (!present && !mission.smoke) mission.gunner.tick(level, ship, true, now);
        else mission.gunner.stop();
        if (present && next.distanceToSqr(anchor) < 1.0e-6) {
            mission.pose = stable;
            mission.supportVelocity = Vec3.ZERO;
            return true;
        }
        return false;
    }

    private static Vec3 supportDestination(ServerLevel level, Vec3 current, ServerPlayer target, long age) {
        var offset = PelicanFlight.supportOffset(age, 1);
        double x = target.getX() + offset.x();
        double z = target.getZ() + offset.z();
        BlockPos below = BlockPos.containing(x, 0, z);
        if (!level.getChunkSource().hasChunk(below.getX() >> 4, below.getZ() >> 4)) return current;
        double terrain = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, below.getX(), below.getZ());
        return new Vec3(x, Math.min(terrain + PelicanFlight.SUPPORT_HEIGHT, level.getMaxBuildHeight() - 10), z);
    }

    private static void transition(ServerLevel level, Mission mission, PelicanEntity ship,
                                   MissionSquadRuntime life, long now) {
        ExtractionRun run = mission.run;
        switch (run.phase()) {
            case APPROACH -> {
                if (!mission.smoke) {
                    Vec3 port = ExtractionLaunchOrigin.pelicanLaunchPoint(level, mission.site.testOwner());
                    if (port == null || port.y <= mission.site.origin().y + PelicanFlight.HOVER_HEIGHT + 4) {
                        abort(level, mission, "DIVE_LAUNCH_UNAVAILABLE");
                        return;
                    }
                    mission.dive = mission.dive.launchFrom(point(port));
                }
                if (!mission.site.safeLanding(level) || !advanceDive(level, mission, null, 0)) {
                    abort(level, mission, "DIVE_LAUNCH_BLOCKED");
                    return;
                }
                if (!mission.smoke) {
                    HD2Mission.logger().info("[Extraction] world={} Pelican diving from destroyer at {} toward {}",
                            level.dimension().location(), mission.dive.at(0).position(),
                            mission.dive.at(mission.dive.ticks()).position());
                }
            }
            case HOVERING, SUPPORTING -> {
                if (ship == null) {
                    abort(level, mission, "HOVER_ANCHOR_UNLOADED");
                    return;
                }
                mission.supportVelocity = Vec3.ZERO;
                if (run.phase() == Phase.HOVERING) {
                    mission.pose = PelicanFlight.hover(0);
                    UUID attempt = run.id();
                    mission.hoverMotion = new PelicanHoverMotion(attempt.getMostSignificantBits()
                            ^ Long.rotateLeft(attempt.getLeastSignificantBits(), 17) ^ now);
                    ship.pose(mission.site.origin(), mission.pose, mission.site.exit());
                }
                // An empty pad can go straight from approach to support. Stow the beacon either way.
                if (!mission.smoke && !mission.stowing && mission.site.insideHold(mission.beacon.screenCenter())) {
                    mission.beacon.retract(level, now);
                    mission.stowing = true;
                    signal(level, mission, false);
                }
            }
            case LANDING -> mission.pose = PelicanFlight.landing(0);
            case BOARDING -> {
                mission.pose = new PelicanFlight.Pose(0, 0, 0, 1, 0);
                ship.pose(mission.site.origin(), mission.pose, mission.site.exit());
                mission.gunner.stop();
                if (!mission.smoke && !spawnHull(level, mission, ship)) {
                    abort(level, mission, "HULL_SPAWN_REJECTED");
                    return;
                }
                if (!mission.smoke) {
                    NeoForge.EVENT_BUS.post(new PelicanLandedEvent(level, mission.site.origin(), now, PelicanSite.HOLD_RADIUS));
                }
            }
            case DEPARTING -> {
                Vec3 port = mission.smoke ? null : ExtractionLaunchOrigin.pelicanLaunchPoint(level, mission.site.testOwner());
                if (port == null) {
                    var launch = mission.dive.at(0).position();
                    port = new Vec3(launch.x(), launch.y(), launch.z());
                }
                mission.homeward = mission.site.homeward(level, port);
                if (mission.homeward == null || !PelicanSite.safePlayerPosition(level, mission.site.exit())) {
                    abort(level, mission, "DEPARTURE_BLOCKED");
                    return;
                }
                for (Entity rider : List.copyOf(ship.getPassengers())) {
                    if (rider instanceof ServerPlayer player && !run.departed().contains(player.getUUID())) release(ship, player);
                }
                clearHull(level, mission);
                ship.lockPassengers(mission.homeward.heading());
                mission.pose = mission.homeward.at(0);
                ship.pose(mission.site.origin(), mission.pose, mission.site.exit());
            }
            case COMPLETE -> {
                mission.beacon.clear(level);
                var objective = ExtractionObjectives.check(level, mission.site.allowNoPrimary()).objectives();
                if (objective == null || life == null) {
                    // Terminal state without a valid human squad/objective snapshot has no result.
                    close(level, mission, "FINAL_SNAPSHOT_UNAVAILABLE", now);
                    clearShip(level, mission);
                    announce(level, mission, mission.outcome);
                    return;
                }
                MissionLifeSnapshot snapshot = life.snapshot();
                Set<UUID> omitted = new HashSet<>();
                for (var member : snapshot.players()) omitted.add(member.playerId());
                omitted.removeAll(run.departed());
                mission.result = new ExtractionResult(MissionLifeServer.missionKey(level), run.id(), now,
                        run.departed(), omitted, objective, snapshot);
                MissionBannerServer.broadcastMissionComplete(level);
                close(level, mission, "EXTRACTED", now);
                clearShip(level, mission);
            }
            case ABORTED -> {
                com.myhd2.hd2core.mission.MissionPatrolSignals.setExtractionCalled(level.dimension(), false);
                mission.outcome = run.abortReason().name();
                clearShip(level, mission);
                reopenBeacon(level, mission);
            }
            default -> { }
        }
        announce(level, mission, mission.outcome);
        showHud(level, mission, now);
    }

    private static boolean eligible(ServerPlayer player, ServerLevel level, MissionSquadRuntime life) {
        if (life == null || player.serverLevel() != level || !player.isAlive() || player.isSpectator()
                || !MissionLifeServer.belongsToMission(player.getUUID(), level.dimension())) return false;
        var state = life.playerLifeState(player.getUUID());
        return state != null && state.countsLiving();
    }

    private static PelicanEntity ship(ServerLevel level, Mission mission) {
        return mission.shipId != null && level.getEntity(mission.shipId) instanceof PelicanEntity ship
                && ship.isAlive() ? ship : null;
    }

    private static boolean spawnHull(ServerLevel level, Mission mission, PelicanEntity ship) {
        for (int i = 0; i < PelicanHullPart.count(); i++) {
            PelicanHullPart part = PelicanHullPart.create(level, ship, i);
            if (!level.addFreshEntity(part)) {
                clearHull(level, mission);
                return false;
            }
            mission.hull.add(part.getUUID());
        }
        return true;
    }

    private static void clearHull(ServerLevel level, Mission mission) {
        for (UUID id : mission.hull) ExtractionBeacon.discard(level, id);
        mission.hull.clear();
    }

    private static void clearShip(ServerLevel level, Mission mission) {
        clearHull(level, mission);
        mission.gunner.stop();
        clearHud(level.getServer(), mission, level.dimension());
        PelicanEntity ship = ship(level, mission);
        mission.shipId = null;
        if (ship == null) return;
        for (Entity rider : List.copyOf(ship.getPassengers())) {
            if (rider instanceof ServerPlayer player) release(ship, player);
        }
        ship.discard();
    }

    private static void abort(ServerLevel level, Mission mission, String reason) {
        if (mission.run == null || !mission.run.abort()) return;
        if (!mission.smoke) MissionAudio.extraction(level,mission.run,MissionLifeServer.now(level.getServer()),mission.site.origin());
        mission.outcome = reason;
        clearShip(level, mission);
        reopenBeacon(level, mission);
        announce(level, mission, reason);
        showHud(level, mission, MissionLifeServer.now(level.getServer()));
    }

    private static void reopenBeacon(ServerLevel level, Mission mission) {
        if (mission.stowing && !mission.closed) {
            mission.beacon.clear(level);
            mission.stowing = false;
        }
    }

    private static void close(ServerLevel level, Mission mission, String outcome, long now) {
        MissionAudio.close(level);
        if (mission != null) {
            if (mission.closed) return;
            mission.closed = true;
            com.myhd2.hd2core.mission.MissionPatrolSignals.setExtractionCalled(level.dimension(), false);
            mission.outcome = outcome;
            clearHud(level.getServer(), mission, level.dimension());
        }
        var runtime = MissionLifeServer.peek(level);
        ExtractionResult result = mission == null ? null : mission.result;
        UUID attempt = mission == null || mission.run == null ? UUID.randomUUID() : mission.run.id();
        ExtractionWorldData.publish(level, outcome, attempt, now, result,
                result != null ? result.life() : runtime == null ? null : runtime.snapshot());
    }

    static void squadWiped(ServerLevel level, long now) {
        close(level, MISSIONS.get(level.dimension()), "SQUAD_WIPED", now);
    }

    static void cancel(ServerLevel level) {
        Mission mission = MISSIONS.get(level.dimension());
        if (!MissionLifeServer.isMissionWorld(level)) return;
        close(level, mission, "MISSION_CANCELLED", MissionLifeServer.now(level.getServer()));
        if (mission == null) return;
        mission.beacon.clear(level);
        abort(level, mission, "MISSION_CANCELLED");
    }

    static void unload(ServerLevel level) {
        EvacPanelServer.closeLevel(level);
        Mission mission = MISSIONS.remove(level.dimension());
        if (MissionLifeServer.isMissionWorld(level)) {
            close(level, mission, "WORLD_UNLOADED", MissionLifeServer.now(level.getServer()));
        }
        if (mission != null) {
            mission.beacon.clear(level);
            clearHud(level.getServer(), mission, level.dimension());
            abort(level, mission, "WORLD_UNLOADED");
        }
    }

    static void stop(MinecraftServer server) {
        for (ServerLevel level : server.getAllLevels()) unload(level);
        MISSIONS.clear();
        DISMOUNTING.clear();
        EvacPanelServer.stop();
    }

    static void leave(ServerPlayer player) {
        EvacPanelServer.close(player);
        if (player.getVehicle() instanceof PelicanEntity ship) release(ship, player);
        else relocate(player);
        DISMOUNTING.remove(player.getUUID());
        Mission mission = MISSIONS.get(player.serverLevel().dimension());
        if (mission != null) {
            mission.lastAction.remove(player.getUUID());
            if (mission.hudViewers.remove(player.getUUID())) {
                hideHudPlayer(player, player.serverLevel().dimension());
            }
        }
    }

    static void leaveWorld(ServerPlayer player, ResourceKey<Level> previous) {
        EvacPanelServer.close(player);
        if (player.getVehicle() instanceof PelicanEntity ship && ship.level().dimension().equals(previous)) {
            ship.release(player);
        }
        DISMOUNTING.remove(player.getUUID());
        Mission mission = MISSIONS.get(previous);
        if (mission != null) {
            mission.lastAction.remove(player.getUUID());
            if (mission.hudViewers.remove(player.getUUID())) {
                hideHudPlayer(player, previous);
            }
        }
        player.getPersistentData().remove(RECOVERY);
    }

    static void recoverOnLogin(ServerPlayer player) {
        if (player.getPersistentData().contains(RECOVERY)) relocate(player);
    }

    private static void rememberRecovery(ServerPlayer player, Vec3 exit) {
        CompoundTag recovery = new CompoundTag();
        recovery.putString("world", player.serverLevel().dimension().location().toString());
        recovery.putLong("block", BlockPos.containing(exit).asLong());
        player.getPersistentData().put(RECOVERY, recovery);
    }

    private static void release(PelicanEntity ship, ServerPlayer player) {
        ship.release(player);
        relocate(player);
    }

    private static void relocate(ServerPlayer player) {
        CompoundTag data = player.getPersistentData();
        if (!data.contains(RECOVERY)) return;
        CompoundTag recovery = data.getCompound(RECOVERY);
        ServerLevel level = player.serverLevel();
        if (!player.isAlive() || !level.dimension().location().toString().equals(recovery.getString("world"))) {
            data.remove(RECOVERY);
            return;
        }
        Vec3 target = recoveryNear(level, BlockPos.of(recovery.getLong("block")), false);
        if (target == null) target = recoveryNear(level, level.getSharedSpawnPos(), true);
        if (target == null) {
            // If the entire landing area has become unsafe, use the local worker's base world
            // as the emergency dismount. This is ordinary dimension movement, with no result.
            ServerLevel workerBase = level.getServer().overworld();
            target = recoveryNear(workerBase, workerBase.getSharedSpawnPos(), true);
            if (target == null) {
                HD2Mission.logger().warn("[Extraction] No safe recovery position in {} or worker base",
                        level.dimension().location());
                player.resetFallDistance();
                return;
            }
            data.remove(RECOVERY);
            player.teleportTo(workerBase, target.x, target.y, target.z, player.getYRot(), player.getXRot());
        } else {
            data.remove(RECOVERY);
            player.teleportTo(target.x, target.y, target.z);
        }
        player.resetFallDistance();
    }

    private static Vec3 recoveryNear(ServerLevel level, BlockPos center, boolean surface) {
        for (BlockPos pos : BlockPos.spiralAround(center, 6, Direction.EAST, Direction.SOUTH)) {
            if (!level.getChunkSource().hasChunk(pos.getX() >> 4, pos.getZ() >> 4)) continue;
            int y = surface ? level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, pos.getX(), pos.getZ())
                    : pos.getY();
            Vec3 target = Vec3.atBottomCenterOf(pos.atY(y));
            if (PelicanSite.safePlayerPosition(level, target)) return target;
        }
        return null;
    }

    static void onDismount(ServerPlayer player) {
        // External removal also dismounts living passengers during flight. The next server
        // tick restores their saved exit even if the ship has already been discarded.
        DISMOUNTING.add(player.getUUID());
    }

    static String status(ServerLevel level) {
        Mission mission = MISSIONS.get(level.dimension());
        if (mission == null) return "Extraction unavailable: NO_SITE";
        var gate = ExtractionObjectives.check(level, mission.site.allowNoPrimary()).gate();
        ExtractionRun run = mission.run;
        long now = MissionLifeServer.now(level.getServer());
        return "Extraction gate=" + gate + " beacon=" + (mission.closed ? "CLOSED" : mission.beacon.stage(level, now))
                + " beacon_pos=" + mission.beacon.position().toShortString() + " ramp=" + mission.site.ramp().toShortString()
                + " phase=" + (run == null ? "IDLE" : run.phase()) + " ship=" + (ship(level, mission) == null ? 0 : 1)
                + " result=" + (mission.result == null ? 0 : 1) + " outcome=" + mission.outcome
                + (run == null ? "" : " remaining=" + run.remaining(MissionLifeServer.now(level.getServer())));
    }

    private static void announce(ServerLevel level, Mission mission, String reason) {
        HD2Mission.logger().info("[Extraction] world={} attempt={} phase={} ship={} smoke={} reason={}",
                level.dimension().location(), mission.run.id(), mission.run.phase(),
                mission.shipId != null, mission.smoke, reason);
    }

    private static void showHud(ServerLevel level, Mission mission, long now) {
        if (mission.smoke || mission.run == null) return;
        ExtractionRun run = mission.run;
        var life = MissionLifeServer.peek(level);
        if (run.isTerminal()) {
            String terminalMsg = run.phase() == Phase.COMPLETE
                    ? (mission.result == null ? "撤离结果不可用" : "撤离完成")
                    : "撤离取消  " + mission.outcome;
            var text = Component.literal(terminalMsg).withStyle(net.minecraft.ChatFormatting.YELLOW);
            for (ServerPlayer player : level.players()) {
                if (eligible(player, level, life)) player.displayClientMessage(text, true);
            }
            if (mission.closed || run.phase() == Phase.COMPLETE) {
                clearHud(level.getServer(), mission, level.dimension());
                return;
            }
        }
        EvacCountdownState state = EvacCountdownState.fromRun(
                run, now, mission.totalArrivalTicks, mission.dive == null ? 0 : mission.dive.ticks());
        boolean hasScreen = !mission.closed && !mission.stowing && mission.beacon.ready(level);
        Vec3 screenCenter = hasScreen ? mission.beacon.screenCenter() : null;
        var payload = new EvacCountdownPayload(level.dimension().location(), state, screenCenter);
        Set<UUID> recipients = new HashSet<>();
        for (ServerPlayer player : level.players()) {
            if (!hudRecipient(player, level)) continue;
            recipients.add(player.getUUID());
            mission.hudViewers.add(player.getUUID());
            PacketDistributor.sendToPlayer(player, payload);
        }
        for (UUID id : Set.copyOf(mission.hudViewers)) {
            if (recipients.contains(id)) continue;
            mission.hudViewers.remove(id);
            hideHud(level.getServer(), level.dimension(), id);
        }
        if (run.phase() == Phase.ABORTED) {
            mission.hudViewers.clear();
        }
    }

    private static boolean hudRecipient(ServerPlayer player, ServerLevel level) {
        return player.serverLevel() == level
                && player.connection != null
                && player.connection.isAcceptingMessages()
                && MissionLifeServer.belongsToMission(player.getUUID(), level.dimension());
    }

    private static void clearHud(MinecraftServer server, Mission mission, ResourceKey<Level> dimension) {
        for (UUID id : mission.hudViewers) hideHud(server, dimension, id);
        mission.hudViewers.clear();
    }

    private static void hideHud(MinecraftServer server, ResourceKey<Level> dimension, UUID id) {
        ServerPlayer player = server.getPlayerList().getPlayer(id);
        if (player != null) hideHudPlayer(player, dimension);
    }

    private static void hideHudPlayer(ServerPlayer player, ResourceKey<Level> dimension) {
        if (player.connection != null && player.connection.isAcceptingMessages()) {
            PacketDistributor.sendToPlayer(player, EvacCountdownPayload.hidden(dimension.location()));
        }
    }
}
