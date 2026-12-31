package com.myhd2.hd2mission.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.network.SupplyTakePayload;
import com.myhd2.hd2mission.core.PodState;
import com.myhd2.hd2mission.core.SupplyBoxes;
import com.myhd2.hd2mission.entity.DroppedWeaponEntity;
import com.myhd2.hd2mission.entity.HellpodEntity;
import com.myhd2.hd2mission.entity.SupplyCrateEntity;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.EntityHitResult;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;
import software.bernie.geckolib.cache.object.GeoBone;
import software.bernie.geckolib.model.GeoModel;
import software.bernie.geckolib.renderer.GeoEntityRenderer;

/** Double-sided supply pod. Four crate bones are hidden per the server mask; motion comes from GeoLib controllers. */
@EventBusSubscriber(modid=HD2Mission.MOD_ID,value=Dist.CLIENT)
public final class SupplyRenderer extends GeoEntityRenderer<HellpodEntity> {
    /** Boxes are taken with the interact key. The vanilla use button no longer touches the pod. */
    private static final KeyMapping TAKE=new KeyMapping("key.hd2mission.supply_take",KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYSYM,GLFW.GLFW_KEY_E,"key.categories.hd2mission.field");

    @SubscribeEvent public static void keys(RegisterKeyMappingsEvent e){e.register(TAKE);}

    @SubscribeEvent public static void tick(ClientTickEvent.Pre event){
        var mc=Minecraft.getInstance();
        boolean pressed=false;
        while(TAKE.consumeClick())pressed=true;
        if(mc.player==null || mc.level==null || mc.screen!=null || mc.getConnection()==null)return;
        if(!(mc.hitResult instanceof EntityHitResult hit))return;
        var target=hit.getEntity();
        if(target instanceof HellpodEntity pod){
            if(pod.podState()!=PodState.DEPLOYED || !pod.isPickable())return;
            // While a deployed pod is under the crosshair the interact key belongs to the pod,
            // so the inventory bound to the same key must not open.
            while(mc.options.keyInventory.consumeClick()){}
            if(!pressed)return;
            var r=hit.getLocation().subtract(pod.position());
            PacketDistributor.sendToServer(new SupplyTakePayload(pod.getId(),r.x,r.y,r.z));
        }else if(target instanceof SupplyCrateEntity crate){
            while(mc.options.keyInventory.consumeClick()){}
            if(!pressed)return;
            PacketDistributor.sendToServer(new SupplyTakePayload(crate.getId(),0,0,0));
        }else if(target instanceof DroppedWeaponEntity weapon && weapon.isPickable()){
            while(mc.options.keyInventory.consumeClick()){}
            if(!pressed)return;
            PacketDistributor.sendToServer(new SupplyTakePayload(weapon.getId(),0,0,0));
        }
    }
    private static final class Model extends GeoModel<HellpodEntity> {
        @Override public ResourceLocation getModelResource(HellpodEntity pod) {
            return ResourceLocation.fromNamespaceAndPath("hd2mission","geo/supply.geo.json");
        }
        @Override public ResourceLocation getTextureResource(HellpodEntity pod) {
            return ResourceLocation.fromNamespaceAndPath("hd2mission","textures/entity/supply.png");
        }
        @Override public ResourceLocation getAnimationResource(HellpodEntity pod) {
            return ResourceLocation.fromNamespaceAndPath("hd2mission","animations/supply.animation.json");
        }
    }

    public SupplyRenderer(EntityRendererProvider.Context ctx) {
        super(ctx,new Model());
        shadowRadius=.72F;
    }

    // World-aligned, with no yaw flip. Front crate face is north (-Z), rear is south (+Z).
    @Override protected void applyRotations(HellpodEntity pod,PoseStack pose,float age,float yaw,float partial,float scale) {}

    @Override public void renderRecursively(PoseStack pose,HellpodEntity pod,GeoBone bone,RenderType type,
            MultiBufferSource buffers,VertexConsumer out,boolean again,float partial,int light,int overlay,int colour) {
        int mask=pod.supplyMask();
        int box=switch(bone.getName()) {
            case "crate_front_lower" -> 0;
            case "crate_front_upper" -> 1;
            case "crate_rear_lower" -> 2;
            case "crate_rear_upper" -> 3;
            default -> -1;
        };
        if(box>=0 && (mask&(1<<box))==0 && !pod.supplyBroken())return;
        super.renderRecursively(pose,pod,bone,type,buffers,out,again,partial,light,overlay,colour);
    }

