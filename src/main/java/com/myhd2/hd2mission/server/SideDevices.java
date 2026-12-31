package com.myhd2.hd2mission.server;

import com.mojang.math.Transformation;
import com.myhd2.hd2mission.core.SupplyCrateVariant;
import com.myhd2.hd2mission.entity.SupplyCrateEntity;
import com.myhd2.hd2mission.registry.HD2MissionEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static com.myhd2.hd2mission.server.SideBlueprint.Tile;

/** Changes belong only to one temporary mission world. No chunk requests or cached entity handles. */
final class SideDevices {
    private static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;
    private static final int PART_LIMIT = 32;
    private record Change(BlockState before, BlockState written) {}

    private final Map<BlockPos, Change> cells = new HashMap<>();
    private final UUID[] displays = new UUID[PART_LIMIT * 2];
    private final UUID[] supplies = new UUID[3];
    private long nextRepair, nextFrame;
    private int seen = -1;
    private boolean active;

    static boolean loaded(ServerLevel level, BlockPos center) {
        // The site occupies at most 3x3 chunks, all of which have to be resident already.
        for (int x = (center.getX() - 15) >> 4; x <= (center.getX() + 15) >> 4; x++) {
            for (int z = (center.getZ() - 15) >> 4; z <= (center.getZ() + 15) >> 4; z++) {
                if (level.getChunkSource().getChunkNow(x, z) == null) return false;
            }
        }
        return true;
    }

    void frame(FieldAccess ctx, BlockPos center, SideGame game, boolean ready) {
        if (!ready) {
            if (active) {
                removeUnused(ctx.level(), 0);
                active = false;
            }
            return;
        }
        long now = ctx.now();
        boolean repair = !active || now >= nextRepair;
        if (!repair && now < nextFrame && seen == game.revision()) return;
        active = true;
        if (repair) nextRepair = now + 80;
        nextFrame = now + 4;
        seen = game.revision();
        Frame frame = new Frame(ctx, center, repair);
        frame.draw(game, now, repair);
        removeUnused(ctx.level(), frame.used);
    }

    private void removeUnused(ServerLevel level, long used) {
        for (int i = 0; i < displays.length; i++) {
            if (displays[i] == null || (used & 1L << i) != 0) continue;
            var e = level.getEntity(displays[i]);
            if (e instanceof Model || e instanceof Label) e.discard();
            displays[i] = null;
        }
    }

    boolean owns(ServerLevel level, BlockPos pos) {
        Change own = cells.get(pos);
        return own != null && !own.written().isAir() && level.getBlockState(pos) == own.written();
    }

    /** Load the new edge before moving occupants. The trailing edge is removed by the next frame. */
    boolean dock(FieldAccess ctx, BlockPos center, int z) {
        if (z < -10 || z > -5) return false;
        Frame f = new Frame(ctx, center, true);
        for (int x = -1; x <= 1; x++) {
            Tile material = x == 0 ? Tile.GOLD : Tile.DECK;
            f.tile(x, -1, z, material);
            BlockPos pos = center.offset(x, -1, z);
            if (!ctx.level().getBlockState(pos).is(state(material).getBlock())) return false;
        }
        return true;
    }

