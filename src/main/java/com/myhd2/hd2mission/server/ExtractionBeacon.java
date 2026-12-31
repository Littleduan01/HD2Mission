package com.myhd2.hd2mission.server;

import com.myhd2.hd2mission.core.EvacBeaconTimeline;
import com.myhd2.hd2mission.core.EvacBeam;
import com.myhd2.hd2weapons.combat.DirectImpactDamageSource;
import com.myhd2.hd2weapons.combat.KillCredit;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Interaction;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomModelData;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.entity.PartEntity;
import org.joml.Vector3f;

import java.util.Comparator;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.BinaryOperator;

/**
 * Server-owned orbital drop using the client's existing display and interaction entity types.
 * Logical descent and deployment advance even while the pad chunk is unloaded; physical entities
 * materialize immediately when the pad chunk enters entity-ticking state without adding chunk tickets.
 */
final class ExtractionBeacon {
    private static final String TRANSIENT = "hd2mission_evac_transient";
    private static final double SCREEN_HEIGHT = (40.765 + 27.75) / 16 - EvacBeaconTimeline.EMBED_DEPTH;
    private static final double SCREEN_FORWARD = 0.2715;
    private static final double BEAM_HEIGHT = 24;
    // The airborne doors and plates reach 1.65 blocks from the asset's center during braking.
    private static final double CLEAR_HALF_WIDTH = 1.75;
    private static final float CONTACT_DAMAGE = 2000.0F;
    private static final int CONTACT_PENETRATION = 6;
    private static final KillCredit CONTACT_SOURCE = KillCredit.of(
            ResourceLocation.fromNamespaceAndPath("hd2mission", "evac_beacon_impact"), null);
    private static final DustParticleOptions BEAM_PULSE =
            new DustParticleOptions(new Vector3f(0.1F, 0.75F, 1F), 1.3F);

    private enum PadSpace { CLEAR, UNLOADED, BLOCKED }

    private final Vec3 pad;
    private final EvacBeaconTimeline timeline = new EvacBeaconTimeline();
    private UUID displayId;
    private UUID hitboxId;
    private UUID beamId;
    private Vec3 muzzle;
    private int shownModel;

    private ExtractionBeacon(Vec3 pad) {
        this.pad = pad;
    }

    static ExtractionBeacon findPad(ServerLevel level, BlockPos landing) {
        // Share the Pelican's exact touchdown point. Its approach retracts the terminal
        // before landing. A blocked centre must not silently move the panel off the map pin.
        Vec3 pad = Vec3.atBottomCenterOf(landing);
        double dropHeight = availableHeight(level, pad);
        return dropHeight >= 8 && padSpace(level, pad, dropHeight) == PadSpace.CLEAR
                ? new ExtractionBeacon(pad) : null;
    }

    /** Registers a Worker-generated pad before any player has loaded its chunk. */
    static ExtractionBeacon forGeneratedPad(ServerLevel level, BlockPos landing) {
        Vec3 pad = Vec3.atBottomCenterOf(landing);
        double dropHeight = availableHeight(level, pad);
        if (dropHeight < 8 || pad.y <= level.getMinBuildHeight()) return null;
        AABB air = airBox(pad, dropHeight);
        if (air.minY < level.getMinBuildHeight() || air.maxY > level.getMaxBuildHeight()
                || !level.getWorldBorder().isWithinBounds(air)) {
            return null;
        }
        return padSpace(level, pad, dropHeight) == PadSpace.BLOCKED ? null : new ExtractionBeacon(pad);
    }

    BlockPos position() {
        return BlockPos.containing(pad);
    }

    /** Center of the deployed screen's front, facing world +Z. */
    Vec3 screenCenter() {
        return pad.add(0, SCREEN_HEIGHT, SCREEN_FORWARD);
    }

    boolean canReach(Vec3 position) {
        return pad.distanceToSqr(position) <= 5 * 5;
    }

    boolean active() {
        return timeline.active();
    }

    boolean ready(ServerLevel level) {
        return loaded(level, displayId) && loaded(level, hitboxId);
    }

    boolean matches(Entity target) {
        return target.getUUID().equals(hitboxId);
    }

