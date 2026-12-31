package com.myhd2.hd2mission.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.core.PodState;
import com.myhd2.hd2mission.entity.DroppedWeaponEntity;
import com.myhd2.hd2mission.entity.HellpodEntity;
import com.myhd2.hd2mission.entity.SupplyCrateEntity;
import com.myhd2.hd2mission.network.EnemyMarkPayload;
import com.myhd2.hd2mission.network.EnemyMarkPayload.Entry;
import com.myhd2.hd2mission.registry.HD2MissionEntities;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import net.neoforged.neoforge.entity.PartEntity;
import net.neoforged.neoforge.network.PacketDistributor;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Client-side Q-key enemy marking & teammate confirmation UI:
 * - Through-wall red square with centered red cross above each marked enemy's head
 * - Viewer-relative range below the frame; hover also displays the name; teammates also see "按 [Q] 确认" prompt
 * - Confirmed marks get an outer yellow square frame + confirming squad badge(s) above (e.g., P2)
 */
@EventBusSubscriber(modid = HD2Mission.MOD_ID, value = Dist.CLIENT)
public final class EnemyMarkClient {
    private static final double MAX_AIM_RANGE = 220.0D;
    private static final double HOVER_RADIUS_PX = 20.0D;

    private static final KeyMapping MARK_KEY = new KeyMapping(
            "key.hd2mission.mark_enemy", KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_Q, "key.categories.hd2mission.field");

    private static final int MARK_HALF = 6;
    private static final int CONFIRM_HALF = 8;
    private record Projected(Entry entry, String displayName, float sx, float sy, long meters) {}

    private static List<Entry> activeMarks = List.of();
    private static final List<Projected> projected = new ArrayList<>();
    private static Projected hovered;
    private static int levelId;

    private EnemyMarkClient() {}

    @SubscribeEvent
    public static void registerKeys(RegisterKeyMappingsEvent event) {
        event.register(MARK_KEY);
    }

    public static void accept(EnemyMarkPayload.Sync payload) {
        activeMarks = payload == null ? List.of() : payload.marks();
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        activeMarks = List.of();
        projected.clear();
        hovered = null;
        levelId = 0;
    }

    /**
     * Runs BEFORE Minecraft.handleKeybinds() so pressing Q on an enemy or mark consumes keyDrop
     * and never accidentally drops a support weapon, while still allowing Q-drop on empty air.
     */
    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onTickPre(ClientTickEvent.Pre event) {
        var mc = Minecraft.getInstance();
        int nextLevel = System.identityHashCode(mc.level);
        if (levelId != nextLevel) {
            activeMarks = List.of();
            projected.clear();
            hovered = null;
            levelId = nextLevel;
        }

        boolean pressed = false;
        while (MARK_KEY.consumeClick()) pressed = true;
        if (!pressed) return;

        var p = mc.player;
        if (p == null || mc.level == null || mc.screen != null || !mc.isWindowActive()
                || mc.getConnection() == null || !p.isAlive() || p.isSpectator()
                || TacticalClient.reading() || EvacPanelClient.ownsPanel(p)) {
            return;
        }

        // Priority 1: hovering a teammate's unconfirmed mark -> confirm it.
        Projected targetMark = hovered;
        String myTag = TacticalClient.localBadgeTag();
        if (targetMark != null
                && !targetMark.entry.markerId().equals(p.getUUID())
                && (myTag == null || !targetMark.entry.confirmTags().contains(myTag))) {
            suppressDropKey(mc);
            PacketDistributor.sendToServer(new EnemyMarkPayload.Request(targetMark.entry.entityId(), true));
            return;
        }

        // Priority 2: aiming directly at an enemy, support weapon, resupply pod, or supply crate.
        Entity aimed = pickAimedTarget(mc, p);
        if (aimed != null) {
            suppressDropKey(mc);
            if (!isMarkedBySelf(aimed.getUUID(), p.getUUID())) {
                PacketDistributor.sendToServer(new EnemyMarkPayload.Request(aimed.getId(), false));
            }
            return;
        }

        // Priority 3: hovering own mark or already-confirmed mark -> quietly absorb Q so it never drops weapon.
        if (targetMark != null) {
            suppressDropKey(mc);
        }
    }

    private static boolean isMarkedBySelf(java.util.UUID entityUuid, java.util.UUID selfUuid) {
        for (Entry e : activeMarks) {
            if (e.enemyId().equals(entityUuid) && e.markerId().equals(selfUuid)) return true;
        }
        return false;
    }

