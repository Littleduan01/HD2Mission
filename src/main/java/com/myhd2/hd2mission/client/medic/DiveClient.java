package com.myhd2.hd2mission.client.medic;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.client.EvacPanelClient;
import com.myhd2.hd2mission.client.armory.ArmorStandModel;
import com.myhd2.hd2mission.client.armory.ArmoryClient;
import com.myhd2.hd2mission.client.armory.RagdollYsmRenderer;
import com.myhd2.hd2mission.client.armory.SuitActor;
import com.myhd2.hd2mission.field.Dive.Phase;
import com.myhd2.hd2mission.field.DivePose;
import com.myhd2.hd2mission.field.FieldKit.Block;
import com.myhd2.hd2mission.network.DivePayload;
import com.myhd2.hd2mission.network.FieldPayload.State;
import com.myhd2.hd2weapons.stratagem.client.StratagemClient;
import com.myhd2.hd2weapons.stratagem.client.StratagemClientState;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.*;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

@EventBusSubscriber(modid = HD2Mission.MOD_ID, value = Dist.CLIENT)
public final class DiveClient {
    private DiveClient() {}

    private static final KeyMapping KEY = new KeyMapping("key.hd2mission.dive", KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_LEFT_ALT, "key.categories.hd2mission.field");

    private static final float RISE_VISUAL_TICKS = 7.0F;
    private static final float SPRINT_RISE_TICKS = 6.0F;

    private enum DiveStyle {
        FORWARD, BACKWARD, LEFT, RIGHT
    }

    private static final class DiveAnim {
        Phase phase;
        DiveStyle style;
        int age;
        float launchYaw;
        boolean yawCaptured;
        boolean visualRising;
        int riseAge;
        float riseDuration = RISE_VISUAL_TICKS;

        DiveAnim(Phase phase, DiveStyle style) {
            this.phase = phase;
            this.style = style;
        }
    }

    private static final Map<UUID, DiveAnim> DIVES = new HashMap<>();
    private static SuitActor diveActor;
    private static Phase phase = Phase.UP;
    private static int age, retryRise, clientTick;
    private static long sequence;
    private static boolean armed;
    private static DiveStyle localStyle = DiveStyle.FORWARD;
    private static DiveStyle pendingStyle = DiveStyle.FORWARD;
    private static int pendingTick = -100;
    private static int localVisualRiseAge = -1;
    private static float localVisualRiseDuration = RISE_VISUAL_TICKS;
    private static DiveStyle localVisualRiseStyle = DiveStyle.FORWARD;

    @SubscribeEvent
    public static void register(RegisterKeyMappingsEvent event) {
        event.register(KEY);
    }

    public static boolean isDiving() {
        return phase != Phase.UP;
    }

    public static boolean isProne() {
        return phase == Phase.PRONE;
    }

    /** Sends a stand-up request from PRONE (triggers server RISE animation). */
    public static boolean requestStandUp() {
        var s = MedicClient.local();
        if (s == null || phase != Phase.PRONE || s.block() != Block.FREE) return false;
        PacketDistributor.sendToServer(new DivePayload(s.attempt(), s.epoch(), s.life(), ++sequence, 0, 0, false));
        return true;
    }

    static void clear() {
        update(null);
        DIVES.clear();
        diveActor = null;
        armed = false;
        localStyle = DiveStyle.FORWARD;
        pendingStyle = DiveStyle.FORWARD;
        pendingTick = -100;
        localVisualRiseAge = -1;
        localVisualRiseDuration = RISE_VISUAL_TICKS;
        localVisualRiseStyle = DiveStyle.FORWARD;
        KEY.setDown(false);
        while (KEY.consumeClick()) {}
    }

    static void update(State s) {
        var next = s == null ? Phase.UP : s.dive();
        var p = Minecraft.getInstance().player;
        if (p != null && (next != Phase.UP || phase != Phase.UP)) {
            ((DivePose) p).hd2mission$low(next != Phase.UP);
        }
        if (next != phase) {
            if (phase == Phase.UP && (next == Phase.LAUNCH || next == Phase.AIR)) {
                localStyle = (clientTick - pendingTick <= 16) ? pendingStyle : DiveStyle.FORWARD;
                localVisualRiseAge = -1;
            } else if (next == Phase.RISE) {
                localVisualRiseAge = -1;
            } else if (next == Phase.UP) {
                if (s != null && !s.clear() && p != null && p.isAlive() && !p.isPassenger()
                        && !RagdollYsmRenderer.isRagdolled(p)) {
                    if (phase == Phase.RISE) {
                        localVisualRiseStyle = localStyle;
                        localVisualRiseDuration = RISE_VISUAL_TICKS;
                        localVisualRiseAge = Math.min((int) RISE_VISUAL_TICKS - 1, Math.max(0, age));
                    } else if (phase == Phase.PRONE) {
                        localVisualRiseStyle = localStyle;
                        localVisualRiseDuration = SPRINT_RISE_TICKS;
                        localVisualRiseAge = 0;
                    } else {
                        localVisualRiseAge = -1;
                    }
                } else {
                    localVisualRiseAge = -1;
                }
                localStyle = DiveStyle.FORWARD;
            }
            age = 0;
            retryRise = 0;
        }
        phase = next;
    }

