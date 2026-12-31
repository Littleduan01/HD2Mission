package com.myhd2.hd2mission.client.medic;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.math.Axis;
import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.client.HomecomingClient;
import com.myhd2.hd2mission.client.armory.ArmorStandModel;
import com.myhd2.hd2mission.client.armory.ArmoryClient;
import com.myhd2.hd2mission.client.armory.SuitActor;
import com.myhd2.hd2mission.client.armory.WristActor;
import com.myhd2.hd2mission.client.armory.YsmArmorBlood;
import com.myhd2.hd2mission.client.launch.BoardingScene;
import com.myhd2.hd2mission.client.starmap.StarCamera;
import com.myhd2.hd2mission.field.ClimbState;
import com.myhd2.hd2mission.field.Dive;
import com.myhd2.hd2mission.field.FieldKit;
import com.myhd2.hd2mission.field.PlayerBodyState;
import com.myhd2.hd2mission.network.BloodSyncPayload;
import com.myhd2.hd2mission.network.ClimbPayload;
import com.myhd2.hd2mission.network.FieldPayload;
import com.myhd2.hd2mission.network.HitFlinchPayload;
import com.myhd2.hd2weapons.combat.PlayerCombatModifiers;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.MovementInputUpdateEvent;
import net.neoforged.neoforge.client.event.RenderArmEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderHandEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Client-side presentation for:
 * - #1 Low-health (<10% HP) red blood border + dark gray-black desaturated wash + wobble + sprint block
 * - #2 Broken limb HUD squares (above stamina bar, red box + black icon + L/R) & TaCZ modifier sync
 * - #3 Wall-climb Space trigger, weapon lock during climb, 1st-person climbing arms, and 3rd-person SuitActor mantling (YSM-compatible)
 * - #9 Green-yellow Terminid blood stain state & YSM bone-tracking armor blood overlay
 * - #10 Hit flinch real camera/muzzle deflection, snappy camera jolt, and red screen border flash
 */
@EventBusSubscriber(modid = HD2Mission.MOD_ID, value = Dist.CLIENT)
public final class FieldBodyClient {

    private static final int FLINCH_MAX_TICKS = 10;
    private static final int HIT_FLASH_MAX_TICKS = 11;

    private static final class ClimbAnim {
        ClimbState.Phase phase;
        int age;
        float faceYaw;
        boolean capturedYaw;

        ClimbAnim(ClimbState.Phase phase) {
            this.phase = phase;
        }
    }

    private record RecentBlood(int level, long atMillis) {}
    private static final long RECENT_BLOOD_WINDOW_MS = 6000L;
    private static final Map<UUID, Integer> BLOOD = new HashMap<>();
    private static final Map<UUID, RecentBlood> RECENT_BLOOD = new HashMap<>();
    private static final Map<UUID, ClimbAnim> CLIMBS = new HashMap<>();
    private static SuitActor climbActor;
    private static SuitActor fallbackBloodActor;
    private static int levelId;

    private static int flinchTicks;
    private static float flinchStrength;
    private static float flinchRollSign = 1.0F;
    private static float flinchPitchSign = 1.0F;
    private static int flinchPacketTick = -100;

    private static int hitFlashTicks;
    private static float hitFlashStrength;
    private static int lastHurtTime;

    private static long climbSeq;
    private static boolean jumpWasDown;

    private FieldBodyClient() {}

    public static int bloodLevel(UUID playerId) {
        return playerId == null ? 0 : BLOOD.getOrDefault(playerId, 0);
    }

    /** Returns a player's pre-death blood level during the brief sync window right after death. */
    public static int recentBloodLevel(UUID playerId) {
        if (playerId == null) return 0;
        RecentBlood recent = RECENT_BLOOD.get(playerId);
        if (recent == null) return 0;
        if (net.minecraft.Util.getMillis() - recent.atMillis() > RECENT_BLOOD_WINDOW_MS) {
            RECENT_BLOOD.remove(playerId);
            return 0;
        }
        return recent.level();
    }

    public static void onBloodSync(BloodSyncPayload payload) {
        if (payload.level() <= 0) {
            Integer prev = BLOOD.remove(payload.player());
            if (prev != null && prev > 0) {
                if (RECENT_BLOOD.size() > 64) RECENT_BLOOD.clear();
                RECENT_BLOOD.put(payload.player(), new RecentBlood(prev, net.minecraft.Util.getMillis()));
            }
        } else {
            RECENT_BLOOD.remove(payload.player());
            BLOOD.put(payload.player(), Math.clamp(payload.level(), 0, 3));
        }
    }