    @SubscribeEvent public static void prompt(RenderGuiEvent.Post event) {
        var mc=Minecraft.getInstance();
        if(mc.player==null || mc.player.isSpectator() || mc.screen!=null || mc.options.hideGui
                || !(mc.hitResult instanceof EntityHitResult hit))return;
        if(hit.getEntity() instanceof SupplyCrateEntity crate && crate.isPickable()){
            var g=event.getGuiGraphics();
            com.myhd2.hd2mission.client.hud.ClientHudRouter.drawCenteredPrompt(g,mc.font,
                    Component.literal("["+TAKE.getTranslatedKeyMessage().getString()+"]  取用 "+crate.variant().displayName),24,0xffffd963);
            return;
        }
        if(hit.getEntity() instanceof DroppedWeaponEntity weapon && weapon.isPickable()){
            var g=event.getGuiGraphics();
            String name = localizedGunName(weapon.gunId());
            if (weapon.isSupplyPack()) {
                name = name + "  (" + weapon.packBoxes() + "/" + com.myhd2.hd2mission.core.SupplyPack.CAPACITY + ")";
            }
            com.myhd2.hd2mission.client.hud.ClientHudRouter.drawCenteredPrompt(g,mc.font,
                    Component.literal("["+TAKE.getTranslatedKeyMessage().getString()+"]  拾取 "+name),24,0xff45acc8);
            return;
        }
        if(!(hit.getEntity() instanceof HellpodEntity pod)
                || pod.podState()!=PodState.DEPLOYED || !pod.isPickable())return;
        if(pod.isEquipmentPod()){
            if (pod.equipmentTaken()) return;
            // Front (-Z) side only: weapon is mounted solely on the -Z face.
            if (!pod.modulePod() && (mc.player.getZ() > pod.getZ() + 0.05D || hit.getLocation().z > pod.getZ() + 0.15D)) return;
            String name = localizedGunName(pod.equipmentGunId());
            String text = "["+TAKE.getTranslatedKeyMessage().getString()+"]  拾取 "+name;
            var g=event.getGuiGraphics();
            com.myhd2.hd2mission.client.hud.ClientHudRouter.drawCenteredPrompt(g,mc.font,Component.literal(text),24,0xff45acc8);
            return;
        }
        var eye=mc.player.getEyePosition().subtract(pod.position());
        var look=mc.player.getLookAngle();
        int i=SupplyBoxes.hit(eye.x,eye.y,eye.z,look.x,look.y,look.z);
        if(i<0)return;
        String text=(pod.supplyMask()&(1<<i))==0 ? "该箱已取空" :
                "["+TAKE.getTranslatedKeyMessage().getString()+"]  取用补给  ·  "+Integer.bitCount(pod.supplyMask())+"/4";
        var g=event.getGuiGraphics();
        com.myhd2.hd2mission.client.hud.ClientHudRouter.drawCenteredPrompt(g,mc.font,Component.literal(text),24,0xffffd963);
    }

    static String localizedGunName(String rawId) {
        return localizedGunName(rawId, rawId == null ? "" : rawId);
    }

    static String localizedGunName(String rawId, String fallback) {
        if ("hd2mission:supply_pack".equals(rawId)) return "BP-6「蜂巢」补给背包";
        if ("hd2mission:field_stabilizer".equals(rawId))return "巢群稳定器";
        if ("hd2mission:cave_seal".equals(rawId))return "支洞封堵模块";
        if ("hd2mission:echo_recorder".equals(rawId)) return "回声记录仪";
        var id = ResourceLocation.tryParse(rawId);
        if (id == null) return (fallback == null || fallback.isEmpty()) ? (rawId == null ? "" : rawId) : fallback;
        return com.tacz.guns.api.TimelessAPI.getClientGunIndex(id)
                .map(idx -> Component.translatable(idx.getName()).getString())
                .orElseGet(() -> com.myhd2.hd2weapons.data.HD2WeaponRegistry.get(id)
                        .map(com.myhd2.hd2weapons.data.HD2WeaponDefinition::displayName)
                        .orElse((fallback == null || fallback.isEmpty()) ? rawId : fallback));
    }
}
