package com.myhd2.hd2mission.client.launch;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.armory.Outfit;
import com.myhd2.hd2mission.client.armory.ArmoryClient;
import com.myhd2.hd2mission.client.armory.SuitActor;
import com.myhd2.hd2mission.client.cape.CapeRenderer;
import com.myhd2.hd2mission.launch.Bays;
import com.myhd2.hd2mission.launch.DeckShot;
import com.myhd2.hd2mission.network.LaunchPayload.DeckSync;
import net.minecraft.Util;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.core.component.DataComponents;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import org.joml.Matrix4f;
import org.joml.Quaternionf;

import java.util.UUID;

import static com.myhd2.hd2mission.client.launch.BoardMotion.smooth;

/**
 * Multi-bay Destroyer boarding & bridge launch scene.
 * Supports up to 4 simultaneous bay animations (local pilot + remote teammates visible on deck),
 * animating every occupied pod's foot rails, closing hatch lid, hydraulic recoil, and shaft plunge.
 */
@EventBusSubscriber(modid = HD2Mission.MOD_ID, value = Dist.CLIENT)
public final class BoardingScene {
    public static boolean portrait;
    private static boolean passenger;
    private static BoardingScene current;
    private static final BayActor[] REMOTE_BAYS = new BayActor[4];
    private static int deckLevelHash;
    private static final Matrix4f DISPLAY_MAT = new Matrix4f();
    private static final Quaternionf DISPLAY_QUAT = new Quaternionf();

    public record Shot(Vec3 eye, float yaw, float pitch) {}

    private static final class BayActor {
        final int bay;
        final UUID playerId;
        final Vec3 center, front, side;
        final double startX, startY, startZ, unit;
        final float facing, initial, scale;
        long startMs;
        Outfit outfit;
        SuitActor suit;
        final CapeRenderer.Boarding cape = new CapeRenderer.Boarding();
        int nextClothTick;
        BoardMotion motion;
        double seconds;

        BayActor(int bay, UUID playerId, long startMs, Outfit outfit, Player entity) {
            this.bay = bay;
            this.playerId = playerId;
            this.startMs = startMs;
            this.outfit = outfit == null ? Outfit.DEFAULT : outfit;
            this.center = Bays.center(bay);
            this.front = Bays.front(bay);
            this.side = new Vec3(front.z, 0, -front.x);
            this.facing = (float) Math.toDegrees(Math.atan2(-front.x, front.z));
            if (entity != null) {
                Vec3 offset = entity.position().subtract(center);
                this.startX = offset.dot(side);
                this.startY = offset.y;
                this.startZ = Math.max(1.8, offset.dot(front));
                this.initial = entity.yBodyRot;
                this.scale = entity.getScale();
            } else {
                this.startX = 0.0;
                this.startY = 74.0 - center.y;
                this.startZ = 2.45;
                this.initial = facing + 180f;
                this.scale = 1.0f;
            }
            this.unit = this.scale * SuitActor.PLAYER_SCALE / 16.0;
            this.motion = BoardMotion.at(0, startX, startY, startZ, unit);
        }

        void update(long nowMs) {
            seconds = Math.clamp((nowMs - startMs) * .001, 0, 5);
            motion = BoardMotion.at(seconds, startX, startY, startZ, unit);
        }

        Vec3 local(double x, double y, double z) {
            return center.add(side.scale(x)).add(front.scale(z)).add(0, y, 0);
        }

        float heading(BoardMotion m, double time) {
            float approach = Mth.rotLerp((float) smooth(time, 0, .38), initial, facing + 180);
            return approach - (float) m.turn() * 180;
        }

        void drawCape(PoseStack poses, Vec3 offset, float yaw, int light, String material) {
            double tick = seconds * 20;
            int whole = (int) tick;
            while (nextClothTick <= whole + 1) {
                double time = nextClothTick++ * .05;
                var sample = BoardMotion.at(time, startX, startY, startZ, unit);
                var feet = local(sample.x(), sample.y(), sample.z());
                cape.step(feet.x, feet.y, feet.z, heading(sample, time), scale * SuitActor.PLAYER_SCALE);
            }
            cape.render(poses, offset, yaw, scale * SuitActor.PLAYER_SCALE, (float) (tick - whole), light, material);
        }
    }