    String stage(ServerLevel level, long now) {
        if (ready(level)) return "READY";
        return switch (timeline.stageAt(now)) {
            case PENDING -> "PENDING";
            case IN_TRANSIT -> "IN_TRANSIT";
            case DROPPING -> "DROPPING";
            case DEPLOYING -> "DEPLOYING";
            case DEPLOYED -> "DEPLOYED_UNLOADED";
            case RETRACTING -> "RETRACTING";
            case RETRACTED -> "RETRACTED";
        };
    }

    boolean launch(ServerLevel level, long now, Vec3 launchPoint) {
        if (timeline.active() || timeline.retracted() || launchPoint == null
                || !Double.isFinite(launchPoint.x) || !Double.isFinite(launchPoint.y)
                || !Double.isFinite(launchPoint.z)) {
            return false;
        }
        double dropHeight = availableHeight(level, pad);
        if (dropHeight < 8) return false;
        PadSpace targetSpace = padSpace(level, pad, dropHeight);
        if (targetSpace == PadSpace.BLOCKED) return false;

        PadSpace muzzleSpace = flightSpace(level, flightBox(launchPoint));
        if (muzzleSpace == PadSpace.BLOCKED) return false;

        Vec3 dropTop = pad.add(0, dropHeight, 0);
        if (!timeline.launch(now, launchPoint.distanceTo(dropTop), dropHeight)) return false;
        muzzle = launchPoint;

        // Materialize the shot at its actual Destroyer cannon source when loaded.
        if (muzzleSpace == PadSpace.CLEAR) {
            Display.ItemDisplay display = spawnDisplay(level, launchPoint, EvacBeaconTimeline.STOWED_MODEL,
                    (float) (CLEAR_HALF_WIDTH * 2), (float) EvacBeaconTimeline.HEIGHT);
            if (display != null) {
                displayId = display.getUUID();
                shownModel = EvacBeaconTimeline.STOWED_MODEL;
            }
            level.playSound(null, BlockPos.containing(launchPoint), SoundEvents.FIREWORK_ROCKET_LAUNCH,
                    SoundSource.BLOCKS, 1.75F, 0.6F);
            level.sendParticles(ParticleTypes.FLASH, launchPoint.x, launchPoint.y, launchPoint.z,
                    1, 0, 0, 0, 0);
            level.sendParticles(ParticleTypes.POOF, launchPoint.x, launchPoint.y, launchPoint.z,
                    10, 0.22, 0.22, 0.22, 0.06);
        }
        return true;
    }

    private static Display.ItemDisplay spawnDisplay(ServerLevel level, Vec3 location,
            int model, float width, float height) {
        Display.ItemDisplay display = EntityType.ITEM_DISPLAY.create(level);
        if (display == null) return null;
        CompoundTag settings = display.saveWithoutId(new CompoundTag());
        settings.putString("item_display", "fixed");
        settings.putInt("teleport_duration", 2);
        settings.putFloat("view_range", 2);
        settings.putFloat("width", width);
        settings.putFloat("height", height);
        // The planted model's origin is inside solid terrain, below the visible screen.
        CompoundTag brightness = new CompoundTag();
        brightness.putInt("block", 15);
        brightness.putInt("sky", 15);
        settings.put("brightness", brightness);
        display.load(settings);
        display.getSlot(0).set(carrier(model));
        display.addTag(TRANSIENT);
        display.setPos(location);
        return level.addFreshEntity(display) ? display : null;
    }