    public static void syncFromState(FieldPayload.State state, boolean isLocal) {
        if (state == null) return;
        if (state.clear()) {
            CLIMBS.remove(state.owner());
            if (isLocal) {
                PlayerCombatModifiers.clearLocal();
            }
            return;
        }
        onBloodSync(new BloodSyncPayload(state.owner(), state.bloodLevel()));
        ClimbState.Phase nextClimb = state.climb();
        if (nextClimb == ClimbState.Phase.NONE) {
            CLIMBS.remove(state.owner());
        } else {
            ClimbAnim anim = CLIMBS.computeIfAbsent(state.owner(), ignored -> new ClimbAnim(nextClimb));
            if (anim.phase != nextClimb) {
                anim.phase = nextClimb;
                anim.age = 0;
            }
        }
        if (isLocal) {
            int mask = state.brokenMask();
            PlayerCombatModifiers.setLocalLimbFactors(
                    PlayerBodyState.recoilMultiplierForMask(mask),
                    PlayerBodyState.ergonomicsMultiplierForMask(mask));
        }
    }

    /** True when the local player is currently mantling/climbing a ledge. */
    public static boolean isClimbing() {
        var p = Minecraft.getInstance().player;
        if (p == null) return false;
        ClimbAnim anim = CLIMBS.get(p.getUUID());
        return anim != null && anim.phase != ClimbState.Phase.NONE;
    }

    /** True when the player should render via our animated SuitActor climb pose instead of YSM. */
    public static boolean climbPosed(Entity entity) {
        if (!(entity instanceof AbstractClientPlayer p) || !p.isAlive() || p.isSpectator()
                || p.isInvisible() || p.isPassenger() || p.isSleeping()
                || ArmoryClient.outfit(p.getUUID()) == null || MedicClient.posed(p)) {
            return false;
        }
        ClimbAnim anim = CLIMBS.get(p.getUUID());
        return anim != null && anim.phase != ClimbState.Phase.NONE;
    }

    /** Real camera/muzzle deflection + snappy shake + red screen border flash on every hit. */
    public static void onFlinch(HitFlinchPayload payload) {
        var mc = Minecraft.getInstance();
        var p = mc.player;
        if (p == null || !p.isAlive() || p.isSpectator()) return;
        p.setXRot(Mth.clamp(p.getXRot() + payload.pitchDelta(), -90.0F, 90.0F));
        p.setYRot(p.getYRot() + payload.yawDelta());
        flinchPacketTick = p.tickCount;
        flinchTicks = FLINCH_MAX_TICKS;
        float strength = Mth.clamp(payload.shakeStrength(), 0.58F, 1.0F);
        flinchStrength = Math.max(flinchStrength, strength);
        flinchRollSign = payload.yawDelta() >= 0.0F ? 1.0F : -1.0F;
        flinchPitchSign = payload.pitchDelta() >= 0.0F ? 1.0F : -1.0F;
        hitFlashTicks = HIT_FLASH_MAX_TICKS;
        hitFlashStrength = Math.max(hitFlashStrength, Mth.clamp(0.64F + strength * 0.36F, 0.64F, 1.0F));
    }

    private static void resetTransient() {
        CLIMBS.clear();
        YsmArmorBlood.clear();
        climbActor = null;
        fallbackBloodActor = null;
        flinchTicks = 0;
        flinchStrength = 0.0F;
        flinchPacketTick = -100;
        hitFlashTicks = 0;
        hitFlashStrength = 0.0F;
        lastHurtTime = 0;
        jumpWasDown = false;
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        BLOOD.clear();
        RECENT_BLOOD.clear();
        PlayerCombatModifiers.clearLocal();
        resetTransient();
        levelId = 0;
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        YsmArmorBlood.hideHudPaperDoll();
        int nextLevel = System.identityHashCode(mc.level);
        if (levelId != nextLevel) {
            resetTransient();
            levelId = nextLevel;
        }

        if (flinchTicks > 0) {
            flinchTicks--;
            if (flinchTicks == 0) flinchStrength = 0.0F;
        }
        if (hitFlashTicks > 0) {
            hitFlashTicks--;
            if (hitFlashTicks == 0) hitFlashStrength = 0.0F;
        }
        if (!CLIMBS.isEmpty()) {
            CLIMBS.entrySet().removeIf(entry -> {
                ClimbAnim a = entry.getValue();
                a.age++;
                if (mc.level == null) return true;
                int limit = (a.phase == ClimbState.Phase.HOOK ? ClimbState.HOOK_TICKS : ClimbState.VAULT_TICKS) + 12;
                return a.age > limit;
            });
        }

        var p = mc.player;
        if (p != null && p.isAlive() && !p.isSpectator()) {
            // Client hurt fallback: ensures red border flash & camera jolt also fire outside mission worlds
            // or on non-payload damage without double-triggering when HitFlinchPayload arrived.
            if (p.hurtTime > lastHurtTime && p.hurtTime >= 8 && p.tickCount - flinchPacketTick > 1) {
                hitFlashTicks = HIT_FLASH_MAX_TICKS;
                hitFlashStrength = Math.max(hitFlashStrength, 0.72F);
                flinchTicks = Math.max(flinchTicks, 8);
                flinchStrength = Math.max(flinchStrength, 0.62F);
                flinchRollSign = (p.tickCount & 1) == 0 ? 1.0F : -1.0F;
                flinchPitchSign = 1.0F;
            }
            lastHurtTime = p.hurtTime;
        } else {
            lastHurtTime = 0;
        }

        var s = MedicClient.local();
        boolean jumpDown = mc.options.keyJump.isDown();
        boolean pressed = jumpDown && !jumpWasDown;
        jumpWasDown = jumpDown;

        if (p == null || s == null || mc.screen != null || !mc.isWindowActive() || mc.getConnection() == null
                || !p.isAlive() || p.isSpectator() || p.isPassenger() || mc.getCameraEntity() != p) {
            return;
        }
        // Trigger climb when pressing Space facing a >1..<=2.5 block ledge.
        if (pressed && s.climb() == ClimbState.Phase.NONE && s.dive() == Dive.Phase.UP
                && s.block() == FieldKit.Block.FREE
                && !PlayerBodyState.anyLimbBrokenInMask(s.brokenMask())
                && s.stamina() >= 15
                && hasLedgeAhead(mc, p)) {
            PacketDistributor.sendToServer(new ClimbPayload(s.attempt(), s.epoch(), s.life(), ++climbSeq));
        }
    }