    private static void suppressDropKey(Minecraft mc) {
        if (MARK_KEY.getKey().equals(mc.options.keyDrop.getKey())) {
            mc.options.keyDrop.setDown(false);
            while (mc.options.keyDrop.consumeClick()) {}
        }
    }

    private static boolean isMarkableEnemy(LivingEntity e) {
        if (e == null || !e.isAlive() || e.isRemoved() || e.isSpectator() || e instanceof Player) return false;
        var key = BuiltInRegistries.ENTITY_TYPE.getKey(e.getType());
        return (key != null && "hd2enemies".equals(key.getNamespace())) || e instanceof Enemy;
    }

    private static boolean isMarkableTarget(Entity entity) {
        if (entity == null || entity.isRemoved()) return false;
        if (entity instanceof LivingEntity le) return isMarkableEnemy(le);
        if (entity instanceof HellpodEntity pod) {
            PodState st = pod.podState();
            if (st != PodState.OPENING && st != PodState.DEPLOYED) return false;
            if (pod.isEquipmentPod()) return !pod.equipmentTaken();
            if (pod.getType() == HD2MissionEntities.SUPPLY.get()) {
                return !pod.supplyBroken() && pod.supplyMask() != 0;
            }
            return false;
        }
        if (entity instanceof DroppedWeaponEntity weapon) {
            return !weapon.picked() && !weapon.spent();
        }
        if (entity instanceof SupplyCrateEntity crate) {
            return !crate.picked();
        }
        return false;
    }

    private static AABB targetRayBox(Entity entity) {
        if (entity instanceof HellpodEntity pod) {
            AABB bb = pod.getBoundingBox();
            double minY = Math.min(bb.maxY - 0.5D, pod.getY() + 3.0D);
            return new AABB(bb.minX, minY, bb.minZ, bb.maxX, bb.maxY, bb.maxZ).inflate(0.15D);
        }
        if (entity instanceof SupplyCrateEntity || entity instanceof DroppedWeaponEntity) {
            return entity.getBoundingBox().inflate(0.16D);
        }
        return entity.getBoundingBox().inflate(0.35D);
    }