    private final int bay;
    private final long start;
    private final int level;
    private final Vec3 center, front, side;
    private final double startX, startY, startZ, unit;
    private final float facing, initial;
    private SuitActor suit;
    private final CapeRenderer.Boarding cape = new CapeRenderer.Boarding();
    private int nextClothTick;
    private BoardMotion motion;
    private DeckShot bridge;
    private double seconds;

    private BoardingScene(int bay, Minecraft mc) {
        this.bay = bay;
        start = Util.getMillis();
        level = System.identityHashCode(mc.level);
        center = Bays.center(bay);
        front = Bays.front(bay);
        side = new Vec3(front.z, 0, -front.x);
        Vec3 offset = mc.player.position().subtract(center);
        startX = offset.dot(side);
        startY = offset.y;
        startZ = offset.dot(front);
        facing = (float) Math.toDegrees(Math.atan2(-front.x, front.z));
        initial = mc.player.yBodyRot;
        unit = mc.player.getScale() * SuitActor.PLAYER_SCALE / 16.0;
        motion = BoardMotion.at(0, startX, startY, startZ, unit);
    }

    public static void begin(int bay) {
        Minecraft mc = Minecraft.getInstance();
        end();
        if (bay >= 0 && bay < 4 && mc.player != null && mc.level != null)
            current = new BoardingScene(bay, mc);
    }

    public static void end() {
        current = null;
        passenger = portrait = false;
    }

    public static void clearDeck() {
        for (int i = 0; i < 4; i++) REMOTE_BAYS[i] = null;
        deckLevelHash = 0;
    }

    public static boolean isBayOccupied(int bay) {
        if (bay < 0 || bay >= 4) return false;
        if (current != null && current.bay == bay) return true;
        return REMOTE_BAYS[bay] != null;
    }