    private static boolean hasLedgeAhead(Minecraft mc, AbstractClientPlayer p) {
        if (mc.level == null) return false;
        Vec3 look = p.getLookAngle();
        double hx = look.x, hz = look.z;
        double hlen = Math.hypot(hx, hz);
        if (hlen < 1e-4) return false;
        hx /= hlen; hz /= hlen;
        double sx = p.getX(), sy = p.getY(), sz = p.getZ();
        for (double d = 0.45D; d <= ClimbState.MAX_WALL_DIST; d += 0.20D) {
            BlockPos base = BlockPos.containing(sx + hx * d, sy, sz + hz * d);
            double maxTop = Double.NEGATIVE_INFINITY;
            int maxY = (int) Math.floor(sy + ClimbState.MAX_WALL_HEIGHT + 0.05D);
            for (int y = base.getY(); y <= maxY; y++) {
                BlockPos pos = new BlockPos(base.getX(), y, base.getZ());
                var shape = mc.level.getBlockState(pos).getCollisionShape(mc.level, pos);
                if (!shape.isEmpty()) {
                    maxTop = Math.max(maxTop, y + shape.max(net.minecraft.core.Direction.Axis.Y));
                }
            }
            double rise = maxTop - sy;
            if (rise >= ClimbState.MIN_WALL_HEIGHT && rise <= ClimbState.MAX_WALL_HEIGHT) {
                return true;
            }
        }
        return false;
    }

    /** Block shooting/use while actively climbing. */
    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onInteraction(InputEvent.InteractionKeyMappingTriggered event) {
        var s = MedicClient.local();
        if (s != null && s.climb() != ClimbState.Phase.NONE) {
            event.setCanceled(true);
            event.setSwingHand(false);
        }
    }

    /** Block sprinting when legs broken or HP < 10%, still allowing dive and stim. */
    @SubscribeEvent
    public static void onMovement(MovementInputUpdateEvent event) {
        var mc = Minecraft.getInstance();
        var p = mc.player;
        if (p == null || event.getEntity() != p) return;
        var s = MedicClient.local();
        if (s == null) return;
        if (s.climb() != ClimbState.Phase.NONE) {
            var in = event.getInput();
            in.forwardImpulse = in.leftImpulse = 0.0F;
            in.up = in.down = in.left = in.right = in.jumping = false;
            p.setSprinting(false);
            return;
        }
        boolean noSprint = PlayerBodyState.isLowHealth(p.getHealth(), p.getMaxHealth())
                || PlayerBodyState.anyLegBrokenInMask(s.brokenMask());
        if (noSprint) {
            p.setSprinting(false);
            mc.options.keySprint.setDown(false);
        }
    }

    /** First-person arm blood overlay on YSM's rendered arm (both empty-hand and TaCZ weapon hands). */
    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void onRenderArm(RenderArmEvent event) {
        if (!event.isCanceled() || !YsmArmorBlood.isAvailable() || !ArmorStandModel.hasBloodGeometry()) return;
        var mc = Minecraft.getInstance();
        var p = mc.player;
        if (p == null || event.getPlayer() != p || com.myhd2.hd2mission.client.armory.RagdollYsmRenderer.isRagdolled(p)) return;
        int blood = bloodLevel(p.getUUID());
        if (blood <= 0) return;

        var suit = ArmoryClient.self();
        String armor = suit != null ? suit.armor() : "basic";
        boolean left = event.getArm() == HumanoidArm.LEFT;
        PoseStack pose = event.getPoseStack();
        MultiBufferSource buffers = event.getMultiBufferSource();

        pose.pushPose();
        try {
            // Exact YSM 2.6.5 first-person arm transform (o00O00oo00O0o00OoOO0OOOo) + main.json -> arm.json offset
            pose.translate(left ? 0.25D : -0.25D, 1.8D, 0.0D);
            pose.scale(-1.0F, -1.0F, 1.0F);
            pose.translate(left ? 0.25F : -0.25F, 5.25F / 16.0F, 0.0F);
            ArmorStandModel.drawFirstPersonArmBlood(pose, buffers, event.getPackedLight(), armor, left, blood);
            if (buffers instanceof MultiBufferSource.BufferSource bs) {
                RenderType rt = ArmorStandModel.bloodRenderType(blood);
                if (rt != null) bs.endBatch(rt);
            }
        } finally {
            pose.popPose();
        }
    }