    private static Entity pickAimedTarget(Minecraft mc, Player player) {
        var level = mc.level;
        if (level == null) return null;
        Vec3 eye = player.getEyePosition(1.0F);
        Vec3 look = player.getLookAngle();
        Vec3 farEnd = eye.add(look.scale(MAX_AIM_RANGE));

        HitResult blockHit = level.clip(new ClipContext(eye, farEnd,
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        double maxDist = blockHit.getType() == HitResult.Type.MISS
                ? MAX_AIM_RANGE : blockHit.getLocation().distanceTo(eye) + 0.5D;
        Vec3 end = eye.add(look.scale(maxDist));

        AABB sweep = new AABB(eye, end).inflate(8.0D);
        Entity bestHit = null;
        double bestDistSq = maxDist * maxDist;

        Entity bestCone = null;
        double bestAngle = Math.toRadians(1.8D);

        for (Entity candidate : level.getEntities((Entity) null, sweep, EnemyMarkClient::isMarkableTarget)) {
            double directHitDistSq = rayHitDistanceSq(candidate, eye, end);
            if (directHitDistSq < bestDistSq) {
                bestDistSq = directHitDistSq;
                bestHit = candidate;
            } else if (bestHit == null) {
                // Gentle angular forgiveness for distant/moving targets inside line of sight.
                Vec3 center = targetRayBox(candidate).getCenter();
                Vec3 to = center.subtract(eye);
                double d = to.length();
                if (d > 2.0D && d <= maxDist) {
                    double dot = look.dot(to.scale(1.0D / d));
                    double ang = Math.acos(Mth.clamp(dot, -1.0D, 1.0D));
                    if (ang < bestAngle) {
                        bestAngle = ang;
                        bestCone = candidate;
                    }
                }
            }
        }
        return bestHit != null ? bestHit : bestCone;
    }

    private static double rayHitDistanceSq(Entity entity, Vec3 start, Vec3 end) {
        double best = Double.POSITIVE_INFINITY;
        Optional<Vec3> hit = targetRayBox(entity).clip(start, end);
        if (hit.isPresent()) best = Math.min(best, start.distanceToSqr(hit.get()));
        if (entity instanceof LivingEntity le && le.isMultipartEntity()) {
            PartEntity<?>[] parts = le.getParts();
            if (parts != null) {
                for (PartEntity<?> part : parts) {
                    if (part == null) continue;
                    Optional<Vec3> ph = part.getBoundingBox().inflate(0.35D).clip(start, end);
                    if (ph.isPresent()) best = Math.min(best, start.distanceToSqr(ph.get()));
                }
            }
        }
        return best;
    }

    private static double liveMarkY(Entity entity, float partial) {
        double baseY = Mth.lerp(partial, entity.yo, entity.getY());
        double offset = entity.getBoundingBox().maxY - entity.getY();
        if (entity instanceof LivingEntity le) {
            if (le.isMultipartEntity()) {
                PartEntity<?>[] parts = le.getParts();
                if (parts != null) {
                    for (PartEntity<?> part : parts) {
                        if (part != null) {
                            offset = Math.max(offset, part.getBoundingBox().maxY - le.getY());
                        }
                    }
                }
            }
            return baseY + offset + 0.65D;
        }
        if (entity instanceof HellpodEntity) {
            return baseY + offset + 0.35D;
        }
        return baseY + offset + 0.55D;
    }

    /** Projects all active enemy marks into 2D GUI space every frame (visible through terrain/walls). */
    @SubscribeEvent
    public static void projectMarks(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL) return;
        projected.clear();
        hovered = null;
        if (activeMarks.isEmpty()) return;

        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;
        int guiW = mc.getWindow().getGuiScaledWidth();
        int guiH = mc.getWindow().getGuiScaledHeight();
        if (guiW <= 0 || guiH <= 0) return;

        Vec3 cam = event.getCamera().getPosition();
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(true);
        // Camera position is for projection only. Every teammate measures from their own player.
        Vec3 viewer = mc.player.getPosition(partial);
        Matrix4f mvp = new Matrix4f(event.getProjectionMatrix()).mul(event.getModelViewMatrix());
        Vector4f clip = new Vector4f();
        double cx = guiW * 0.5D, cy = guiH * 0.5D;
        Projected bestHover = null;
        double bestHoverDist = HOVER_RADIUS_PX;

        for (Entry mark : activeMarks) {
            String displayName = mark.name();
            Entity localEntity = mc.level.getEntity(mark.entityId());
            Vec3 target;
            double anchorY;
            if (localEntity != null && localEntity.getUUID().equals(mark.enemyId()) && isMarkableTarget(localEntity)) {
                target = localEntity.getPosition(partial);
                // Only lift the icon, not the measured position (especially for tall enemies and pods).
                anchorY = liveMarkY(localEntity, partial);
                if (localEntity instanceof HellpodEntity pod && pod.isEquipmentPod()) {
                    displayName = SupplyRenderer.localizedGunName(pod.equipmentGunId(), displayName);
                } else if (localEntity instanceof DroppedWeaponEntity weapon) {
                    displayName = SupplyRenderer.localizedGunName(weapon.gunId(), displayName);
                }
            } else {
                // Outside the tracking range only the synchronized mark anchor is available.
                target = new Vec3(mark.x(), mark.y(), mark.z());
                anchorY = mark.y();
            }

            clip.set((float) (target.x - cam.x), (float) (anchorY - cam.y), (float) (target.z - cam.z), 1.0F);
            mvp.transform(clip);
            if (clip.w <= 0.05F) continue;
            float ndcX = clip.x / clip.w;
            float ndcY = clip.y / clip.w;
            if (ndcX < -1.15F || ndcX > 1.15F || ndcY < -1.15F || ndcY > 1.15F) continue;

            float sx = (ndcX * 0.5F + 0.5F) * guiW;
            float sy = (0.5F - ndcY * 0.5F) * guiH;
            double dist = Math.hypot(sx - cx, sy - cy);
            Projected item = new Projected(mark, displayName, sx, sy, Math.round(viewer.distanceTo(target)));
            projected.add(item);
            if (dist <= bestHoverDist) {
                bestHoverDist = dist;
                bestHover = item;
            }
        }
        hovered = bestHover;
    }

    /** Draws the through-wall red square + cross, outer yellow confirm box + P# badge, and hover prompts. */
    @SubscribeEvent
    public static void renderHud(RenderGuiEvent.Post event) {
        if (projected.isEmpty()) return;
        var mc = Minecraft.getInstance();
        var p = mc.player;
        if (p == null || !p.isAlive() || p.isSpectator() || mc.options.hideGui
                || mc.screen != null || TacticalClient.reading()) {
            return;
        }
        GuiGraphics g = event.getGuiGraphics();
        Font font = mc.font;

        for (Projected item : projected) {
            drawMark(g, font, item, item == hovered, p);
        }
    }

    private static void drawMark(GuiGraphics g, Font font, Projected item, boolean isHovered, Player localPlayer) {
        int cx = Math.round(item.sx);
        int cy = Math.round(item.sy);
        Entry mark = item.entry;
        boolean confirmed = !mark.confirmTags().isEmpty();

        // Confirmed outer yellow square frame + confirming player number(s) on top (e.g., P2)
        if (confirmed) {
            int yh = CONFIRM_HALF;
            int yBg = 0xAA201800;
            int yCol = 0xFFFFDD33;
            // Subtle dark outline for high contrast
            drawHollowRect(g, cx - yh - 1, cy - yh - 1, cx + yh + 2, cy + yh + 2, 1, yBg);
            drawHollowRect(g, cx - yh, cy - yh, cx + yh + 1, cy + yh + 1, 1, yCol);

            String tags = String.join(" ", mark.confirmTags());
            int tw = font.width(tags);
            int ty = cy - yh - font.lineHeight - 3;
            g.fill(cx - tw / 2 - 2, ty - 1, cx + (tw + 1) / 2 + 2, ty + font.lineHeight, 0x99121008);
            g.drawCenteredString(font, tags, cx, ty, 0xFFFFE54C);
        }

        // Inner square + centered cross (+): red for enemies, blue for support weapons & supplies
        int rh = MARK_HALF;
        boolean blue = mark.friendly();
        int mCol = blue
                ? (isHovered ? 0xFF66DCFF : 0xFF33BFFF)
                : (isHovered ? 0xFFFF4040 : 0xFFFF2424);
        int mRim = blue ? 0xAA041422 : 0xAA1A0404;
        int mFill = blue ? 0x42062438 : 0x42380505;
        if (!confirmed) {
            drawHollowRect(g, cx - rh - 1, cy - rh - 1, cx + rh + 2, cy + rh + 2, 1, mRim);
        }
        g.fill(cx - rh + 2, cy - rh + 2, cx + rh - 1, cy + rh - 1, mFill);
        drawHollowRect(g, cx - rh, cy - rh, cx + rh + 1, cy + rh + 1, 2, mCol);

        // Centered cross inside the square
        g.fill(cx - 3, cy, cx + 4, cy + 1, mCol);
        g.fill(cx, cy - 3, cx + 1, cy + 4, mCol);

        // Keep the range visible even without hovering. Share one row with the name on hover.
        int labelY = cy + (confirmed ? CONFIRM_HALF : MARK_HALF) + 4;
        String range = item.meters + "m";
        String label = isHovered ? item.displayName + "  " + range : range;
        int width = font.width(label);
        g.fill(cx - width / 2 - 2, labelY - 1, cx + (width + 1) / 2 + 2, labelY + font.lineHeight + 1,
                blue ? 0xB007131C : 0xB012080A);
        g.drawCenteredString(font, label, cx, labelY, blue ? 0xFFE8F8FF : 0xFFFFEFEF);

        if (isHovered) {
            boolean isTeammate = !mark.markerId().equals(localPlayer.getUUID());
            String myTag = TacticalClient.localBadgeTag();
            boolean alreadyConfirmed = myTag != null && mark.confirmTags().contains(myTag);
            if (isTeammate && !alreadyConfirmed) {
                String keyLabel = MARK_KEY.getTranslatedKeyMessage().getString().toUpperCase(java.util.Locale.ROOT);
                String prompt = "按 [" + keyLabel + "] 确认";
                int pw = font.width(prompt);
                int py = labelY + font.lineHeight + 3;
                g.fill(cx - pw / 2 - 3, py - 1, cx + (pw + 1) / 2 + 3, py + font.lineHeight + 1, 0xB0181406);
                g.drawCenteredString(font, prompt, cx, py, 0xFFFFE04A);
            }
        }
    }

    private static void drawHollowRect(GuiGraphics g, int x0, int y0, int x1, int y1, int t, int color) {
        g.fill(x0, y0, x1, y0 + t, color);
        g.fill(x0, y1 - t, x1, y1, color);
        g.fill(x0, y0 + t, x0 + t, y1 - t, color);
        g.fill(x1 - t, y0 + t, x1, y1 - t, color);
    }
}