    boolean tick(ServerLevel level, long now) {
        if (!timeline.active() || timeline.retracting() || timeline.retracted()) return false;
        Display.ItemDisplay display = display(level);
        EvacBeaconTimeline.Stage stage = timeline.stageAt(now);

        if (stage == EvacBeaconTimeline.Stage.IN_TRANSIT) {
            tickTransit(level, display, timeline.ageAt(now));
            return false;
        }

        if (stage == EvacBeaconTimeline.Stage.DROPPING) {
            PadSpace space = padSpace(level, pad, timeline.previousFallClearanceHeight(now));
            if (space == PadSpace.BLOCKED) {
                clear(level);
                return false;
            }
            if (space == PadSpace.UNLOADED) {
                timeline.consumeTouchdownImpact(now, false);
                dematerialize(level);
                return false;
            }
            int model = timeline.modelAt(now);
            double y = timeline.bodyYAt(pad.y, now);
            if (!placeBody(level, display, new Vec3(pad.x, y, pad.z), model)) {
                dematerialize(level);
                return false;
            }
            if (timeline.consumeTouchdownImpact(now, true)) {
                damageLandingContacts(level);
                level.playSound(null, position(), SoundEvents.ANVIL_LAND, SoundSource.BLOCKS, 0.7F, 1.2F);
                level.sendParticles(ParticleTypes.CLOUD, pad.x, pad.y + 0.2, pad.z, 14, 0.45, 0.1, 0.45, 0.03);
            }
            return false;
        }

        // DEPLOYING or DEPLOYED: logical touchdown has already completed.
        timeline.consumeTouchdownImpact(now, false);
        PadSpace space = padSpace(level, pad, 0);
        if (space == PadSpace.BLOCKED) {
            clear(level);
            return false;
        }
        if (space == PadSpace.UNLOADED) {
            dematerialize(level);
            return false;
        }

        Vec3 planted = new Vec3(pad.x, timeline.bodyYAt(pad.y, now), pad.z);
        int model = timeline.modelAt(now);
        if (!placeBody(level, display, planted, model)) {
            dematerialize(level);
            return false;
        }

        if (stage == EvacBeaconTimeline.Stage.DEPLOYING) {
            return false;
        }

        // Stage == DEPLOYED and pad chunk is CLEAR & entity-ticking.
        if (!loaded(level, hitboxId)) {
            Interaction hitbox = interaction(level, pad, 2F, (float) EvacBeaconTimeline.HEIGHT);
            if (hitbox == null) {
                dematerialize(level);
                return false;
            }
            hitboxId = hitbox.getUUID();
        }
        if (!loaded(level, beamId)) {
            Display.ItemDisplay beam = spawnDisplay(level, pad.add(0, EvacBeam.BASE, 0),
                   EvacBeaconTimeline.BEAM_MODEL, 0.5F, (float) BEAM_HEIGHT);
            if (beam != null) beamId = beam.getUUID();
        }
        if (beamId != null && now % 4 == 0) {
            pulseBeam(level, now);
        }
        if (timeline.consumeReadyAnnouncement(now, true)) {
            if (timeline.deployedJustNow(now)) {
                level.playSound(null, position(), SoundEvents.IRON_DOOR_OPEN, SoundSource.BLOCKS, 0.8F, 1F);
            }
            return true;
        }
        return false;
    }

    private void damageLandingContacts(ServerLevel level) {
        Entity beacon = display(level);
        if (beacon == null) return;

        // Measure the central shell against the surface before it embeds.
        AABB contactBox = flightBox(pad);
        Vec3 top = new Vec3(pad.x, contactBox.maxY, pad.z);
        Comparator<Entity> firstContact = Comparator
                .<Entity>comparingDouble(hitbox -> Math.min(contactBox.maxY, hitbox.getBoundingBox().maxY))
                .reversed()
                .thenComparingDouble(hitbox -> hitbox.getBoundingBox().distanceToSqr(top))
                .thenComparingInt(Entity::getId);
        BinaryOperator<Entity> chooseFirstContact = BinaryOperator.minBy(firstContact);
        Map<Integer, Entity> contacts = new TreeMap<>();
        for (Entity hitbox : level.getEntities(beacon, contactBox, Entity::isPickable)) {
            LivingEntity target = contactOwner(hitbox);
            if (target == null || !target.isAlive() || target.isSpectator()) continue;
            contacts.merge(target.getId(), hitbox, chooseFirstContact);
        }
        for (Entity hitbox : contacts.values()) {
            LivingEntity target = contactOwner(hitbox);
            if (target == null || !target.isAlive()) continue;
            AABB box = hitbox.getBoundingBox();
            Vec3 contact = new Vec3(Mth.clamp(pad.x, box.minX, box.maxX),
                    Math.min(contactBox.maxY, box.maxY), Mth.clamp(pad.z, box.minZ, box.maxZ));
            target.invulnerableTime = 0;
            hitbox.hurt(new DirectImpactDamageSource(beacon, null, hitbox, contact,
                    CONTACT_PENETRATION, CONTACT_SOURCE), CONTACT_DAMAGE);
        }
    }