    /** First-person dual-arm climbing hands: hides held weapon and animates both gauntlets grabbing & vaulting. */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onRenderHand(RenderHandEvent event) {
        var mc = Minecraft.getInstance();
        var p = mc.player;
        if (p == null || !p.isAlive() || p.isSpectator() || mc.getCameraEntity() != p
                || mc.options.hideGui || mc.screen != null) return;
        ClimbAnim anim = CLIMBS.get(p.getUUID());
        if (anim == null || anim.phase == ClimbState.Phase.NONE) return;

        // Hide held gun/item on both hands during wall climb.
        event.setCanceled(true);
        if (event.getHand() != InteractionHand.MAIN_HAND) return;

        var suit = ArmoryClient.self();
        String armor = suit != null ? suit.armor() : "basic";
        int blood = bloodLevel(p.getUUID());
        float partial = event.getPartialTick();
        float side = (p.getId() & 1) == 0 ? 1.0F : -1.0F;

        float leftPitch, rightPitch, leftY, rightY, leftZ, rightZ;
        if (anim.phase == ClimbState.Phase.HOOK) {
            float t = Mth.clamp((anim.age + partial) / (float) ClimbState.HOOK_TICKS, 0.0F, 1.0F);
            float ease = 1.0F - (1.0F - t) * (1.0F - t);
            leftPitch = Mth.lerp(ease, 62.0F, 128.0F);
            rightPitch = Mth.lerp(ease, 54.0F, 124.0F);
            leftY = Mth.lerp(ease, -0.64F, -0.26F);
            rightY = Mth.lerp(ease, -0.68F, -0.28F);
            leftZ = Mth.lerp(ease, -0.02F, -0.14F);
            rightZ = Mth.lerp(ease, -0.02F, -0.14F);
        } else {
            float t = Mth.clamp((anim.age + partial) / (float) ClimbState.VAULT_TICKS, 0.0F, 1.0F);
            float smooth = t * t * (3.0F - 2.0F * t);
            float alt = Mth.sin(t * Mth.PI) * 0.08F * side;
            leftPitch = Mth.lerp(smooth, 128.0F, 34.0F) - alt * 90.0F;
            rightPitch = Mth.lerp(smooth, 124.0F, 34.0F) + alt * 90.0F;
            leftY = Mth.lerp(smooth, -0.26F, -0.82F) - alt;
            rightY = Mth.lerp(smooth, -0.28F, -0.82F) + alt;
            leftZ = Mth.lerp(smooth, -0.14F, -0.02F);
            rightZ = Mth.lerp(smooth, -0.14F, -0.02F);
        }

        PoseStack pose = event.getPoseStack();
        MultiBufferSource buffers = event.getMultiBufferSource();
        int light = event.getPackedLight();

        // Left armored climbing arm
        drawFirstPersonClimbArm(pose, buffers, light, armor, blood, true, -0.34F, leftY, leftZ, leftPitch, -14.0F);
        // Right armored climbing arm
        drawFirstPersonClimbArm(pose, buffers, light, armor, blood, false, 0.34F, rightY, rightZ, rightPitch, 14.0F);
    }

    private static void drawFirstPersonClimbArm(PoseStack pose, MultiBufferSource buffers, int light,
                                                String armor, int blood, boolean left,
                                                float sx, float sy, float sz, float pitchDeg, float yawDeg) {
        pose.pushPose();
        try {
            pose.translate(sx, sy, sz);
            pose.mulPose(Axis.YP.rotationDegrees(yawDeg));
            pose.mulPose(Axis.XP.rotationDegrees(pitchDeg));
            pose.mulPose(Axis.ZP.rotationDegrees(left ? -8.0F : 8.0F));
            pose.scale(0.92F, 0.92F, 0.92F);
            // Move shoulder pivot of ArmorStandModel (+/-5.5/16, 21.5/16, 0) to local origin.
            pose.translate((left ? 5.5F : -5.5F) / 16.0F, -21.5F / 16.0F, 0.0F);
            if (left) {
                ArmorStandModel.drawLeftArm(pose, buffers, light, armor);
            } else {
                ArmorStandModel.drawRightArm(pose, buffers, light, armor);
            }
            if (blood > 0) {
                ArmorStandModel.drawFirstPersonArmBlood(pose, buffers, light, armor, left, blood);
            }
        } finally {
            pose.popPose();
        }
    }

