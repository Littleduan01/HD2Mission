package com.myhd2.hd2mission.client.armory;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.client.launch.BoardingScene;
import com.myhd2.hd2mission.client.starmap.StarCamera;
import com.myhd2.hd2weapons.data.LoadoutItems;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;

import java.util.HashMap;
import java.util.Map;

/**
 * R3.1 paper display 32175. The rack occupies the YZ plane and faces east.
 * All items below are transient render inputs. Never spawn an entity, put a
 * stack in an inventory or change the player's selected slot on the deck.
 */
@EventBusSubscriber(modid = HD2Mission.MOD_ID, value = Dist.CLIENT)
public final class ArmoryDisplays {
    private static final AABB RACK = new AABB(35,75,55,37,79,64);
    private static final int RACK_LIGHT = LightTexture.pack(14, 13);
    private static final Map<String, ItemStack> ITEMS = new HashMap<>();
    private static int levelId;

    private record Mount(String id, float z, float height, float scale) {}
    // Two support rails on each panel, at Y=76.3125 and Y=77.8125.
    private static final Mount[] MOUNTS = {
            new Mount("tacz:ak47", 62.25f, 77.8125f, .69f),
            new Mount("tacz:p90", 62.25f, 76.3125f, 1.01f),
            new Mount("tacz:deagle", 56.75f, 77.9475f, 1.42f),
            new Mount("tacz:rhino357", 56.75f, 76.3525f, 1.48f)
    };