    /** Syncs dive phase, directional style (forward/backward/left/right), and stand-up animation. */
    static void syncState(State s, boolean isLocal) {
        if (s == null) return;
        if (isLocal) update(s);
        if (s.clear()) {
            DIVES.remove(s.owner());
            return;
        }
        if (s.dive() == Phase.UP) {
            DiveAnim existing = DIVES.get(s.owner());
            if (existing != null && canVisualRise(s.owner())) {
                if (existing.phase == Phase.RISE && existing.riseAge < existing.riseDuration) {
                    existing.phase = Phase.UP;
                    existing.visualRising = true;
                    return;
                }
                if (existing.phase == Phase.PRONE) {
                    existing.phase = Phase.UP;
                    existing.visualRising = true;
                    existing.riseAge = 0;
                    existing.riseDuration = SPRINT_RISE_TICKS;
                    return;
                }
            }
            DIVES.remove(s.owner());
            return;
        }
        DiveAnim anim = DIVES.get(s.owner());
        if (anim == null) {
            DiveStyle style = isLocal ? localStyle : detectRemoteStyle(s.owner());
            anim = new DiveAnim(s.dive(), style);
            if (s.dive() == Phase.RISE) {
                anim.riseAge = 0;
                anim.riseDuration = RISE_VISUAL_TICKS;
            }
            DIVES.put(s.owner(), anim);
        } else if (anim.phase != s.dive()) {
            if ((anim.phase == Phase.UP) && (s.dive() == Phase.LAUNCH || s.dive() == Phase.AIR)) {
                anim.style = isLocal ? localStyle : detectRemoteStyle(s.owner());
                anim.yawCaptured = false;
                anim.visualRising = false;
                anim.riseAge = 0;
            } else if (anim.style == DiveStyle.FORWARD && !isLocal
                    && (s.dive() == Phase.LAUNCH || s.dive() == Phase.AIR)) {
                // Velocity update may arrive a tick after LAUNCH state for remote players.
                DiveStyle detected = detectRemoteStyle(s.owner());
                if (detected != DiveStyle.FORWARD) anim.style = detected;
            }
            if (s.dive() == Phase.RISE) {
                anim.visualRising = false;
                anim.riseAge = 0;
                anim.riseDuration = RISE_VISUAL_TICKS;
            }
            anim.phase = s.dive();
            anim.age = 0;
        }
    }

    private static boolean canVisualRise(UUID id) {
        var mc = Minecraft.getInstance();
        if (mc.level == null) return false;
        var player = mc.level.getPlayerByUUID(id);
        return player != null && player.isAlive() && !player.isPassenger()
                && !player.isSpectator() && !RagdollYsmRenderer.isRagdolled(player);
    }

    private static DiveStyle detectRemoteStyle(UUID id) {
        var mc = Minecraft.getInstance();
        if (mc.level == null) return DiveStyle.FORWARD;
        var player = mc.level.getPlayerByUUID(id);
        if (player == null) return DiveStyle.FORWARD;
        double vx = player.getX() - player.xo;
        double vz = player.getZ() - player.zo;
        if (vx * vx + vz * vz < 1e-4) {
            Vec3 dm = player.getDeltaMovement();
            vx = dm.x;
            vz = dm.z;
        }
        double speed = Math.hypot(vx, vz);
        if (speed < 0.04D) return DiveStyle.FORWARD;
        double yawRad = Math.toRadians(player.getYRot());
        double fx = -Math.sin(yawRad), fz = Math.cos(yawRad);
        // Matches Dive.direction(yaw, 0, +1): left vector is (+cos(yaw), +sin(yaw)).
        double lx = Math.cos(yawRad), lz = Math.sin(yawRad);
        double dotFwd = (vx * fx + vz * fz) / speed;
        double dotLeft = (vx * lx + vz * lz) / speed;
        if (dotFwd < -0.30D) return DiveStyle.BACKWARD;
        if (dotLeft > 0.35D) return DiveStyle.LEFT;
        if (dotLeft < -0.35D) return DiveStyle.RIGHT;
        return DiveStyle.FORWARD;
    }

    /**
     * True when the player should render via SuitActor dive/rise pose instead of YSM:
     * - BACKWARD / LEFT / RIGHT dives across all active phases (LAUNCH, AIR, SLIDE, PRONE, RISE)
     * - ALL dive directions (including FORWARD) during stand-up (RISE and visual rise follow-through).
     */
    public static boolean backDivePosed(Entity entity) {
        if (!(entity instanceof AbstractClientPlayer p) || !p.isAlive() || p.isSpectator()
                || p.isInvisible() || p.isPassenger() || p.isSleeping()
                || ArmoryClient.outfit(p.getUUID()) == null
                || MedicClient.posed(p) || FieldBodyClient.climbPosed(p)
                || RagdollYsmRenderer.isRagdolled(p)) {
            return false;
        }
        DiveAnim anim = DIVES.get(p.getUUID());
        if (anim == null) return false;
        if (anim.phase == Phase.RISE || anim.visualRising) return true;
        return anim.style != DiveStyle.FORWARD && anim.phase != Phase.UP;
    }