    /** Camera wobble when HP < 10%, crisp jolt on hit flinch, and smooth heave/roll while climbing. */
    @SubscribeEvent
    public static void onCameraAngles(ViewportEvent.ComputeCameraAngles event) {
        var mc = Minecraft.getInstance();
        var p = mc.player;
        if (p == null || !p.isAlive() || mc.getCameraEntity() != p) return;
        float partial = (float) event.getPartialTick();
        float time = p.tickCount + partial;

        if (flinchTicks > 0 && flinchStrength > 0.0F) {
            float norm = Mth.clamp((flinchTicks - partial) / (float) FLINCH_MAX_TICKS, 0.0F, 1.0F);
            if (norm > 0.0F) {
                float punch = norm * norm;
                float s = flinchStrength;
                float rollKick = (flinchRollSign * 6.5F * punch + Mth.sin(time * 3.6F) * 3.8F * norm) * s;
                float pitchKick = (flinchPitchSign * 3.2F * punch + Mth.cos(time * 4.2F) * 2.2F * norm) * s;
                float yawKick = (flinchRollSign * 2.0F * punch + Mth.sin(time * 4.8F + 0.7F) * 1.4F * norm) * s;
                event.setRoll(event.getRoll() + rollKick);
                event.setPitch(Mth.clamp(event.getPitch() + pitchKick, -90.0F, 90.0F));
                event.setYaw(event.getYaw() + yawKick);
            }
        }
        if (PlayerBodyState.isLowHealth(p.getHealth(), p.getMaxHealth())) {
            event.setRoll(event.getRoll() + Mth.sin(time * 0.28F) * 0.9F);
            event.setPitch(Mth.clamp(event.getPitch() + Mth.sin(time * 0.42F + 1.1F) * 0.45F, -90.0F, 90.0F));
        }

        ClimbAnim anim = CLIMBS.get(p.getUUID());
        if (anim != null && anim.phase != ClimbState.Phase.NONE) {
            float side = (p.getId() & 1) == 0 ? 1.0F : -1.0F;
            float camScale = mc.options.getCameraType().isFirstPerson() ? 1.0F : 0.30F;
            if (anim.phase == ClimbState.Phase.HOOK) {
                float t = Mth.clamp((anim.age + partial) / (float) ClimbState.HOOK_TICKS, 0.0F, 1.0F);
                float heave = Mth.sin(t * Mth.PI * 0.85F) * camScale;
                event.setPitch(Mth.clamp(event.getPitch() - 10.5F * heave, -90.0F, 90.0F));
                event.setRoll(event.getRoll() - 2.2F * side * heave);
            } else {
                float t = Mth.clamp((anim.age + partial) / (float) ClimbState.VAULT_TICKS, 0.0F, 1.0F);
                float arc = Mth.sin(t * Mth.PI) * camScale;
                event.setRoll(event.getRoll() + arc * 8.5F * side);
                event.setPitch(Mth.clamp(event.getPitch() + arc * 13.5F, -90.0F, 90.0F));
            }
        }
    }

    /** Two-stage vanilla PlayerModel climb animation (fallback when YSM is not active). */
    public static void poseClimb(LivingEntity entity, PlayerModel<?> model) {
        var s = MedicClient.state(entity.getUUID());
        if (s == null || s.climb() == ClimbState.Phase.NONE || !entity.isAlive() || entity.isPassenger()) return;
        ClimbAnim anim = CLIMBS.get(entity.getUUID());
        float age = anim != null ? anim.age : 2.0F;
        applyClimbPose(model, s.climb(), age, (entity.getId() & 1) == 0 ? 1.0F : -1.0F);
        model.leftSleeve.copyFrom(model.leftArm);
        model.rightSleeve.copyFrom(model.rightArm);
        model.leftPants.copyFrom(model.leftLeg);
        model.rightPants.copyFrom(model.rightLeg);
        model.jacket.copyFrom(model.body);
    }

    private static void resetModelBind(PlayerModel<?> m) {
        m.head.setPos(0.0F, 0.0F, 0.0F);
        m.head.setRotation(0.0F, 0.0F, 0.0F);
        m.body.setPos(0.0F, 0.0F, 0.0F);
        m.body.setRotation(0.0F, 0.0F, 0.0F);
        m.leftArm.setPos(5.0F, 2.0F, 0.0F);
        m.leftArm.setRotation(0.0F, 0.0F, 0.0F);
        m.rightArm.setPos(-5.0F, 2.0F, 0.0F);
        m.rightArm.setRotation(0.0F, 0.0F, 0.0F);
        m.leftLeg.setPos(1.9F, 12.0F, 0.0F);
        m.leftLeg.setRotation(0.0F, 0.0F, 0.0F);
        m.rightLeg.setPos(-1.9F, 12.0F, 0.0F);
        m.rightLeg.setRotation(0.0F, 0.0F, 0.0F);
    }

