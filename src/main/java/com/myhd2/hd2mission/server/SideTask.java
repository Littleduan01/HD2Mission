package com.myhd2.hd2mission.server;

import com.myhd2.hd2mission.network.SideFogPayload;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** One optional side site per Worker attempt. No main completion and no permanent rewards. */
final class SideTask implements FieldAccess.Task {
    private static final SoundEvent PATROL_RADIO = SoundEvent.createVariableRangeEvent(
            ResourceLocation.parse("hd2mission:patrol_radio"));
    private final String slot;
    private final SideDevices devices = new SideDevices();
    private final Set<UUID> fog = new HashSet<>(4);
    private SideGame game;
    private UUID attempt;
    private int published = -1, progress = -1;
    private long nextFog;
    private int lastFog;
    private boolean closed, credited;

    SideTask(String slot) { this.slot = slot; }

    private boolean valid(FieldAccess ctx) {
        if (closed || !ctx.has(slot) || ctx.attempt() == null) return false;
        if (game == null) {
            if (!ctx.visible(slot) || ctx.done(slot)) return false;
            game = SideGame.create(slot, ctx.seed());
            attempt = ctx.attempt();
        }
        return attempt.equals(ctx.attempt());
    }

    @Override public void tick(FieldAccess ctx) {
        if (!valid(ctx)) return;
        var round = new Session(ctx);
        game.tick(round);
        sync(round);
    }

    @Override public boolean use(FieldAccess ctx, ServerPlayer actor, String target) {
        if (actor == null || !slot.equals(target) || !valid(ctx) || ctx.done(slot) || !ctx.visible(slot)) return false;
        var round = new Session(ctx);
        if (!round.loaded || actor != round.member(actor.getUUID())) return false;
        devices.frame(ctx, round.anchor, game, true);
        boolean accepted = game.press(round, actor.getUUID());
        sync(round);
        return accepted;
    }

    private void sync(Session r) {
        var ctx = r.ctx;
        if (game.done()) {
            if (!credited) {
                credited = ctx.done(slot) || ctx.finish(slot);
                if (!credited) return;
                if (game instanceof SideExpedition.Passage) ctx.closeLane(r.pos(SideExpedition.Passage.EXIT));
                r.cue(SideGame.Cue.POWER, SideGame.PANEL);
            }
        } else {
            if (published != game.revision()) {
                published = game.revision();
                ctx.stage(slot, slot + "_" + Integer.toString(published, 36), game.hint());
            }
            if (progress != game.progress()) {
                progress = Math.clamp(game.progress(), 0, 99);
                ctx.progress(slot, progress);
            }
            if (r.order) ctx.requestModule(slot, "seal");
        }
        devices.frame(ctx, r.anchor, game, r.loaded);
        atmosphere(r);
    }

    private static void visibility(ServerPlayer p, BlockPos origin, int type) {
        if (p instanceof FakePlayer || p.connection == null || !p.connection.hasChannel(SideFogPayload.TYPE)) return;
        PacketDistributor.sendToPlayer(p, new SideFogPayload(p.level().dimension().location(), origin, type));
    }

    private void atmosphere(Session r) {
        int type = SideFogPayload.CLEAR;
        if (game instanceof SideExpedition.Fan && !game.done()) type = SideFogPayload.SPORES;
        if (game instanceof SideExpedition.Balloon b && b.squall(r.now())) type = SideFogPayload.ASH;
        if (game instanceof SideSurvey.Coolant && !game.done()) type = SideFogPayload.STEAM;
        if (type == SideFogPayload.CLEAR && fog.isEmpty() || type == lastFog && r.now() < nextFog) return;
        lastFog = type;
        nextFog = r.now() + 10;
        fog.removeIf(id -> r.member(id) == null);
        for (var p : r.players()) {
            if (r.loaded && type != SideFogPayload.CLEAR && p.within(22)) {
                visibility(r.member(p.id()), r.anchor, type);
                fog.add(p.id());
            } else if (fog.remove(p.id())) visibility(r.member(p.id()), r.anchor, SideFogPayload.CLEAR);
        }
    }