    public static String label() {
        if (phase == Phase.UP && localVisualRiseAge >= 0) return "起身";
        return switch (phase) {
            case UP -> "";
            case LAUNCH, AIR -> switch (localStyle) {
                case BACKWARD -> "后仰飞扑";
                case LEFT -> "左扑";
                case RIGHT -> "右扑";
                case FORWARD -> "飞扑";
            };
            case SLIDE -> "滑行";
            case PRONE -> localStyle == DiveStyle.BACKWARD ? "仰卧" : "俯卧";
            case RISE -> "起身";
        };
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post e) {
        clientTick++;
        var mc = Minecraft.getInstance();
        var p = mc.player;
        var s = MedicClient.local();
        if (localVisualRiseAge >= 0) {
            localVisualRiseAge++;
            if (phase != Phase.UP || localVisualRiseAge >= localVisualRiseDuration
                    || p == null || !p.isAlive() || p.isPassenger() || RagdollYsmRenderer.isRagdolled(p)) {
                localVisualRiseAge = -1;
            }
        }
        if (!DIVES.isEmpty()) {
            DIVES.entrySet().removeIf(entry -> {
                DiveAnim a = entry.getValue();
                a.age++;
                if (a.phase == Phase.RISE || a.visualRising) {
                    a.riseAge++;
                }
                if (mc.level == null) return true;
                var pl = mc.level.getPlayerByUUID(entry.getKey());
                if (pl == null || !pl.isAlive() || pl.isPassenger() || RagdollYsmRenderer.isRagdolled(pl)) {
                    return true;
                }
                if (a.visualRising && a.riseAge >= a.riseDuration) {
                    return true;
                }
                if (a.style == DiveStyle.FORWARD && (a.phase == Phase.LAUNCH || a.phase == Phase.AIR) && a.age <= 3
                        && (p == null || !entry.getKey().equals(p.getUUID()))) {
                    DiveStyle detected = detectRemoteStyle(entry.getKey());
                    if (detected != DiveStyle.FORWARD) a.style = detected;
                }
                return false;
            });
        }
        if (s == null || p == null || !p.isAlive() || p.isPassenger() || p.isSpectator() || s.block() == Block.LOCKED) {
            clear();
            return;
        }
        age++;
        boolean clicked = false;
        while (KEY.consumeClick()) clicked = true;
        if (mc.screen != null || mc.getCameraEntity() != p || !mc.isWindowActive() || EvacPanelClient.ownsPanel(p)
                || StratagemClientState.inputting() || StratagemClient.STRATAGEM_KEY.isDown()) {
            armed = false;
            KEY.setDown(false);
            return;
        }
        boolean sprint = mc.options.keySprint.isDown();
        if (!sprint) retryRise = 0;
        if (sprint && phase == Phase.PRONE && s.block() == Block.FREE && age >= retryRise) {
            retryRise = age + 6;
            PacketDistributor.sendToServer(new DivePayload(s.attempt(), s.epoch(), s.life(), ++sequence, 0, 0, true));
        } else if (armed && clicked && s.block() == Block.FREE && (phase == Phase.UP || phase == Phase.PRONE)) {
            int fwd = Float.compare(p.input.forwardImpulse, 0f);
            int lft = Float.compare(p.input.leftImpulse, 0f);
            if (phase == Phase.UP) {
                if (fwd < 0) pendingStyle = DiveStyle.BACKWARD;
                else if (lft > 0) pendingStyle = DiveStyle.LEFT;
                else if (lft < 0) pendingStyle = DiveStyle.RIGHT;
                else pendingStyle = DiveStyle.FORWARD;
                pendingTick = clientTick;
                CrouchClient.clear();
            }
            PacketDistributor.sendToServer(new DivePayload(s.attempt(), s.epoch(), s.life(), ++sequence, fwd, lft, false));
            armed = false;
        }
        if (!KEY.isDown()) armed = true;
    }

    @SubscribeEvent
    public static void input(MovementInputUpdateEvent e) {
        if (phase == Phase.UP || e.getEntity() != Minecraft.getInstance().player) return;
        var input = e.getInput();
        input.jumping = false;
        e.getEntity().setSprinting(false);
        if (phase != Phase.PRONE) {
            input.forwardImpulse = input.leftImpulse = 0;
            input.up = input.down = input.left = input.right = false;
        }
    }