    private static void applyClimbPose(PlayerModel<?> m, ClimbState.Phase phase, float age, float side) {
        resetModelBind(m);
        if (phase == ClimbState.Phase.HOOK) {
            float t = Mth.clamp(age / (float) ClimbState.HOOK_TICKS, 0.0F, 1.0F);
            float ease = 1.0F - (1.0F - t) * (1.0F - t);
            // Stage 1: leap upward, lean into the wall, both arms reach high overhead hooking the wall lip.
            m.head.setRotation(Mth.lerp(ease, -0.42F, -0.22F), 0.0F, 0.0F);
            m.body.setRotation(Mth.lerp(ease, 0.12F, 0.34F), 0.0F, 0.0F);
            m.leftArm.setRotation(Mth.lerp(ease, -1.75F, -3.02F), 0.14F, -0.22F);
            m.rightArm.setRotation(Mth.lerp(ease, -1.60F, -2.94F), -0.14F, 0.22F);
            m.leftArm.y = 2.0F - 1.5F * ease;
            m.rightArm.y = 2.0F - 1.5F * ease;
            // Athletic wall-push leg posture: one knee tucked up against the wall, other driving off.
            if (side > 0.0F) {
                m.rightLeg.setRotation(Mth.lerp(ease, 0.35F, -0.88F), 0.0F, 0.10F);
                m.rightLeg.y = 12.0F - 2.2F * ease;
                m.leftLeg.setRotation(Mth.lerp(ease, -0.25F, 0.52F), 0.0F, -0.06F);
            } else {
                m.leftLeg.setRotation(Mth.lerp(ease, 0.35F, -0.88F), 0.0F, -0.10F);
                m.leftLeg.y = 12.0F - 2.2F * ease;
                m.rightLeg.setRotation(Mth.lerp(ease, -0.25F, 0.52F), 0.0F, 0.06F);
            }
        } else {
            float t = Mth.clamp(age / (float) ClimbState.VAULT_TICKS, 0.0F, 1.0F);
            float smooth = t * t * (3.0F - 2.0F * t);
            float peak = Mth.sin(t * Mth.PI);
            // Stage 2: arms press down hard off the ledge, torso curls & rolls over, vaulting leg swings up onto top.
            m.head.setRotation(Mth.lerp(peak, 0.05F, 0.38F), -0.18F * side * peak, 0.0F);
            m.body.setRotation(0.18F * (1.0F - smooth) + 0.72F * peak, 0.0F, 0.28F * side * peak);
            m.body.y = 1.4F * peak;

            // Both arms sweep from overhead grab down through strong mantle push-off into standing balance.
            float armPitch = t < 0.55F
                    ? Mth.lerp(t / 0.55F, -2.98F, -1.18F)
                    : Mth.lerp((t - 0.55F) / 0.45F, -1.18F, -0.22F);
            m.leftArm.setRotation(armPitch - 0.15F * side * peak, 0.10F, -0.34F * peak - 0.10F);
            m.rightArm.setRotation(armPitch + 0.15F * side * peak, -0.10F, 0.34F * peak + 0.10F);
            m.leftArm.y = 2.0F + 1.2F * peak;
            m.rightArm.y = 2.0F + 1.2F * peak;

            // Lead leg swings high up onto ledge top (hip raised visibly like BoardingScene); trailing leg follows over.
            float leadArc = Mth.sin(Mth.clamp(t * 1.25F, 0.0F, 1.0F) * Mth.PI);
            float trailArc = Mth.sin(Mth.clamp((t - 0.25F) / 0.75F, 0.0F, 1.0F) * Mth.PI);
            if (side > 0.0F) {
                m.rightLeg.setRotation(-1.62F * leadArc, 0.0F, 0.24F * leadArc);
                m.rightLeg.y = 12.0F - 4.4F * leadArc;
                m.leftLeg.setRotation(Mth.lerp(smooth, 0.62F, -0.45F) * (1.0F - 0.5F * smooth) - 0.55F * trailArc, 0.0F, -0.14F * trailArc);
                m.leftLeg.y = 12.0F - 2.6F * trailArc;
            } else {
                m.leftLeg.setRotation(-1.62F * leadArc, 0.0F, -0.24F * leadArc);
                m.leftLeg.y = 12.0F - 4.4F * leadArc;
                m.rightLeg.setRotation(Mth.lerp(smooth, 0.62F, -0.45F) * (1.0F - 0.5F * smooth) - 0.55F * trailArc, 0.0F, 0.14F * trailArc);
                m.rightLeg.y = 12.0F - 2.6F * trailArc;
            }
        }
    }