    private static LivingEntity contactOwner(Entity hitbox) {
        if (hitbox instanceof PartEntity<?> part && part.getParent() instanceof LivingEntity living) {
            return living;
        }
        return hitbox instanceof LivingEntity living && !living.isMultipartEntity() ? living : null;
    }

    private Vec3 dropStart() {
        return pad.add(0, timeline.dropHeight(), 0);
    }

    private void tickTransit(ServerLevel level, Display.ItemDisplay display, long age) {
        if (muzzle == null) return;
        Vec3 target = dropStart();
        double progress = (double) age / Math.max(1, timeline.transitTicks());
        double arc = Math.clamp(level.getMaxBuildHeight() - Math.max(muzzle.y, target.y) - EvacBeaconTimeline.HEIGHT,
                0.0, 8.0);
        Vec3 position = muzzle.lerp(target, progress).add(0, 4 * progress * (1 - progress) * arc, 0);
        AABB route = flightBox(position);
        if (display != null) route = route.minmax(flightBox(display.position()));

        // Mid-flight is visual only. Skip unavailable or obstructed spans without adding tickets.
        if (flightSpace(level, route) != PadSpace.CLEAR
                || !placeBody(level, display, position, EvacBeaconTimeline.STOWED_MODEL)) {
            discard(level, displayId);
            displayId = null;
            shownModel = 0;
        } else if (age % 4 == 0) {
            level.sendParticles(ParticleTypes.POOF, position.x, position.y, position.z,
                    1, 0.08, 0.08, 0.08, 0);
        }
    }

    private boolean placeBody(ServerLevel level, Display.ItemDisplay display, Vec3 position, int model) {
        if (display != null) {
            display.setPos(position);
            showModel(display, model);
            return true;
        }
        Display.ItemDisplay created = spawnDisplay(level, position, model,
                (float) (CLEAR_HALF_WIDTH * 2), (float) EvacBeaconTimeline.HEIGHT);
        if (created == null) return false;
        displayId = created.getUUID();
        shownModel = model;
        return true;
    }

    void retract(ServerLevel level, long now) {
        boolean hadTerminal = hitboxId != null;
        discard(level, hitboxId);
        discard(level, beamId);
        hitboxId = null;
        beamId = null;
        if (!timeline.beginRetract(now, hadTerminal)) {
            if (timeline.retracted()) dematerialize(level);
            return;
        }
        level.playSound(null, position(), SoundEvents.IRON_DOOR_CLOSE, SoundSource.BLOCKS, 0.8F, 0.8F);
    }

    void tickRetraction(ServerLevel level, long now) {
        if (!timeline.retracting()) return;
        Display.ItemDisplay display = display(level);
        if (timeline.shouldFinishRetract(now, display != null)) {
            dematerialize(level);
            timeline.finishRetract();
            return;
        }
        showModel(display, timeline.modelAt(now));
    }

    private Display.ItemDisplay display(ServerLevel level) {
        return displayId != null && level.getEntity(displayId) instanceof Display.ItemDisplay display
                && display.isAlive() ? display : null;
    }

    private void showModel(Display.ItemDisplay display, int model) {
        if (shownModel != model) {
            display.getSlot(0).set(carrier(model));
            shownModel = model;
        }
    }

    private void pulseBeam(ServerLevel level, long now) {
        double phase = (now % 24) / 4.0;
        for (double height = phase; height < BEAM_HEIGHT; height += 6) {
            level.sendParticles(BEAM_PULSE, pad.x, pad.y + EvacBeam.BASE + height, pad.z,
                    1, 0.06, 0.1, 0.06, 0);
        }
    }

    private void dematerialize(ServerLevel level) {
        discard(level, hitboxId);
        discard(level, beamId);
        discard(level, displayId);
        hitboxId = null;
        beamId = null;
        displayId = null;
        shownModel = 0;
    }