    private ArmoryDisplays() {}

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        ITEMS.clear();
    }

    private static ItemStack displayItem(String id) {
        if ("-".equals(id)) return ItemStack.EMPTY;
        var item = ITEMS.get(id);
        if (item != null) return item;
        ResourceLocation key = ResourceLocation.tryParse(id);
        if (key == null) return ItemStack.EMPTY;
        item = LoadoutItems.create(key);
        if (!item.isEmpty()) {
            if (ITEMS.size() >= 128) ITEMS.clear();
            ITEMS.put(id, item);
        }
        return item;
    }

    private static void item(Minecraft mc, PoseStack poses, MultiBufferSource buffers, int light,
                             String id, float angle, float tilt, float scale) {
        var stack = displayItem(id);
        if (stack.isEmpty()) return;
        poses.mulPose(Axis.YP.rotationDegrees(angle));
        poses.mulPose(Axis.ZP.rotationDegrees(tilt));
        poses.scale(scale,scale,scale);
        mc.getItemRenderer().renderStatic(stack, ItemDisplayContext.FIXED, light,
                OverlayTexture.NO_OVERLAY, poses, buffers, mc.level, 0);
    }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || !ArmoryClient.onDeck()) return;
        int next = System.identityHashCode(mc.level);
        if (next != levelId) {
            ITEMS.clear();
            levelId = next;
        }
        var camera = event.getCamera();
        var eye = camera.getPosition();
        var poses = event.getPoseStack();
        var buffers = mc.renderBuffers().bufferSource();
        if (eye.x > 35 && eye.distanceToSqr(35.5, 76.9, 59.5) <= 24*24
                && event.getFrustum().isVisible(RACK)) {
            poses.pushPose();
            try {
                poses.translate(-eye.x,-eye.y,-eye.z);
                rack(mc,poses,buffers);
            } finally {
                poses.popPose();
            }
        }

        // Draw independently from vanilla PlayerRenderer layers because YSM
        // replaces them. Follow the body yaw (not head yaw) and deck scale.
        float t = event.getPartialTick().getGameTimeDeltaPartialTick(true);
        for (var player : mc.level.players()) {
            boolean riding = com.myhd2.hd2mission.client.HomecomingClient.riding(player);
            if ((player == camera.getEntity() && !camera.isDetached())
                    || !player.isAlive() || player.isSpectator() || player.isSleeping()
                    || player.isVisuallySwimming() || player.isFallFlying()
                    || player.isInvisibleTo(mc.player) || BoardingScene.suppresses(player)
                    || player.distanceToSqr(eye) > 24*24
                    || !riding && !event.getFrustum().isVisible(player.getBoundingBox().inflate(.5))) continue;
            var outfit = ArmoryClient.outfit(player.getUUID());
            if (outfit == null || ("-".equals(outfit.primary()) && "-".equals(outfit.secondary()))) continue;
            var pos = riding ? com.myhd2.hd2mission.client.HomecomingClient.riderPosition(t) : player.getPosition(t);
            float scale = player.getScale();
            float sway = player.walkAnimation.speed(t) * Mth.sin(player.walkAnimation.position(t)) * 7;
            int light = mc.getEntityRenderDispatcher().getPackedLightCoords(player,t);
            poses.pushPose();
            try {
                poses.translate(pos.x-eye.x, pos.y-eye.y, pos.z-eye.z);
                float yaw=StarCamera.posed(player)?StarCamera.bodyYaw(t):Mth.rotLerp(t,player.yBodyRotO,player.yBodyRot);
                poses.mulPose(Axis.YP.rotationDegrees(180-yaw));
                poses.scale(scale,scale,scale);
                if (player.isCrouching()) poses.translate(0,-.16,.11);
                poses.pushPose();
                try {
                    poses.translate(-.405,.81,.075);
                    item(mc,poses,buffers,light,outfit.primary(),-90,68+sway,.36f);
                } finally {
                    poses.popPose();
                }
                poses.translate(.39,.715,.025);
                item(mc,poses,buffers,light,outfit.secondary(),90,78-sway,.56f);
            } finally {
                poses.popPose();
            }
        }
    }

    private static void rack(Minecraft mc, PoseStack poses, MultiBufferSource.BufferSource buffers) {
        var outfit = ArmoryClient.outfit(mc.player.getUUID());
        poses.pushPose();
        try {
            poses.translate(35.86,75.24,59.5);
            poses.mulPose(Axis.YP.rotationDegrees(-90));
            poses.scale(1.50f,1.50f,1.50f);
            ArmorStandModel.draw(poses,buffers,RACK_LIGHT,
                    outfit == null ? "basic" : outfit.helmet(), outfit == null ? "basic" : outfit.armor());
        } finally {
            poses.popPose();
        }
        for (Mount mount : MOUNTS) {
            poses.pushPose();
            try {
                poses.translate(35.57,mount.height,mount.z);
                item(mc,poses,buffers,RACK_LIGHT,mount.id,90,0,mount.scale);
            } finally {
                poses.popPose();
            }
        }

        // Projecting shelf attached to the existing backing panel. The top
        // surface touches the soles, with a narrow amber locator on its edge.
        poses.pushPose();
        try {
            poses.translate(35.86,75.24,59.5);
            var matrix = poses.last().pose();
            var vertices = buffers.getBuffer(RenderType.debugQuads());
            shelf(vertices,matrix);
            buffers.endBatch(RenderType.debugQuads());
        } finally {
            poses.popPose();
        }
    }

    private static void shelf(VertexConsumer v, Matrix4f m) {
        int top = 0xff596574, front = 0xff29313e, side = 0xff394450, trim = 0xffffcb51;
        float a=-.65f,b=.57f,w=.98f,h=-.19f;
        v.addVertex(m,a,0,-w).setColor(top);
        v.addVertex(m,a,0,w).setColor(top);
        v.addVertex(m,b,0,w).setColor(top);
        v.addVertex(m,b,0,-w).setColor(top);
        v.addVertex(m,a,h,-w).setColor(front);
        v.addVertex(m,b,h,-w).setColor(front);
        v.addVertex(m,b,h,w).setColor(front);
        v.addVertex(m,a,h,w).setColor(front);
        for (int sign=-1; sign<=1; sign+=2) {
            float x1=sign==1 ? a : b, x2=sign==1 ? b : a;
            v.addVertex(m,x1,h,w*sign).setColor(side);
            v.addVertex(m,x2,h,w*sign).setColor(side);
            v.addVertex(m,x2,0,w*sign).setColor(side);
            v.addVertex(m,x1,0,w*sign).setColor(side);
        }
        edge(v,m,b,h,0,w,front);
        edge(v,m,b+.002f,-.117f,-.075f,.68f,trim);
    }

    private static void edge(VertexConsumer v, Matrix4f m, float x, float low, float high, float w, int color) {
        v.addVertex(m,x,low,-w).setColor(color);
        v.addVertex(m,x,high,-w).setColor(color);
        v.addVertex(m,x,high,w).setColor(color);
        v.addVertex(m,x,low,w).setColor(color);
    }
}