    /** #1 Low-health dark gray-black filter + red blood border vignette, hit red border flash, and #2 limb icons. */
    @SubscribeEvent(priority = EventPriority.NORMAL)
    public static void renderHud(RenderGuiEvent.Post event) {
        var mc = Minecraft.getInstance();
        var p = mc.player;
        if (p == null || !p.isAlive() || p.isSpectator() || mc.options.hideGui) return;
        GuiGraphics g = event.getGuiGraphics();
        int w = g.guiWidth(), h = g.guiHeight();
        if (w <= 0 || h <= 0) return;

        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        boolean lowHp = PlayerBodyState.isLowHealth(p.getHealth(), p.getMaxHealth());
        boolean hitFlash = hitFlashTicks > 0 && hitFlashStrength > 0.0F;

        if (lowHp || hitFlash) {
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableDepthTest();
            RenderSystem.setShader(GameRenderer::getPositionColorShader);
            Matrix4f mat = g.pose().last().pose();
            Tesselator tess = Tesselator.getInstance();

            // #1 Low-health (<10%): dark gray-black desaturated wash + red blood vignette ring.
            if (lowHp) {
                float pulse = 0.85F + 0.15F * Mth.sin((p.tickCount + partial) * 0.35F);
                drawQuad(tess, mat, 0, 0, w, h, 0x16, 0x14, 0x16, (int) (108 * pulse));
                float bx = Math.max(28.0F, w * 0.17F);
                float by = Math.max(24.0F, h * 0.19F);
                drawEdge(tess, mat, w, h, bx, by, 0xA8, 0x0A, 0x0E, (int) (175 * pulse));
            }

            // #10 Per-hit red border flash (crisp crimson vignette ring around all 4 edges on every hit).
            if (hitFlash) {
                float frac = Mth.clamp((hitFlashTicks - partial) / (float) HIT_FLASH_MAX_TICKS, 0.0F, 1.0F);
                float curve = frac * (0.35F + 0.65F * frac) * hitFlashStrength;
                if (curve > 0.01F) {
                    float bx = Math.max(32.0F, w * 0.16F);
                    float by = Math.max(28.0F, h * 0.18F);
                    drawEdge(tess, mat, w, h, bx, by, 0xC8, 0x0C, 0x10, (int) (185 * curve));
                    float rimX = Math.max(12.0F, w * 0.055F);
                    float rimY = Math.max(10.0F, h * 0.065F);
                    drawEdge(tess, mat, w, h, rimX, rimY, 0xEE, 0x18, 0x1A, (int) (145 * curve));
                }
            }

            RenderSystem.enableDepthTest();
            RenderSystem.disableBlend();
        }

        // #2 Red squares with black limb icons + L/R directly above the stamina bar (no stick figure).
        var s = MedicClient.local();
        if (s == null || mc.screen != null) return;
        int mask = s.brokenMask();
        if (mask == 0) return;
        List<PlayerBodyState.Part> broken = new ArrayList<>(5);
        for (PlayerBodyState.Part part : PlayerBodyState.Part.values()) {
            if ((mask & part.mask()) != 0) broken.add(part);
        }
        if (broken.isEmpty()) return;
        int size = 16, gap = 3;
        int totalW = broken.size() * size + (broken.size() - 1) * gap;
        int startX = w / 2 - totalW / 2;
        int y = h - 30;
        for (int i = 0; i < broken.size(); i++) {
            drawLimbBadge(g, mc, broken.get(i), startX + i * (size + gap), y, size);
        }
    }

    private static void drawLimbBadge(GuiGraphics g, Minecraft mc, PlayerBodyState.Part part, int x, int y, int s) {
        g.fill(x - 1, y - 1, x + s + 1, y + s + 1, 0xFF3A0909);
        g.fill(x, y, x + s, y + s, 0xE6CF1F24);
        int ink = 0xFF120B0B;
        if (part.isArm()) {
            g.fill(x + 2, y + 3, x + 5, y + 10, ink);
            g.fill(x + 4, y + 9, x + 10, y + 12, ink);
            g.fill(x + 8, y + 10, x + 11, y + 13, ink);
        } else if (part.isLeg()) {
            g.fill(x + 3, y + 2, x + 6, y + 8, ink);
            g.fill(x + 4, y + 7, x + 7, y + 12, ink);
            g.fill(x + 4, y + 11, x + 10, y + 13, ink);
        } else {
            g.fill(x + 3, y + 3, x + 13, y + 5, ink);
            g.fill(x + 4, y + 6, x + 12, y + 8, ink);
            g.fill(x + 5, y + 9, x + 11, y + 11, ink);
            g.fill(x + 7, y + 3, x + 9, y + 13, ink);
        }
        if (!part.sideLabel.isEmpty()) {
            g.drawString(mc.font, part.sideLabel, x + s - 6, y + 1, ink, false);
        }
    }