    /** Updates all 4 Destroyer bays from server DeckSync so teammates walking on deck see every boarding! */
    public static void syncDeck(DeckSync sync) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || !mc.level.dimension().location().getPath().startsWith("hd2deck_r31_")) {
            clearDeck();
            return;
        }
        deckLevelHash = System.identityHashCode(mc.level);
        long now = Util.getMillis();
        boolean[] present = new boolean[4];
        for (var slot : sync.bays()) {
            int b = slot.bay();
            if (b < 0 || b >= 4) continue;
            present[b] = true;
            BayActor existing = REMOTE_BAYS[b];
            long derivedStart = now - Math.min(slot.elapsedMs(), 60_000L);
            if (existing == null || !existing.playerId.equals(slot.playerId())) {
                Player entity = mc.level.getPlayerByUUID(slot.playerId());
                REMOTE_BAYS[b] = new BayActor(b, slot.playerId(), derivedStart, slot.outfit(), entity);
            } else {
                if (slot.outfit() != null) existing.outfit = slot.outfit();
                // Keep clock smooth; correct only if drifted > 800ms.
                if (Math.abs(existing.startMs - derivedStart) > 800L) existing.startMs = derivedStart;
            }
        }
        for (int b = 0; b < 4; b++) {
            if (!present[b]) REMOTE_BAYS[b] = null;
        }
    }

    private static boolean onDeck(Minecraft mc) {
        return !portrait && mc.level != null && mc.player != null
                && mc.level.dimension().location().getPath().startsWith("hd2deck_r31_");
    }

    private static boolean active() {
        if (current == null || portrait) return false;
        Minecraft mc = Minecraft.getInstance();
        return mc.level != null && current.level == System.identityHashCode(mc.level)
                && mc.player != null && mc.player.isAlive() && mc.player == mc.getCameraEntity()
                && mc.level.dimension().location().getPath().startsWith("hd2deck_r31_");
    }

    public static boolean suppresses(Entity actor) {
        if (actor == null) return false;
        Minecraft mc = Minecraft.getInstance();
        if (active() && actor == mc.player) return true;
        if (onDeck(mc) && deckLevelHash == System.identityHashCode(mc.level)) {
            UUID id = actor.getUUID();
            for (BayActor remote : REMOTE_BAYS) {
                if (remote != null && remote.playerId.equals(id)) return true;
            }
        }
        return false;
    }

    private Vec3 local(double x, double y, double z) {
        return center.add(side.scale(x)).add(front.scale(z)).add(0, y, 0);
    }

    public static Shot camera(Camera camera, Entity actor) {
        if (!active() || actor != Minecraft.getInstance().player
                || camera != Minecraft.getInstance().gameRenderer.getMainCamera()) return null;
        return current.frame();
    }

    private Shot frame() {
        seconds = Math.clamp((Util.getMillis() - start) * .001, 0, 5);
        motion = BoardMotion.at(seconds, startX, startY, startZ, unit);
        if (seconds >= 5) {
            var window = Minecraft.getInstance().getWindow();
            bridge = DeckShot.at(LaunchClient.deckTime(), (double) window.getWidth() / Math.max(1, window.getHeight()),
                    LoadoutScreen.reserve(window.getGuiScaledWidth()));
            double zoom = LaunchClient.zoom();
            if (zoom > 0) {
                double aspect = (double) window.getWidth() / Math.max(1, window.getHeight());
                double fov = Math.toDegrees(2 * Math.atan(.637 / Math.min(1, Math.max(.45, aspect))));
                bridge = new DeckShot(Mth.lerp(zoom, bridge.z(), 27.16), Mth.lerp(zoom, bridge.y(), 79.85),
                        Mth.lerp(zoom, bridge.pitch(), 82.8), bridge.shift() * (1 - zoom),
                        Mth.lerp(zoom, bridge.verticalFov(), fov));
            }
            return new Shot(new Vec3(42.5, bridge.y(), bridge.z()), 180, (float) bridge.pitch());
        }
        double land = smooth(seconds, .12, 1.19);
        double inspect = smooth(seconds, 1.32, 2.36);
        double crane = smooth(seconds, 3.12, 4.48);
        double sideSign = front.x > 0 ? 1 : -1;
        Vec3 target = local(.41 * motion.x(), Math.max(1.47, motion.y() + 1.21 + .06 * inspect),
                motion.z() * .86);
        Vec3 eye = target.add(side.scale(sideSign * (3.4 - 1.31 * land - .91 * crane)))
                .add(front.scale(3.55 + .12 * land - .45 * crane))
                .add(0, 1.61 + .81 * land + .51 * inspect + 1.66 * crane, 0);
        Vec3 dir = target.subtract(eye);
        return new Shot(eye, (float) Math.toDegrees(Math.atan2(-dir.x, dir.z)),
                (float) -Math.toDegrees(Math.atan2(dir.y, dir.horizontalDistance())));
    }

    public static float projectionShift() {
        return active() && current.bridge != null ? (float) current.bridge.shift() : 0;
    }

    @SubscribeEvent
    public static void cameraFov(ViewportEvent.ComputeFov event) {
        if (active() && event.usedConfiguredFov()) {
            if (current.bridge != null) {
                event.setFOV(current.bridge.verticalFov());
                return;
            }
            var window = Minecraft.getInstance().getWindow();
            double aspect = (double) window.getWidth() / Math.max(1, window.getHeight());
            double fov = 55 - 10 * smooth(current.seconds, .53, 1.61) + 6 * smooth(current.seconds, 3.05, 4.5);
            event.setFOV(Math.max(fov, Math.min(89, 48 / Math.max(aspect, .5))));
        }
    }

    private float heading(BoardMotion m, double time) {
        float approach = Mth.rotLerp((float) smooth(time, 0, .38), initial, facing + 180);
        return approach - (float) m.turn() * 180;
    }

    private void drawCape(PoseStack poses, Vec3 offset, float yaw, float scale, int light, String material) {
        double tick = seconds * 20;
        int whole = (int) tick;
        while (nextClothTick <= whole + 1) {
            double time = nextClothTick++ * .05;
            var sample = BoardMotion.at(time, startX, startY, startZ, unit);
            var feet = local(sample.x(), sample.y(), sample.z());
            cape.step(feet.x, feet.y, feet.z, heading(sample, time), scale);
        }
        cape.render(poses, offset, yaw, scale, (float) (tick - whole), light, material);
    }

    @SubscribeEvent
    public static void actor(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        Minecraft mc = Minecraft.getInstance();
        if (!onDeck(mc)) return;

        Vec3 camPos = event.getCamera().getPosition();
        PoseStack pose = event.getPoseStack();
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(true);
        var dispatcher = mc.getEntityRenderDispatcher();
        long nowMs = Util.getMillis();

        // 1. Render local pilot if actively boarding
        UUID localId = mc.player.getUUID();
        if (active()) {
            BoardingScene scene = current;
            BoardMotion m = scene.motion;
            if (m.lid() < 1) {
                var player = mc.player;
                Vec3 offset = scene.local(m.x(), m.y(), m.z()).subtract(camPos);
                float yaw = scene.heading(m, scene.seconds);
                var outfit = ArmoryClient.self();
                if (outfit != null) {
                    if (scene.suit == null) scene.suit = new SuitActor();
                    applyMotion(scene.suit.model, m, scene.seconds, scene.unit);
                    scene.suit.draw(pose, offset, yaw, partial);
                    if (!player.isInvisibleTo(player)) {
                        scene.drawCape(pose, offset, yaw, player.getScale() * SuitActor.PLAYER_SCALE,
                                dispatcher.getPackedLightCoords(player, partial), outfit.cape());
                    }
                } else {
                    float body = Mth.rotLerp(partial, player.yBodyRotO, player.yBodyRot);
                    pose.pushPose();
                    try {
                        pose.translate(offset.x, offset.y, offset.z);
                        pose.mulPose(Axis.YP.rotationDegrees(body - yaw));
                        passenger = true;
                        dispatcher.getRenderer(player).render(player, yaw, partial, pose,
                                mc.renderBuffers().bufferSource(), dispatcher.getPackedLightCoords(player, partial));
                    } finally {
                        passenger = false;
                        pose.popPose();
                    }
                }
            }
        }

        // 2. Render all remote teammates boarding their bays (visible to everyone on the Destroyer!)
        if (deckLevelHash != System.identityHashCode(mc.level)) return;
        for (BayActor remote : REMOTE_BAYS) {
            if (remote == null) continue;
            if (active() && remote.playerId.equals(localId)) continue;
            remote.update(nowMs);
            BoardMotion m = remote.motion;
            if (m.lid() >= 1) continue;
            Vec3 offset = remote.local(m.x(), m.y(), m.z()).subtract(camPos);
            float yaw = remote.heading(m, remote.seconds);
            if (remote.suit == null) remote.suit = new SuitActor();
            applyMotion(remote.suit.model, m, remote.seconds, remote.unit);
            Player entity = mc.level.getPlayerByUUID(remote.playerId);
            int light = entity != null ? dispatcher.getPackedLightCoords(entity, partial) : LightTexture.FULL_BRIGHT;
            remote.suit.drawFor(pose, offset, yaw, remote.scale, light, remote.outfit, 0);
            remote.drawCape(pose, offset, yaw, light, remote.outfit.cape());
        }
    }

    public static void pose(Entity actor, PlayerModel<?> model) {
        if (!passenger || !active() || actor != Minecraft.getInstance().player) return;
        applyMotion(model, current.motion, current.seconds, current.unit);
    }

    static void applyMotion(PlayerModel<?> model, BoardMotion m, double seconds, double unit) {
        double turn = Math.sin(m.turn() * Math.PI);
        model.head.xRot = (float) (.92 * m.glance() + .095 * m.balance());
        model.head.yRot = (float) (-.53 * turn + .13 * m.glance()
                * Math.cos(Math.PI * smooth(seconds, 2.19, 2.56)));
        model.hat.copyFrom(model.head);
        model.leftArm.xRot = (float) (m.swing() - .21 * m.balance());
        model.rightArm.xRot = (float) (-m.swing() - .21 * m.balance());
        model.leftArm.yRot = model.rightArm.yRot = 0;
        model.leftArm.zRot = (float) (-.055 - .45 * m.balance());
        model.rightArm.zRot = -model.leftArm.zRot;
        model.leftSleeve.copyFrom(model.leftArm);
        model.rightSleeve.copyFrom(model.rightArm);
        leg(model.leftLeg, m.left(), unit);
        leg(model.rightLeg, m.right(), unit);
        model.leftPants.copyFrom(model.leftLeg);
        model.rightPants.copyFrom(model.rightLeg);
    }

    private static void leg(ModelPart part, BoardMotion.Leg leg, double unit) {
        part.setRotation((float) leg.pitch(), 0, (float) leg.roll());
        part.y = 12 - (float) (leg.lift() / unit);
        part.z = 0;
    }

    private static int bayForDisplay(Display.ItemDisplay entity) {
        for (int b = 0; b < 4; b++) {
            if (entity.position().distanceToSqr(Bays.center(b)) <= .0001) return b;
        }
        return -1;
    }

    /** Animates foot rails, closing hatch lid, hydraulic recoil, and shaft plunge for ALL occupied bays (0..3). */
    public static boolean display(Display.ItemDisplay entity, Display.ItemDisplay.ItemRenderState state,
                                  PoseStack pose, MultiBufferSource buffers, int light, float progress) {
        var item = state.itemStack();
        var custom = item.get(DataComponents.CUSTOM_MODEL_DATA);
        if (custom == null || !item.is(Items.PAPER) || entity.renderState() == null) return false;
        if (custom.value() == 32195 || custom.value() == 32216) {
            return DeckHatch.drawReserve(entity, item, pose, buffers, light, custom.value());
        }
        int i = custom.value() - 32100;
        if (i < 0 || i >= 38) return false;

        int bay = bayForDisplay(entity);
        if (bay < 0) return false;

        // Resolve this bay's drop & lid animation state (local scene, remote BayActor, or launching bay mask).
        double dropVal = 0.0;
        double lidVal = 0.0;
        double ejectSeconds = LaunchClient.deckTime();
        boolean launchingThisBay = ejectSeconds >= 0 && ((LaunchClient.activeBaysMask() & (1 << bay)) != 0);

        if (active() && current.bay == bay) {
            dropVal = current.motion.drop();
            lidVal = current.motion.lid();
        } else if (deckLevelHash == System.identityHashCode(entity.level()) && REMOTE_BAYS[bay] != null) {
            REMOTE_BAYS[bay].update(Util.getMillis());
            dropVal = REMOTE_BAYS[bay].motion.drop();
            lidVal = REMOTE_BAYS[bay].motion.lid();
        } else if (launchingThisBay) {
            // Bay is occupied & launching during bridge shot even if remote actor already finished boarding.
            dropVal = BoardMotion.at(5.0, 0, 0, 2.45, SuitActor.PLAYER_SCALE / 16.0).drop();
            lidVal = 1.0;
        }

        boolean moving = dropVal > 0 || launchingThisBay;
        if (!moving) {
            return i == 26 && DeckHatch.atMount(entity) && DeckHatch.draw(entity, item, pose, buffers, light);
        }

        Vec3 frontVec = Bays.front(bay);
        Vec3 sideVec = new Vec3(frontVec.z, 0, -frontVec.x);
        var tx = entity.renderState().transformation().get(progress).getMatrix();
        if (launchingThisBay && ejectSeconds >= 1.30) {
            Vec3 jolt = BayEjection.jolt(ejectSeconds);
            Vec3 shift = sideVec.scale(jolt.x).add(frontVec.scale(jolt.z)).add(0, jolt.y, 0);
            pose.mulPose(DISPLAY_MAT.set(tx).invert()
                    .translate((float) shift.x, (float) shift.y, (float) shift.z).mul(tx));
        }
        if (i >= 12 && i < 26) return false;
        if (i >= 26) {
            if (lidVal > 0) {
                Vec3 pivot = frontVec.scale(-34.0 / 16).add(0, 22.0 / 16, 0);
                var q = DISPLAY_QUAT.rotationAxis((float) Math.toRadians(145 * lidVal),
                        (float) sideVec.x, 0, (float) sideVec.z);
                pose.mulPose(DISPLAY_MAT.set(tx).invert().rotateAround(q,
                        (float) pivot.x, (float) pivot.y, (float) pivot.z).mul(tx));
            }
            return i == 26 && DeckHatch.draw(entity, item, pose, buffers, light);
        }
        var model = Minecraft.getInstance().getItemRenderer().getModel(item, entity.level(), null, entity.getId());
        var quads = model.getQuads(null, null, RandomSource.create(42));
        int fixed = i == 0 ? 202 : i % 3 == 0 ? 8 : 4;
        if (quads.size() != fixed + (i == 0 ? 74 : 10)) return false;
        var sink = buffers.getBuffer(RenderType.entityCutoutNoCull(TextureAtlas.LOCATION_BLOCKS));
        pose.pushPose();
        try {
            pose.mulPose(Axis.YP.rotation((float) Math.PI));
            pose.translate(-.5, -.5, -.5);
            for (int j = 0; j < quads.size(); j++) {
                if (j == fixed) {
                    double release = launchingThisBay ? BoardMotion.smooth(ejectSeconds, 2.04, 2.46) : 0.0;
                    pose.translate(0, -(dropVal + 9 * release * release) / tx.m11(), 0);
                }
                sink.putBulkData(pose.last(), quads.get(j), 1, 1, 1, 1, light, OverlayTexture.NO_OVERLAY);
            }
        } finally {
            pose.popPose();
        }
        return true;
    }
}