    void close(ServerLevel level) {
        removeUnused(level, 0);
        for (int i = 0; i < supplies.length; i++) {
            if (supplies[i] != null && level.getEntity(supplies[i]) instanceof SupplyCrateEntity crate) crate.discard();
            supplies[i] = null;
        }
        for (var entry : cells.entrySet()) {
            var pos = entry.getKey();
            if (level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) == null) continue;
            Change own = entry.getValue();
            if (level.getBlockState(pos) == own.written()) level.setBlock(pos, own.before(), FLAGS);
        }
        cells.clear();
        active = false;
    }

    private static BlockState state(Tile tile) {
        if (tile == Tile.LADDER) return Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING, Direction.SOUTH);
        Block type = switch (tile) {
            case AIR -> Blocks.AIR;
            case METAL -> Blocks.IRON_BLOCK;
            case TRIM -> Blocks.POLISHED_DEEPSLATE;
            case DARK -> Blocks.POLISHED_BLACKSTONE;
            case GLASS -> Blocks.LIGHT_BLUE_STAINED_GLASS;
            case CRATE -> Blocks.WAXED_CUT_COPPER;
            case COPPER -> Blocks.WAXED_COPPER_BLOCK;
            case ROCK -> Blocks.COBBLED_DEEPSLATE;
            case LIGHT -> Blocks.SEA_LANTERN;
            case GREEN -> Blocks.LIME_CONCRETE;
            case BLUE -> Blocks.BLUE_CONCRETE;
            case CYAN -> Blocks.CYAN_CONCRETE;
            case GOLD -> Blocks.YELLOW_CONCRETE;
            case ORANGE -> Blocks.ORANGE_CONCRETE;
            case RED -> Blocks.RED_CONCRETE;
            case WHITE -> Blocks.WHITE_CONCRETE;
            case BLACK -> Blocks.BLACK_CONCRETE;
            case DECK -> Blocks.POLISHED_TUFF;
            default -> throw new IllegalArgumentException("Unsupported station block");
        };
        return type.defaultBlockState();
    }

    /** The level and membership are borrowed during this single callback only. */
    private final class Frame extends SideBlueprint {
        final FieldAccess ctx;
        final ServerLevel level;
        final BlockPos anchor;
        final boolean repair;
        long used;

        Frame(FieldAccess ctx, BlockPos anchor, boolean repair) {
            this.ctx = ctx;
            this.level = ctx.level();
            this.anchor = anchor;
            this.repair = repair;
        }
        @Override void inlay(int x, int z, Tile tile) {
            BlockPos pos = anchor.offset(x, -1, z);
            if (level.getBlockState(pos).isCollisionShapeFullBlock(level, pos)
                    && state(tile).isCollisionShapeFullBlock(level, pos)) tile(x, -1, z, tile);
        }
        @Override void tile(int x, int y, int z, Tile tile) {
            if (Math.abs(x) > 14 || Math.abs(z) > 14 || y < -1 || y > 10 || x == 0 && z == 0 && y >= 0) {
                throw new IllegalStateException("Station outside reserved footprint");
            }
            var pos = anchor.offset(x, y, z);
            Change prior = cells.get(pos);
            if (prior == null && tile == Tile.AIR) return;
            BlockState target = state(tile);
            if (!repair && prior != null && prior.written() == target) return;
            var here = level.getBlockState(pos);
            if (here == target || here.hasBlockEntity() || !here.getFluidState().isEmpty()) return;
            if (prior == null) {
                if (cells.size() >= 240 || y >= 0 && !here.canBeReplaced() || here.getDestroySpeed(level, pos) < 0) return;
            } else if (here != prior.written() && !here.isAir()) return;
            if (!target.isAir() && here.isAir()) {
                for (var p : ctx.members()) if (p.getBoundingBox().intersects(new AABB(pos))) {
                    nextRepair = Math.min(nextRepair, ctx.now() + 8);
                    return;
                }
            }
            if (level.setBlock(pos, target, FLAGS)) {
                cells.put(pos, new Change(prior == null ? here : prior.before(), target));
            }
        }

        private void place(Display entity, int i, double x, double y, double z, double yaw, double pitch) {
            used |= 1L << i;
            double worldX = anchor.getX() + x + .5, worldY = anchor.getY() + y, worldZ = anchor.getZ() + z + .5;
            if (entity.getX() != worldX || entity.getY() != worldY || entity.getZ() != worldZ) {
                entity.setPos(worldX, worldY, worldZ);
            }
            if (entity.getYRot() != (float) yaw) entity.setYRot((float) yaw);
            if (entity.getXRot() != (float) pitch) entity.setXRot((float) pitch);
            if (displays[i] == null || !entity.getUUID().equals(displays[i])) {
                entity.setInvulnerable(true);
                entity.setNoGravity(true);
                displays[i] = level.addFreshEntity(entity) ? entity.getUUID() : null;
            }
        }
        @Override void part(int id, Tile tile, double x, double y, double z, double w, double h, double d,
                            double yaw, double pitch) {
            Model model = displays[id] != null && level.getEntity(displays[id]) instanceof Model m
                    ? m : new Model(level);
            model.paint(tile, (float) w, (float) h, (float) d);
            place(model, id, x, y, z, yaw, pitch);
        }
        @Override void text(int id, double x, double y, double z, String label) {
            int index = id + PART_LIMIT;
            Label text = displays[index] != null && level.getEntity(displays[index]) instanceof Label t
                    ? t : new Label(level);
            text.paint(label, id >= 24);
            place(text, index, x, y, z, 0, 0);
        }
        @Override void puff(Puff type, double x, double y, double z, int count, double spread) {
            var particle = switch (type) {
                case MIST -> ParticleTypes.SMOKE;
                case VENT -> ParticleTypes.CLOUD;
                case SPORE -> ParticleTypes.SPORE_BLOSSOM_AIR;
                case DUST -> ParticleTypes.DUST_PLUME;
                case SPARK -> ParticleTypes.ELECTRIC_SPARK;
                case GUIDE -> ParticleTypes.END_ROD;
                case STEAM -> ParticleTypes.WHITE_SMOKE;
                case PULSE -> ParticleTypes.SMALL_FLAME;
            };
            level.sendParticles(particle, anchor.getX() + x + .5, anchor.getY() + y, anchor.getZ() + z + .5,
                    count, spread, spread * .5, spread, .015);
        }
        @Override void stock(int i, SideGame.Point point, Stock type) {
            // Retain the UUID on successful spawn, even after pickup or chunk unload.
            if (supplies[i] != null) return;
            var pos = anchor.offset(point.x(), point.y(), point.z());
            if (!level.getBlockState(pos).isAir() || !level.getBlockState(pos.above()).isAir()
                    || !level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP)) return;
            var crate = new SupplyCrateEntity(HD2MissionEntities.SUPPLY_CRATE.get(), level);
            crate.setVariant(switch (type) {
                case AMMO -> SupplyCrateVariant.AMMO;
                case STIM -> SupplyCrateVariant.STIM;
                case GRENADE -> SupplyCrateVariant.GRENADE;
            });
            crate.markPoiCrate();
            crate.setPos(Vec3.atBottomCenterOf(pos));
            if (level.addFreshEntity(crate)) supplies[i] = crate.getUUID();
        }
    }

    // Clients see plain vanilla displays. They are redrawn from the game state after a chunk unload.
    private static final class Model extends Display.BlockDisplay {
        private Tile material;
        private float width, height, depth;
        Model(ServerLevel level) { super(EntityType.BLOCK_DISPLAY, level); }
        @Override public boolean shouldBeSaved() { return false; }
        void paint(Tile tile, float w, float h, float d) {
            if (tile == material && w == width && h == height && d == depth) return;
            material = tile;
            width = w;
            height = h;
            depth = d;
            var data = new CompoundTag();
            var transform = new Transformation(new Vector3f(-w / 2, -h / 2, -d / 2), null, new Vector3f(w, h, d), null);
            data.put("transformation", Transformation.CODEC.encodeStart(NbtOps.INSTANCE, transform).getOrThrow());
            data.put("block_state", NbtUtils.writeBlockState(state(tile)));
            data.putInt("teleport_duration", 4);
            if (tile == Tile.LIGHT) {
                var brightness = new CompoundTag();
                brightness.putInt("block", 15);
                brightness.putInt("sky", 15);
                data.put("brightness", brightness);
            }
            data.putFloat("view_range", .65f);
            readAdditionalSaveData(data);
        }
    }

    private static final class Label extends Display.TextDisplay {
        private String value;
        Label(ServerLevel level) { super(EntityType.TEXT_DISPLAY, level); }
        @Override public boolean shouldBeSaved() { return false; }
        void paint(String label, boolean guide) {
            if (label.equals(value)) return;
            value = label;
            var data = new CompoundTag();
            var line = Component.literal(label);
            if (guide) line.withStyle(net.minecraft.ChatFormatting.GOLD);
            data.putString("text", Component.Serializer.toJson(line, registryAccess()));
            data.putString("alignment", "center");
            data.putString("billboard", "center");
            data.putBoolean("shadow", true);
            data.putInt("background", 0xb9101b28);
            data.putFloat("view_range", .37f);
            data.putInt("teleport_duration", 4);
            readAdditionalSaveData(data);
        }
    }
}