    @Override public void close(FieldAccess ctx) {
        if (closed) return;
        closed = true;
        if (game == null) return;
        game.close();
        if (attempt.equals(ctx.attempt())) {
            for (var p : ctx.members()) if (fog.contains(p.getUUID())) {
                visibility(p, ctx.at(slot), SideFogPayload.CLEAR);
            }
            ctx.clearPin(slot);
            devices.close(ctx.level());
        }
        fog.clear();
    }

    private SideGame.Player snapshot(ServerPlayer p, BlockPos anchor) {
        int capacity = 1; // One parcel may be carried by hand even when the pack is full.
        if (game instanceof SideStations.Haul) {
            for (int i = 9; i < 36 && capacity < 3; i++) if (p.getInventory().getItem(i).isEmpty()) capacity++;
        }
        return new SideGame.Player(p.getUUID(), p.getX() - anchor.getX() - .5, p.getY() - anchor.getY(),
                p.getZ() - anchor.getZ() - .5, p.isShiftKeyDown(), p.onGround(),
                p.isSprinting() || p.swinging || p.getAbilities().flying,
                Math.floorMod(Math.round(p.getYRot() / 90f), 4), capacity);
    }

    /** Synchronous adapter, discarded at the end of tick/use. The game keeps only UUIDs and values. */
    private final class Session implements SideGame.Round {
        final FieldAccess ctx;
        final ServerLevel level;
        final BlockPos anchor;
        final boolean loaded;
        final List<SideGame.Player> players = new ArrayList<>(4);
        boolean order;