    @SubscribeEvent
    public static void camera(ViewportEvent.ComputeCameraAngles e) {
        var mc = Minecraft.getInstance();
        if (!mc.options.getCameraType().isFirstPerson() || mc.getCameraEntity() != mc.player) return;
        float partial = (float) e.getPartialTick();

        // Stand-up camera heave (works for ALL dive styles, including visual follow-through after sprint-rise).
        if (phase == Phase.RISE || (phase == Phase.UP && localVisualRiseAge >= 0)) {
            float rAge = phase == Phase.RISE ? (age + partial) : (localVisualRiseAge + partial);
            float rDur = phase == Phase.RISE ? RISE_VISUAL_TICKS : localVisualRiseDuration;
            DiveStyle rStyle = phase == Phase.RISE ? localStyle : localVisualRiseStyle;
            float t = Mth.clamp(rAge / rDur, 0.0F, 1.0F);
            float heave = Mth.sin(t * Mth.PI);
            float dirRoll = rStyle == DiveStyle.LEFT ? -2.8F : (rStyle == DiveStyle.RIGHT ? 2.8F : 1.6F);
            if (rStyle == DiveStyle.BACKWARD) {
                e.setPitch(Mth.clamp(e.getPitch() - 5.2F * heave, -90.0F, 90.0F));
            } else {
                // Push off ground (brief dip) then heave smoothly upright.
                float pushCurve = Mth.sin(t * Mth.PI * 2.0F) * (1.0F - 0.35F * t);
                e.setPitch(Mth.clamp(e.getPitch() + 3.4F * pushCurve - 3.6F * heave, -90.0F, 90.0F));
            }
            e.setRoll(e.getRoll() + dirRoll * heave);
            return;
        }

        if (phase == Phase.UP) return;

        if (localStyle == DiveStyle.BACKWARD) {
            float side = (mc.player.getId() & 1) == 0 ? 1.0F : -1.0F;
            switch (phase) {
                case LAUNCH -> {
                    float t = Mth.clamp((age + partial) / 2.0F, 0.0F, 1.0F);
                    e.setPitch(Mth.clamp(e.getPitch() - 5.5F * t, -90.0F, 90.0F));
                    e.setRoll(e.getRoll() + 3.0F * side * t);
                }
                case AIR -> {
                    float t = Mth.clamp((age + partial) / 6.0F, 0.0F, 1.0F);
                    float ease = 1.0F - (1.0F - t) * (1.0F - t);
                    e.setPitch(Mth.clamp(e.getPitch() - Mth.lerp(ease, 5.5F, 7.5F), -90.0F, 90.0F));
                    e.setRoll(e.getRoll() + 3.5F * side * (1.0F - 0.4F * ease));
                }
                case SLIDE -> {
                    float t = Mth.clamp((age + partial) / 5.0F, 0.0F, 1.0F);
                    e.setPitch(Mth.clamp(e.getPitch() + 8.5F * Mth.sin(t * Mth.PI), -90.0F, 90.0F));
                    e.setRoll(e.getRoll() + 4.2F * side * Mth.sin(t * Mth.PI * 1.5F) * (1.0F - t));
                }
                default -> { }
            }
            return;
        }

        if (localStyle == DiveStyle.LEFT || localStyle == DiveStyle.RIGHT) {
            // Left dive tilts view counter-clockwise (-roll); right dive tilts clockwise (+roll).
            float rollSign = localStyle == DiveStyle.LEFT ? -1.0F : 1.0F;
            switch (phase) {
                case LAUNCH -> {
                    float t = Mth.clamp((age + partial) / 2.0F, 0.0F, 1.0F);
                    e.setRoll(e.getRoll() + rollSign * 11.5F * t);
                    e.setPitch(Mth.clamp(e.getPitch() + 2.2F * t, -90.0F, 90.0F));
                }
                case AIR -> {
                    float t = Mth.clamp((age + partial) / 6.0F, 0.0F, 1.0F);
                    float ease = 1.0F - (1.0F - t) * (1.0F - t);
                    e.setRoll(e.getRoll() + rollSign * Mth.lerp(ease, 11.5F, 14.5F));
                    e.setPitch(Mth.clamp(e.getPitch() + Mth.lerp(ease, 2.2F, 3.8F), -90.0F, 90.0F));
                }
                case SLIDE -> {
                    float t = Mth.clamp((age + partial) / 5.0F, 0.0F, 1.0F);
                    float smooth = t * t * (3.0F - 2.0F * t);
                    e.setRoll(e.getRoll() + rollSign * Mth.lerp(smooth, 14.5F, 2.5F));
                    e.setPitch(Mth.clamp(e.getPitch() + 5.8F * Mth.sin(t * Mth.PI), -90.0F, 90.0F));
                }
                case PRONE -> {
                    float t = Mth.clamp((age + partial) / 4.0F, 0.0F, 1.0F);
                    e.setRoll(e.getRoll() + rollSign * 2.5F * (1.0F - t));
                }
                default -> { }
            }
            return;
        }

        if (phase != Phase.SLIDE || !mc.options.bobView().get()) return;
        float t = Math.min(1f, (age + partial) / 5f);
        e.setPitch(Math.min(90, e.getPitch() + 2.5f * (float) Math.sin(Math.PI * t)));
    }

