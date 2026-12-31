package com.myhd2.hd2mission.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2weapons.client.HeldGunIcon;
import com.tacz.guns.api.TimelessAPI;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

@EventBusSubscriber(modid=HD2Mission.MOD_ID,value=Dist.CLIENT)
public final class WeaponSilhouette {
    private WeaponSilhouette() {}
    private static ShaderInstance mask;
    private static final ResourceLocation NONE=ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID,"__none");
    private static final Map<String,ResourceLocation> GUN_TEXTURES=new HashMap<>();

    @SubscribeEvent public static void load(RegisterShadersEvent event){
        mask=null;
        GUN_TEXTURES.clear();
        try {
            event.registerShader(new ShaderInstance(event.getResourceProvider(),
                    ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID,"field_weapon"),
                    DefaultVertexFormat.POSITION_TEX),program->mask=program);
        } catch(IOException | RuntimeException failure){
            HD2Mission.logger().warn("[Field] Using native TaCZ HUD texture without white mask",failure);
        }
    }

    /** Resolves a weapon's TaCZ side-profile HUD texture by gun id (e.g. "zeta:eat411"). */
    static ResourceLocation gunTexture(String rawGunId){
        if(rawGunId==null || rawGunId.isEmpty())return null;
        ResourceLocation cached=GUN_TEXTURES.get(rawGunId);
        if(cached!=null)return cached==NONE?null:cached;
        if(GUN_TEXTURES.size()>=64)GUN_TEXTURES.clear();
        ResourceLocation id=ResourceLocation.tryParse(rawGunId);
        ResourceLocation resolved=null;
        if(id!=null){
            var idx=TimelessAPI.getClientGunIndex(id).orElse(null);
            if(idx!=null){
                var display=idx.getDefaultDisplay();
                if(display!=null){
                    var tex=display.getHUDTexture();
                    if(tex!=null && !MissingTextureAtlasSprite.getLocation().equals(tex)){
                        resolved=tex;
                    }
                }
            }
        }
        GUN_TEXTURES.put(rawGunId,resolved==null?NONE:resolved);
        return resolved;
    }

    static void draw(GuiGraphics g,int x,int y){
        var stack=Minecraft.getInstance().player.getMainHandItem();
        var icon=HeldGunIcon.texture(stack);
        drawIcon(g,icon,x,y,45,15,false);
    }

    /** Draws any TaCZ side-profile HUD texture as a crisp pure-white silhouette, with optional 1px dark drop shadow. */
    static void drawIcon(GuiGraphics g,ResourceLocation icon,int x,int y,int w,int h,boolean shadow){
        if(icon==null || w<=0 || h<=0)return;
        g.flush();
        var old=RenderSystem.getShader();
        int texture=RenderSystem.getShaderTexture(0);
        try {
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            if(shadow){
                g.setColor(0.03f,0.06f,0.10f,0.72f);
                g.blit(icon,x+1,y+1,w,h,0f,0f,1,1,1,1);
                g.setColor(1.0f,1.0f,1.0f,1.0f);
                g.flush();
            }
            if(mask==null){
                g.blit(icon,x,y,w,h,0f,0f,1,1,1,1);
                return;
            }
            RenderSystem.setShader(()->mask);
            RenderSystem.setShaderTexture(0,icon);
            var m=g.pose().last().pose();
            var q=Tesselator.getInstance().begin(VertexFormat.Mode.QUADS,DefaultVertexFormat.POSITION_TEX);
            q.addVertex(m,x,y,0).setUv(0,0);
            q.addVertex(m,x,y+h,0).setUv(0,1);
            q.addVertex(m,x+w,y+h,0).setUv(1,1);
            q.addVertex(m,x+w,y,0).setUv(1,0);
            BufferUploader.drawWithShader(q.buildOrThrow());
        } finally {
            g.setColor(1.0f,1.0f,1.0f,1.0f);
            RenderSystem.setShaderTexture(0,texture);
            RenderSystem.setShader(()->old);
            RenderSystem.defaultBlendFunc();
            RenderSystem.enableBlend();
        }
    }
}