    void clear(ServerLevel level) {
        dematerialize(level);
        muzzle = null;
        timeline.reset();
    }

    static Interaction interaction(ServerLevel level, Vec3 point, float width, float height) {
        Interaction interaction = EntityType.INTERACTION.create(level);
        if (interaction == null) return null;
        CompoundTag settings = interaction.saveWithoutId(new CompoundTag());
        settings.putFloat("width", width);
        settings.putFloat("height", height);
        settings.putBoolean("response", true);
        interaction.load(settings);
        interaction.addTag(TRANSIENT);
        interaction.setPos(point.x, point.y, point.z);
        return level.addFreshEntity(interaction) ? interaction : null;
    }

    static boolean isTransient(Entity entity) {
        return (entity instanceof Display.ItemDisplay || entity instanceof Interaction)
                && entity.getTags().contains(TRANSIENT);
    }

    static void discard(ServerLevel level, UUID id) {
        Entity entity = id == null ? null : level.getEntity(id);
        if (entity != null) entity.discard();
    }

    private static boolean loaded(ServerLevel level, UUID id) {
        Entity entity = id == null ? null : level.getEntity(id);
        return entity != null && entity.isAlive();
    }

    private static ItemStack carrier(int model) {
        ItemStack item = new ItemStack(Items.NAUTILUS_SHELL);
        item.set(DataComponents.CUSTOM_MODEL_DATA, new CustomModelData(model));
        item.set(DataComponents.CUSTOM_NAME, Component.literal("Evacuation Beacon"));
        return item;
    }

    private static double availableHeight(ServerLevel level, Vec3 pad) {
        return Math.min(EvacBeaconTimeline.MAX_DROP_HEIGHT,
                level.getMaxBuildHeight() - pad.y - EvacBeaconTimeline.HEIGHT);
    }

    private static AABB airBox(Vec3 pad, double dropHeight) {
        return new AABB(pad.x - CLEAR_HALF_WIDTH, pad.y + 0.01, pad.z - CLEAR_HALF_WIDTH,
                pad.x + CLEAR_HALF_WIDTH, pad.y + EvacBeaconTimeline.HEIGHT + dropHeight, pad.z + CLEAR_HALF_WIDTH);
    }

    private static PadSpace padSpace(ServerLevel level, Vec3 pad, double dropHeight) {
        if (pad.y <= level.getMinBuildHeight()) return PadSpace.BLOCKED;
        AABB air = airBox(pad, dropHeight);
        if (air.minY < level.getMinBuildHeight() || air.maxY > level.getMaxBuildHeight()
                || !level.getWorldBorder().isWithinBounds(air)) {
            return PadSpace.BLOCKED;
        }
        BlockPos position = BlockPos.containing(pad);
        if (!MissionLandingSafety.loaded(level, air) || !canSpawnEntities(level, position)) {
            return PadSpace.UNLOADED;
        }
        BlockPos support = position.below();
        return level.noBlockCollision(null, air)
                && level.getFluidState(position).isEmpty()
                && level.getBlockState(support).isFaceSturdy(level, support, Direction.UP)
                ? PadSpace.CLEAR : PadSpace.BLOCKED;
    }

    private static PadSpace flightSpace(ServerLevel level, AABB box) {
        if (box.minY < level.getMinBuildHeight() || box.maxY > level.getMaxBuildHeight()
                || !level.getWorldBorder().isWithinBounds(box)) {
            return PadSpace.BLOCKED;
        }
        BlockPos center = BlockPos.containing(box.getCenter());
        if (!MissionLandingSafety.loaded(level, box) || !canSpawnEntities(level, center)) {
            return PadSpace.UNLOADED;
        }
        return level.noBlockCollision(null, box) ? PadSpace.CLEAR : PadSpace.BLOCKED;
    }

    private static boolean canSpawnEntities(ServerLevel level, BlockPos pos) {
        return level.areEntitiesLoaded(ChunkPos.asLong(pos)) && level.isPositionEntityTicking(pos);
    }

    private static AABB flightBox(Vec3 position) {
        return new AABB(position.x - 0.9, position.y, position.z - 0.9,
                position.x + 0.9, position.y + 3.5, position.z + 0.9);
    }
}