        Session(FieldAccess ctx) {
            this.ctx = ctx;
            level = ctx.level();
            anchor = ctx.at(slot);
            boolean local = false;
            for (ServerPlayer p : ctx.members()) {
                if (p.level() != level || p.isSpectator() || !p.isAlive() || p.isPassenger()) continue;
                if (players.size() == 4) break;
                var actor = snapshot(p, anchor);
                players.add(actor);
                local |= actor.within(36);
            }
            loaded = local && SideDevices.loaded(level, anchor);
        }
        ServerPlayer member(UUID id) {
            for (ServerPlayer p : ctx.members()) if (p.getUUID().equals(id)) return p;
            return null;
        }
        @Override public long now() { return ctx.now(); }
        @Override public List<SideGame.Player> players() { return players; }
        private BlockPos pos(SideGame.Point local) {
            return anchor.offset(local.x(), local.y(), local.z());
        }
        private boolean sight(SideGame.Player actor, SideGame.Point target, boolean requireAim) {
            if (!loaded) return false;
            var p = member(actor.id());
            if (p == null) return false;
            BlockPos goal = pos(target);
            var end = Vec3.atCenterOf(goal);
            Vec3 eye = p.getEyePosition();
            if (requireAim && p.getLookAngle().dot(end.subtract(eye).normalize()) < .955) return false;
            var hit = level.clip(new ClipContext(eye, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
            if (hit.getType() == HitResult.Type.MISS || hit.getBlockPos().equals(goal)) return true;
            // Standing one block from a two-block cabinet, the ray enters its face at y + 1.06.
            // Never extend this exception to the distant survey target, an external wall or a floor.
            return !requireAim && hit.getBlockPos().equals(goal.above())
                    && devices.owns(level, goal) && devices.owns(level, hit.getBlockPos());
        }
        @Override public boolean clear(SideGame.Player p, SideGame.Point point) { return sight(p, point, false); }
        @Override public boolean aimed(SideGame.Player p, SideGame.Point point) { return sight(p, point, true); }
        @Override public void tell(UUID id, String message) {
            ServerPlayer p = member(id);
            if (p != null) ctx.message(p, message);
        }
        @Override public void radio(UUID id, String message) {
            ServerPlayer p = member(id);
            if (p == null) return;
            ctx.message(p, message);
            if (p.connection != null) p.playNotifySound(PATROL_RADIO, SoundSource.VOICE, 1f, 1f);
        }
        @Override public void cue(SideGame.Cue cue, SideGame.Point point) {
            if (!loaded) return;
            var sound = switch (cue) {
                case TAP -> SoundEvents.LEVER_CLICK;
                case LONG -> SoundEvents.PISTON_EXTEND;
                case ERROR -> SoundEvents.DISPENSER_FAIL;
                case POWER -> SoundEvents.COPPER_BULB_TURN_ON;
                case SCRATCH -> SoundEvents.SILVERFISH_AMBIENT;
                case ALERT -> SoundEvents.BELL_BLOCK;
            };
            level.playSound(null, pos(point), sound, SoundSource.BLOCKS, cue == SideGame.Cue.SCRATCH ? 1f : .67f, 1f);
        }
        @Override public void wave(int number, SideGame.Point point) {
            if (loaded) ctx.waveAt(slot, slot + "_w" + number, pos(point));
        }
        @Override public void pin(SideGame.Point point) {
            if (point == null) ctx.clearPin(slot);
            else ctx.pinpoint(slot, pos(point));
        }
        @Override public void orderSeal() { order = true; }
        @Override public UUID holder() { return ctx.holder(slot); }
        @Override public boolean consume(UUID player) {
            if (!(game instanceof SideStations.Vents vents) || !ctx.consume(slot, player)) return false;
            ctx.closeLane(anchor.offset(vents.point(vents.active).x(), 0, -10));
            return true;
        }
        @Override public boolean healTeam() {
            if (!loaded) return false;
            boolean wounded = false;
            for (var p : players) {
                var live = member(p.id());
                if (p.near(SideGame.PANEL, 4) && live != null && live.getHealth() < live.getMaxHealth()) wounded = true;
            }
            if (!wounded) return false;
            boolean restored = false;
            for (var p : players) {
                var live = member(p.id());
                if (live == null || !live.isAlive()) continue;
                float before = live.getHealth();
                if (before >= live.getMaxHealth()) continue;
                live.heal(live.getMaxHealth() - before);
                if (live.getHealth() > before) {
                    restored = true;
                    ctx.message(live, "救护站 · 已恢复生命值");
                }
            }
            if (restored) cue(SideGame.Cue.POWER, SideGame.PANEL);
            return restored;
        }
        @Override public void trackThreat() {
            // Sample a bounded local set per active member at 2 Hz for 20 s. No persistent enemy pointer.
            var seen = new ArrayList<LivingEntity>(16);
            BlockPos closest = null;
            double best = 24 * 24;
            for (var p : players) {
                var player = member(p.id());
                if (player == null) continue;
                seen.clear();
                level.getEntities(EntityTypeTest.forClass(LivingEntity.class), player.getBoundingBox().inflate(24),
                        e -> EnemyMarkServer.isMarkableEnemy(e) && e.getDeltaMovement().horizontalDistanceSqr() > .0001,
                        seen, 16);
                for (var e : seen) {
                    double distance = e.distanceToSqr(player);
                    if (distance < best) {
                        closest = e.blockPosition();
                        best = distance;
                    }
                }
            }
            if (closest != null) ctx.pinpoint(slot, closest);
            else ctx.clearPin(slot);
        }
        @Override public boolean sail(int fromZ, int toZ) {
            if (!loaded || Math.abs(toZ - fromZ) != 1) return false;
            int dz = toZ - fromZ;
            for (var p : players) if (SideSurvey.Ferry.aboard(p, fromZ)) {
                var passenger = member(p.id());
                if (passenger == null || passenger.connection == null || !passenger.isAlive()
                        || !level.noCollision(passenger, passenger.getBoundingBox().move(0, 0, dz))) return false;
            }
            if (!devices.dock(ctx, anchor, toZ + dz)) return false;
            for (var p : players) if (SideSurvey.Ferry.aboard(p, fromZ)) {
                var passenger = member(p.id());
                if (passenger != null) passenger.teleportTo(passenger.getX(), passenger.getY(), passenger.getZ() + dz);
            }
            return true;
        }
    }
}