    /**
     * #3 Third-person SuitActor climbing animation (replaces stiff YSM during HOOK/VAULT)
     * and #9 Skin-tight YSM bone-following Terminid blood overlay on armor plates.
     */
    @SubscribeEvent
    public static void renderBodyBlood(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        if (BLOOD.isEmpty() && CLIMBS.isEmpty()) return;
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;
        var camera = event.getCamera();
        var eye = camera.getPosition();
        var poses = event.getPoseStack();
        var buffers = mc.renderBuffers().bufferSource();
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(true);
        int bloodFlushMask = 0;

        for (AbstractClientPlayer player : mc.level.players()) {
            if (!player.isAlive() || player.isSpectator() || player.isInvisible()
                    || player.isInvisibleTo(mc.player)
                    || com.myhd2.hd2mission.client.armory.RagdollYsmRenderer.isRagdolled(player)) continue;
            if (player == camera.getEntity() && !camera.isDetached()) continue;
            if (player.distanceToSqr(mc.player) > 48 * 48) continue;

            // 1) Third-person climbing animation via SuitActor (works cleanly under YSM)
            if (climbPosed(player)) {
                ClimbAnim anim = CLIMBS.get(player.getUUID());
                if (anim != null) {
                    if (!anim.capturedYaw) {
                        anim.faceYaw = player.yBodyRot;
                        anim.capturedYaw = true;
                    }
                    if (climbActor == null) climbActor = new SuitActor();
                    var suit = ArmoryClient.outfit(player.getUUID());
                    float side = (player.getId() & 1) == 0 ? 1.0F : -1.0F;
                    applyClimbPose(climbActor.model, anim.phase, anim.age + partial, side);
                    Vec3 pos = player.getPosition(partial);
                    int light = mc.getEntityRenderDispatcher().getPackedLightCoords(player, partial);
                    int blood = bloodLevel(player.getUUID());
                    poses.pushPose();
                    try {
                        SuitActor.transform(poses, pos.subtract(eye), anim.faceYaw, player.getScale());
                        ArmorStandModel.drawPosed(poses, buffers, light, suit.helmet(), suit.armor(), climbActor.model);
                        if (blood > 0) {
                            ArmorStandModel.drawPosedBlood(poses, buffers, light,
                                    suit.helmet(), suit.armor(), climbActor.model, 0.0F, blood);
                            bloodFlushMask |= 1 << Math.clamp(blood - 1, 0, 2);
                        }
                    } finally {
                        poses.popPose();
                    }
                }
                continue;
            }

            // 2) Skin-tight Terminid blood on YSM armor following every animated bone
            // (LocalAppearance.replaced + RagdollYsmRenderer + scenes that render their own SuitActor blood pass)
            if (com.myhd2.hd2mission.client.pose.ClientPoseArbiter.shouldSkipBodyBlood(player)) continue;
            int lvl = bloodLevel(player.getUUID());
            if (lvl <= 0) continue;

            RenderType rt = ArmorStandModel.bloodRenderType(lvl);
            if (rt == null) continue;
            var suit = ArmoryClient.outfit(player.getUUID());
            String helmet = suit != null ? suit.helmet() : "basic";
            String armor = suit != null ? suit.armor() : "basic";
            Vec3 pos = player.getPosition(partial);
            float yaw = Mth.rotLerp(partial, player.yBodyRotO, player.yBodyRot);
            float scale = player.getScale();
            int light = mc.getEntityRenderDispatcher().getPackedLightCoords(player, partial);
            VertexConsumer vc = buffers.getBuffer(rt);

            boolean drawnOnYsm;
            poses.pushPose();
            try {
                poses.translate(pos.x - eye.x, pos.y - eye.y, pos.z - eye.z);
                poses.mulPose(Axis.YP.rotationDegrees(180.0F - yaw));
                poses.scale(scale, scale, scale);
                drawnOnYsm = YsmArmorBlood.render(player, poses, vc, light, helmet, armor);
            } finally {
                poses.popPose();
            }

            if (!drawnOnYsm) {
                // Non-YSM fallback: match player walk/look/crouch on SuitActor armor silhouette
                if (fallbackBloodActor == null) fallbackBloodActor = new SuitActor();
                var m = fallbackBloodActor.model;
                resetModelBind(m);
                float look = Mth.wrapDegrees(Mth.rotLerp(partial, player.yHeadRotO, player.yHeadRot) - yaw);
                float walk = 0.72F * player.walkAnimation.speed(partial)
                        * Mth.cos(player.walkAnimation.position(partial) * 0.6662F);
                m.head.setRotation(player.getViewXRot(partial) * Mth.DEG_TO_RAD, look * Mth.DEG_TO_RAD, 0.0F);
                m.leftLeg.setRotation(walk, 0.0F, 0.0F);
                m.rightLeg.setRotation(-walk, 0.0F, 0.0F);
                m.leftArm.setRotation(-walk * 0.65F, 0.0F, -0.06F);
                m.rightArm.setRotation(walk * 0.65F, 0.0F, 0.06F);
                if (player.isCrouching()) m.body.xRot = 0.45F;
                poses.pushPose();
                try {
                    Vec3 offset = pos.subtract(eye);
                    if (player.isCrouching()) offset = offset.add(0.0D, -0.16D * scale, 0.0D);
                    SuitActor.transform(poses, offset, yaw, scale);
                    ArmorStandModel.drawPosedBlood(poses, buffers, light, helmet, armor, m, 0.0F, lvl);
                } finally {
                    poses.popPose();
                }
            }
            bloodFlushMask |= 1 << Math.clamp(lvl - 1, 0, 2);
        }

        for (int i = 0; i < 3; i++) {
            if ((bloodFlushMask & (1 << i)) != 0) {
                RenderType rt = ArmorStandModel.bloodRenderType(i + 1);
                if (rt != null) buffers.endBatch(rt);
            }
        }
    }

    private static void drawQuad(Tesselator tess, Matrix4f mat, float x0, float y0, float x1, float y1,
                                 int r, int g, int b, int a) {
        com.myhd2.hd2mission.client.hud.ClientHudRouter.drawWashQuad(tess, mat, x0, y0, x1, y1, r, g, b, a);
    }

    private static void drawEdge(Tesselator tess, Matrix4f mat, int w, int h,
                                 float bx, float by, int r, int g, int b, int a) {
        com.myhd2.hd2mission.client.hud.ClientHudRouter.drawEdgeVignette(tess, mat, w, h, bx, by, r, g, b, a);
    }
}