    /**
     * Third-person SuitActor animations for:
     * - Backward supine dive
     * - Left / right lateral dives
     * - Stand-up (RISE) animation for all dive directions
     */
    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES || DIVES.isEmpty()) return;
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;
        var camera = event.getCamera();
        var eye = camera.getPosition();
        var poses = event.getPoseStack();
        var buffers = mc.renderBuffers().bufferSource();
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(true);
        int bloodFlushMask = 0;

        for (AbstractClientPlayer p : mc.level.players()) {
            if (!backDivePosed(p)) continue;
            if (p == camera.getEntity() && !camera.isDetached()) continue;
            if (p.distanceToSqr(mc.player) > 48 * 48) continue;

            DiveAnim anim = DIVES.get(p.getUUID());
            if (anim == null) continue;
            var suit = ArmoryClient.outfit(p.getUUID());
            if (diveActor == null) diveActor = new SuitActor();
            var m = diveActor.model;
            resetBind(m);

            float tAge = anim.age + partial;
            float yaw = Mth.rotLerp(partial, p.yBodyRotO, p.yBodyRot);
            if (!anim.yawCaptured) {
                anim.launchYaw = yaw;
                anim.yawCaptured = true;
            }
            boolean rising = anim.phase == Phase.RISE || anim.visualRising;
            // Lock launch yaw during ballistic air/slide; allow turning while PRONE or RISE.
            float bodyYaw = (!rising && (anim.phase == Phase.LAUNCH || anim.phase == Phase.AIR || anim.phase == Phase.SLIDE))
                    ? anim.launchYaw : yaw;
            float headYaw = Mth.wrapDegrees(Mth.rotLerp(partial, p.yHeadRotO, p.yHeadRot) - bodyYaw) * Mth.DEG_TO_RAD;
            float viewPitch = p.getViewXRot(partial) * Mth.DEG_TO_RAD;
            ItemStack mainItem = p.getMainHandItem();
            boolean armedItem = !mainItem.isEmpty();

            float pitchDeg = 0.0F;
            float rollDeg = 0.0F;
            float yawTwistDeg = 0.0F;
            float pivotY = 0.85F;

            if (rising) {
                float t = Mth.clamp((anim.riseAge + partial) / Math.max(1.0F, anim.riseDuration), 0.0F, 1.0F);
                float smooth = t * t * (3.0F - 2.0F * t);
                float arc = Mth.sin(t * Mth.PI);
                if (anim.style == DiveStyle.BACKWARD) {
                    // Supine sit-up & spring to feet.
                    pitchDeg = Mth.lerp(smooth, 88.0F, 0.0F);
                    pivotY = Mth.lerp(smooth, 0.19F, 0.85F);
                    m.head.setRotation(Mth.lerp(smooth, 0.88F, viewPitch), headYaw * smooth, 0.0F);
                    if (armedItem) {
                        float armAim = Mth.lerp(smooth, -0.35F, -1.15F + viewPitch * 0.45F);
                        m.rightArm.setRotation(armAim, -0.18F * smooth, 0.24F * arc);
                        m.leftArm.setRotation(Mth.lerp(smooth, 0.45F, -1.05F + viewPitch * 0.45F),
                                0.30F * smooth, -0.38F * arc);
                    } else {
                        m.leftArm.setRotation(-0.68F * arc, 0.0F, -0.38F * arc);
                        m.rightArm.setRotation(0.45F * arc, 0.0F, 0.38F * arc);
                    }
                    m.leftLeg.setRotation(-0.78F * arc, 0.0F, -0.14F * (1.0F - smooth));
                    m.leftLeg.y = 12.0F - 2.4F * arc;
                    m.rightLeg.setRotation(-0.46F * arc, 0.0F, 0.14F * (1.0F - smooth));
                } else {
                    // Belly-down push-up & tactical lunge rise (for FORWARD, LEFT, and RIGHT dives).
                    float lungeSide = anim.style == DiveStyle.LEFT ? -1.0F
                            : (anim.style == DiveStyle.RIGHT ? 1.0F : ((p.getId() & 1) == 0 ? 1.0F : -1.0F));
                    pitchDeg = Mth.lerp(smooth, -86.0F, 0.0F);
                    rollDeg = (anim.style == DiveStyle.FORWARD ? 5.0F * lungeSide : 10.0F * -lungeSide) * arc;
                    pivotY = Mth.lerp(smooth, 0.21F, 0.85F);
                    m.head.setRotation(Mth.lerp(smooth, -0.92F, viewPitch), headYaw * smooth, 0.0F);
                    m.body.setRotation(0.24F * arc, 0.0F, 0.0F);

                    // Push off ground with hands in first half, then bring rifle/arms smoothly up to ready.
                    float push = Mth.clamp(t / 0.55F, 0.0F, 1.0F);
                    float ready = Mth.clamp((t - 0.45F) / 0.55F, 0.0F, 1.0F);
                    float readySmooth = ready * ready * (3.0F - 2.0F * ready);
                    float bracePitch = Mth.lerp(push, -2.05F, -0.78F);
                    if (armedItem) {
                        m.rightArm.setRotation(Mth.lerp(readySmooth, bracePitch, -1.22F + viewPitch * 0.45F),
                                Mth.lerp(readySmooth, -0.10F, -0.18F), 0.30F * arc);
                        m.leftArm.setRotation(Mth.lerp(readySmooth, bracePitch - 0.12F, -1.14F + viewPitch * 0.45F),
                                Mth.lerp(readySmooth, 0.10F, 0.34F), -0.32F * arc);
                    } else {
                        float armPitch = Mth.lerp(readySmooth, bracePitch, -0.12F);
                        m.leftArm.setRotation(armPitch, 0.08F * arc, -0.34F * arc);
                        m.rightArm.setRotation(armPitch, -0.08F * arc, 0.34F * arc);
                    }

                    // Athletic lunge: lead knee tucks aggressively under chest, rear leg drives off toes.
                    if (lungeSide > 0.0F) {
                        m.rightLeg.setRotation(-1.28F * arc, 0.0F, 0.14F * arc);
                        m.rightLeg.y = 12.0F - 3.1F * arc;
                        m.leftLeg.setRotation(0.56F * arc, 0.0F, -0.10F * arc);
                    } else {
                        m.leftLeg.setRotation(-1.28F * arc, 0.0F, -0.14F * arc);
                        m.leftLeg.y = 12.0F - 3.1F * arc;
                        m.rightLeg.setRotation(0.56F * arc, 0.0F, 0.10F * arc);
                    }
                }
            } else if (anim.style == DiveStyle.BACKWARD) {
                switch (anim.phase) {
                    case LAUNCH -> {
                        float t = Mth.clamp(tAge / 2.0F, 0.0F, 1.0F);
                        pitchDeg = Mth.lerp(t, 18.0F, 58.0F);
                        pivotY = Mth.lerp(t, 0.85F, 0.72F);
                        float backRad = pitchDeg * Mth.DEG_TO_RAD;
                        m.head.setRotation(Mth.lerp(t, 0.28F, 0.56F), headYaw * 0.45F, 0.0F);
                        if (armedItem) {
                            float aim = -1.52F + backRad + viewPitch * 0.45F;
                            m.rightArm.setRotation(aim, -0.18F, 0.08F);
                            m.leftArm.setRotation(aim + 0.08F, 0.34F, -0.10F);
                        } else {
                            m.leftArm.setRotation(-1.25F + backRad * 0.55F, 0.12F, -0.45F);
                            m.rightArm.setRotation(-1.25F + backRad * 0.55F, -0.12F, 0.45F);
                        }
                        m.leftLeg.setRotation(-0.48F, 0.0F, -0.14F);
                        m.rightLeg.setRotation(-0.24F, 0.0F, 0.14F);
                    }
                    case AIR -> {
                        float t = Mth.clamp(tAge / 7.0F, 0.0F, 1.0F);
                        float smooth = t * t * (3.0F - 2.0F * t);
                        pitchDeg = Mth.lerp(smooth, 58.0F, 86.0F);
                        pivotY = Mth.lerp(smooth, 0.72F, 0.40F);
                        float backRad = pitchDeg * Mth.DEG_TO_RAD;
                        m.head.setRotation(Mth.lerp(smooth, 0.56F, 0.86F), headYaw * 0.55F, 0.0F);
                        if (armedItem) {
                            float aim = -1.62F + backRad + viewPitch * 0.55F;
                            m.rightArm.setRotation(aim, -0.20F, 0.08F);
                            m.leftArm.setRotation(aim + 0.08F, 0.36F, -0.10F);
                        } else {
                            m.leftArm.setRotation(-0.75F, 0.08F, -0.58F);
                            m.rightArm.setRotation(-0.75F, -0.08F, 0.58F);
                        }
                        float kick = Mth.sin(t * Mth.PI) * 0.18F;
                        m.leftLeg.setRotation(-0.36F + kick, 0.0F, -0.18F);
                        m.rightLeg.setRotation(-0.20F - kick, 0.0F, 0.18F);
                    }
                    case SLIDE -> {
                        float t = Mth.clamp(tAge / 5.0F, 0.0F, 1.0F);
                        pitchDeg = 88.0F + 3.5F * Mth.sin(t * Mth.PI);
                        pivotY = 0.21F;
                        float backRad = pitchDeg * Mth.DEG_TO_RAD;
                        m.head.setRotation(0.92F, headYaw * 0.65F, 0.0F);
                        if (armedItem) {
                            float aim = -1.72F + backRad + viewPitch * 0.60F;
                            m.rightArm.setRotation(aim, -0.22F, 0.06F);
                            m.leftArm.setRotation(aim + 0.08F, 0.38F, -0.08F);
                        } else {
                            m.leftArm.setRotation(-0.48F, 0.0F, -0.46F);
                            m.rightArm.setRotation(-0.48F, 0.0F, 0.46F);
                        }
                        m.leftLeg.setRotation(-0.26F * (1.0F - 0.35F * t), 0.0F, -0.18F);
                        m.rightLeg.setRotation(-0.18F * (1.0F - 0.35F * t), 0.0F, 0.18F);
                    }
                    default -> { // PRONE supine on back, facing forward toward aim
                        pitchDeg = 88.0F;
                        pivotY = 0.19F;
                        float backRad = pitchDeg * Mth.DEG_TO_RAD;
                        float scoot = 0.24F * p.walkAnimation.speed(partial)
                                * Mth.cos(p.walkAnimation.position(partial) * 0.6662F);
                        m.head.setRotation(Mth.clamp(0.88F + viewPitch * 0.55F, 0.35F, 1.25F),
                                Mth.clamp(headYaw, -0.95F, 0.95F), 0.0F);
                        if (armedItem) {
                            float aimPitch = Mth.clamp(-1.75F + backRad + viewPitch * 0.70F, -1.15F, 0.45F);
                            m.rightArm.setRotation(aimPitch, Mth.clamp(headYaw * 0.75F - 0.18F, -0.85F, 0.65F), 0.06F);
                            m.leftArm.setRotation(aimPitch + 0.08F, Mth.clamp(headYaw * 0.75F + 0.38F, -0.55F, 0.95F), -0.08F);
                        } else {
                            m.leftArm.setRotation(-0.34F, 0.0F, -0.34F);
                            m.rightArm.setRotation(-0.34F, 0.0F, 0.34F);
                        }
                        m.leftLeg.setRotation(-0.18F + scoot, 0.0F, -0.16F);
                        m.rightLeg.setRotation(-0.12F - scoot, 0.0F, 0.16F);
                    }
                }
            } else {
                // LEFT (side = +1: head leads toward player's left via +Z roll)
                // RIGHT (side = -1: head leads toward player's right via -Z roll)
                float side = anim.style == DiveStyle.LEFT ? 1.0F : -1.0F;
                switch (anim.phase) {
                    case LAUNCH -> {
                        float t = Mth.clamp(tAge / 2.0F, 0.0F, 1.0F);
                        rollDeg = side * Mth.lerp(t, 22.0F, 68.0F);
                        pitchDeg = Mth.lerp(t, -10.0F, -22.0F);
                        yawTwistDeg = -side * Mth.lerp(t, 6.0F, 16.0F);
                        pivotY = Mth.lerp(t, 0.85F, 0.68F);
                        float pitchRad = pitchDeg * Mth.DEG_TO_RAD;
                        m.head.setRotation(Mth.lerp(t, -0.12F, -0.30F) + viewPitch * 0.35F,
                                Mth.clamp(headYaw * 0.55F, -0.65F, 0.65F), -side * Mth.lerp(t, 0.12F, 0.32F));
                        if (armedItem) {
                            float aim = -1.55F + pitchRad + viewPitch * 0.45F;
                            m.rightArm.setRotation(aim, -0.18F, 0.10F);
                            m.leftArm.setRotation(aim + 0.06F, 0.36F, -0.10F);
                        } else {
                            if (side > 0.0F) {
                                m.leftArm.setRotation(-2.35F, 0.10F, -0.28F);
                                m.rightArm.setRotation(-1.05F, -0.14F, 0.45F);
                            } else {
                                m.rightArm.setRotation(-2.35F, -0.10F, 0.28F);
                                m.leftArm.setRotation(-1.05F, 0.14F, -0.45F);
                            }
                        }
                        if (side > 0.0F) {
                            m.leftLeg.setRotation(-0.42F, 0.0F, -0.22F);
                            m.rightLeg.setRotation(0.28F, 0.0F, 0.26F);
                        } else {
                            m.rightLeg.setRotation(-0.42F, 0.0F, 0.22F);
                            m.leftLeg.setRotation(0.28F, 0.0F, -0.26F);
                        }
                    }
                    case AIR -> {
                        float t = Mth.clamp(tAge / 7.0F, 0.0F, 1.0F);
                        float smooth = t * t * (3.0F - 2.0F * t);
                        rollDeg = side * Mth.lerp(smooth, 68.0F, 86.0F);
                        pitchDeg = Mth.lerp(smooth, -22.0F, -30.0F);
                        yawTwistDeg = -side * Mth.lerp(smooth, 16.0F, 12.0F);
                        pivotY = Mth.lerp(smooth, 0.68F, 0.36F);
                        float pitchRad = pitchDeg * Mth.DEG_TO_RAD;
                        m.head.setRotation(-0.34F + viewPitch * 0.45F,
                                Mth.clamp(headYaw * 0.60F, -0.75F, 0.75F), -side * 0.36F);
                        if (armedItem) {
                            // Keep weapon aimed cleanly forward while flying laterally through the air.
                            float aim = -1.58F + pitchRad + viewPitch * 0.55F;
                            m.rightArm.setRotation(aim, Mth.clamp(headYaw * 0.55F - 0.20F, -0.75F, 0.55F), 0.10F);
                            m.leftArm.setRotation(aim + 0.06F, Mth.clamp(headYaw * 0.55F + 0.38F, -0.45F, 0.85F), -0.10F);
                        } else {
                            if (side > 0.0F) {
                                m.leftArm.setRotation(-2.72F, 0.08F, -0.22F);
                                m.rightArm.setRotation(-0.82F, -0.12F, 0.54F);
                            } else {
                                m.rightArm.setRotation(-2.72F, -0.08F, 0.22F);
                                m.leftArm.setRotation(-0.82F, 0.12F, -0.54F);
                            }
                        }
                        float kick = Mth.sin(t * Mth.PI) * 0.18F;
                        if (side > 0.0F) {
                            m.leftLeg.setRotation(-0.32F + kick, 0.0F, -0.24F);
                            m.rightLeg.setRotation(0.24F - kick, 0.0F, 0.28F);
                        } else {
                            m.rightLeg.setRotation(-0.32F + kick, 0.0F, 0.24F);
                            m.leftLeg.setRotation(0.24F - kick, 0.0F, -0.28F);
                        }
                    }
                    case SLIDE -> {
                        float t = Mth.clamp(tAge / 5.0F, 0.0F, 1.0F);
                        float smooth = t * t * (3.0F - 2.0F * t);
                        // Cushion on side/hip, then smoothly roll onto belly-down tactical prone.
                        rollDeg = side * Mth.lerp(smooth, 84.0F, 16.0F);
                        pitchDeg = Mth.lerp(smooth, -30.0F, -82.0F);
                        yawTwistDeg = -side * Mth.lerp(smooth, 12.0F, 0.0F);
                        pivotY = 0.21F + 0.04F * Mth.sin(t * Mth.PI);
                        float pitchRad = pitchDeg * Mth.DEG_TO_RAD;
                        m.head.setRotation(Mth.lerp(smooth, -0.38F, -0.92F) + viewPitch * 0.45F,
                                Mth.clamp(headYaw * 0.65F, -0.80F, 0.80F), -side * 0.30F * (1.0F - smooth));
                        if (armedItem) {
                            float aim = -1.58F + pitchRad + viewPitch * 0.55F;
                            m.rightArm.setRotation(aim, -0.20F, 0.08F);
                            m.leftArm.setRotation(aim + 0.06F, 0.36F, -0.08F);
                        } else {
                            float reach = Mth.lerp(smooth, -1.95F, -2.55F);
                            m.leftArm.setRotation(reach, 0.12F, -0.26F);
                            m.rightArm.setRotation(reach, -0.12F, 0.26F);
                        }
                        m.leftLeg.setRotation(0.14F * (1.0F - 0.4F * smooth), 0.0F, -0.16F);
                        m.rightLeg.setRotation(-0.12F * (1.0F - 0.4F * smooth), 0.0F, 0.16F);
                    }
                    default -> { // PRONE belly-down after lateral dive, aiming weapon forward
                        float settle = Mth.clamp(tAge / 4.0F, 0.0F, 1.0F);
                        rollDeg = side * Mth.lerp(settle, 16.0F, 0.0F);
                        pitchDeg = -86.0F;
                        pivotY = 0.21F;
                        float pitchRad = pitchDeg * Mth.DEG_TO_RAD;
                        float crawl = 0.22F * p.walkAnimation.speed(partial)
                                * Mth.cos(p.walkAnimation.position(partial) * 0.6662F);
                        m.head.setRotation(Mth.clamp(-0.92F + viewPitch * 0.55F, -1.35F, -0.35F),
                                Mth.clamp(headYaw, -0.90F, 0.90F), 0.0F);
                        if (armedItem) {
                            float aimPitch = Mth.clamp(-1.57F + pitchRad + viewPitch * 0.65F, -3.35F, -2.25F);
                            m.rightArm.setRotation(aimPitch, Mth.clamp(headYaw * 0.70F - 0.18F, -0.80F, 0.60F), 0.08F);
                            m.leftArm.setRotation(aimPitch + 0.06F, Mth.clamp(headYaw * 0.70F + 0.38F, -0.50F, 0.90F), -0.08F);
                        } else {
                            m.leftArm.setRotation(-2.55F + crawl * 0.7F, 0.10F, -0.24F);
                            m.rightArm.setRotation(-2.55F - crawl * 0.7F, -0.10F, 0.24F);
                        }
                        m.leftLeg.setRotation(0.08F + crawl, 0.0F, -0.14F);
                        m.rightLeg.setRotation(0.08F - crawl, 0.0F, 0.14F);
                    }
                }
            }

            Vec3 pos = p.getPosition(partial);
            float scale = p.getScale();
            int light = mc.getEntityRenderDispatcher().getPackedLightCoords(p, partial);
            int blood = FieldBodyClient.bloodLevel(p.getUUID());

            poses.pushPose();
            try {
                poses.translate(pos.x - eye.x, pos.y - eye.y, pos.z - eye.z);
                poses.mulPose(Axis.YP.rotationDegrees(180.0F - bodyYaw + yawTwistDeg));
                poses.translate(0.0F, pivotY * scale, 0.0F);
                poses.mulPose(Axis.XP.rotationDegrees(pitchDeg));
                if (rollDeg != 0.0F) {
                    poses.mulPose(Axis.ZP.rotationDegrees(rollDeg));
                }
                poses.translate(0.0F, -0.85F * scale, 0.0F);
                float s = scale * SuitActor.PLAYER_SCALE;
                poses.scale(-s, -s, s);
                poses.translate(0.0D, -1.501D, 0.0D);

                ArmorStandModel.drawPosed(poses, buffers, light, suit.helmet(), suit.armor(), m);
                if (blood > 0) {
                    ArmorStandModel.drawPosedBlood(poses, buffers, light, suit.helmet(), suit.armor(), m, 0.0F, blood);
                    bloodFlushMask |= 1 << Math.clamp(blood - 1, 0, 2);
                }

                // Render held weapon in right hand across all SuitActor dive & rise phases.
                if (armedItem) {
                    poses.pushPose();
                    try {
                        m.rightArm.translateAndRotate(poses);
                        poses.mulPose(Axis.XP.rotationDegrees(-90.0F));
                        poses.mulPose(Axis.YP.rotationDegrees(180.0F));
                        poses.translate(-1.0F / 16.0F, 0.125F, -0.625F);
                        mc.getEntityRenderDispatcher().getItemInHandRenderer().renderItem(
                                p, mainItem, ItemDisplayContext.THIRD_PERSON_RIGHT_HAND, false, poses, buffers, light);
                    } finally {
                        poses.popPose();
                    }
                }
            } finally {
                poses.popPose();
            }
        }

        for (int i = 0; i < 3; i++) {
            if ((bloodFlushMask & (1 << i)) != 0) {
                RenderType rt = ArmorStandModel.bloodRenderType(i + 1);
                if (rt != null) buffers.endBatch(rt);
            }
        }
    }

    private static void resetBind(PlayerModel<?> m) {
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

    public static void pose(LivingEntity player, PlayerModel<?> model) {
        var s = MedicClient.state(player.getUUID());
        if (s == null || s.dive() == Phase.UP || !player.isAlive() || player.isPassenger()) return;
        if (s.dive() == Phase.PRONE) return; // retain crawling and weapon aim
        DiveAnim anim = DIVES.get(player.getUUID());
        if (anim != null && anim.style == DiveStyle.BACKWARD) {
            model.leftArm.xRot = model.rightArm.xRot = -1.25f;
            model.leftArm.zRot = -0.35f;
            model.rightArm.zRot = 0.35f;
            model.leftLeg.xRot = -0.32f;
            model.rightLeg.xRot = -0.18f;
        } else if (anim != null && (anim.style == DiveStyle.LEFT || anim.style == DiveStyle.RIGHT)) {
            float sign = anim.style == DiveStyle.LEFT ? 1.0f : -1.0f;
            model.leftArm.xRot = sign > 0 ? -2.45f : -1.05f;
            model.rightArm.xRot = sign > 0 ? -1.05f : -2.45f;
            model.leftArm.zRot = -0.30f;
            model.rightArm.zRot = 0.30f;
            model.leftLeg.xRot = -0.28f * sign;
            model.rightLeg.xRot = 0.28f * sign;
        } else {
            float reach = switch (s.dive()) {
                case LAUNCH, AIR -> -2.9f;
                case SLIDE -> -2.1f;
                default -> -1.15f;
            };
            model.leftArm.xRot = model.rightArm.xRot = reach;
            model.leftArm.zRot = -.22f;
            model.rightArm.zRot = .22f;
            model.leftLeg.xRot = .13f;
            model.rightLeg.xRot = -.12f;
        }
        model.leftPants.copyFrom(model.leftLeg);
        model.rightPants.copyFrom(model.rightLeg);
        model.leftSleeve.copyFrom(model.leftArm);
        model.rightSleeve.copyFrom(model.rightArm);
    }
}
