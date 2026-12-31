package com.myhd2.hd2mission.client.armory;

import com.myhd2.hd2mission.armory.*;
import com.myhd2.hd2mission.network.ArmoryPayload;
import com.myhd2.hd2mission.client.launch.ArmoryScreen;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.*;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;
import java.util.*;

@EventBusSubscriber(modid="hd2mission",value=Dist.CLIENT)
public final class ArmoryClient {
    private static final Map<UUID,Outfit> looks=new HashMap<>();
    private static boolean deck,held;
    private static long sent;
    public static void reserve(int n){com.myhd2.hd2mission.client.hud.StaminaBarHud.onReserve(n);}
    private static String notice="";
    private static long until;
    private static net.minecraft.client.KeyMapping[] cachedKeyMappingsRef;
    private static net.minecraft.client.KeyMapping cachedYsmModelKey;
    private ArmoryClient(){}

    private static net.minecraft.client.KeyMapping ysmModelKey(Minecraft mc) {
        var all = mc.options.keyMappings;
        if (all != cachedKeyMappingsRef) {
            cachedKeyMappingsRef = all;
            cachedYsmModelKey = null;
            for (var binding : all) {
                if ("key.yes_steve_model.player_model.desc".equals(binding.getName())) {
                    cachedYsmModelKey = binding;
                    break;
                }
            }
        }
        return cachedYsmModelKey;
    }
    public static Outfit outfit(UUID id){return looks.get(id);}
    public static Outfit self(){
        var p=Minecraft.getInstance().player;
        return p==null?null:looks.get(p.getUUID());
    }
    public static boolean onDeck(){
        var mc=Minecraft.getInstance();
        return deck && mc.level!=null && mc.player!=null; // Server already validated role and R3.1 dimension.
    }
    public static boolean pending(){return sent!=0 && Util.getMillis()-sent<8000;}
    public static String status(){return pending()?"正在同步…":Util.getMillis()<until?notice:"";}
    public static void save(Outfit next){
        var prev=self();
        if(prev==null || !onDeck() || pending() || prev.equals(next))return;
        sent=Util.getMillis();
        PacketDistributor.sendToServer(new ArmoryPayload(prev.encode(),next.encode()));
    }
    public static void accept(ArmoryPayload.State state){
        var mc=Minecraft.getInstance();
        if(mc.player==null || mc.level==null)return;
        var o=Outfit.read(state.outfit());
        if(o==null)looks.remove(state.owner());else looks.put(state.owner(),o);
        if(!state.owner().equals(mc.player.getUUID()))return;
        deck=state.deck();
        if(!state.message().isEmpty()){
            sent=0;notice=state.message();until=Util.getMillis()+2500;
            mc.player.displayClientMessage(Component.literal(notice),true);
        }
        if(state.open() && o!=null && mc.screen==null && onDeck() && near())
            mc.setScreen(new ArmoryScreen(state.choices()));
    }
    public static boolean near(){
        var p=Minecraft.getInstance().player;
        return onDeck() && p!=null && ArmoryStations.near(p.getX(),p.getEyeY(),p.getZ());
    }
    private static boolean target(){
        if(!near())return false;
        var p=Minecraft.getInstance().player;
        var e=p.getEyePosition(); var d=p.getLookAngle();
        return ArmoryStations.target(e.x,e.y,e.z,d.x,d.y,d.z)>=0;
    }
    public static boolean key(int key,int scan,int action){
        var mc=Minecraft.getInstance();
        if(mc.player==null || mc.level==null)return false;
        if(mc.screen==null && action!=GLFW.GLFW_RELEASE) {
            var ysm = ysmModelKey(mc);
            if(ysm!=null && ysm.matches(key,scan))return true;
        }
        if(!com.myhd2.hd2mission.client.input.ClientInputRouter.interactMatches(key,scan))return false;
        if(action==GLFW.GLFW_RELEASE){boolean was=held;held=false;return was;}
        if(held)return true;
        if(mc.screen!=null || action!=GLFW.GLFW_PRESS || !target())return false;
        held=true;
        PacketDistributor.sendToServer(new ArmoryPayload("",""));
        return true;
    }
    @SubscribeEvent public static void prompt(RenderGuiEvent.Post event){
        var mc=Minecraft.getInstance();
        if(mc.screen!=null || mc.options.hideGui)return;
        com.myhd2.hd2mission.client.hud.StaminaBarHud.render(event.getGuiGraphics());
        if(!target())return;
        var g=event.getGuiGraphics();
        int x=g.guiWidth()/2,y=g.guiHeight()/2+25;
        g.fill(x-54,y-5,x+54,y+14,0xec101921);
        g.fill(x-54,y+13,x+54,y+14,0xffffcc45);
        g.drawCenteredString(mc.font,
                com.myhd2.hd2mission.client.input.ClientInputRouter.armoryPrompt(
                        com.myhd2.hd2mission.client.input.ClientInputRouter.interactLabel()),
                x,y,0xffffdb63);
    }
    @SubscribeEvent public static void tick(ClientTickEvent.Post event){
        var mc=Minecraft.getInstance();
        if(mc.player==null || mc.level==null)return;
        if(mc.player.tickCount%60==0)
            looks.keySet().removeIf(id->!id.equals(mc.player.getUUID()) && mc.level.getPlayerByUUID(id)==null);
        var ysm = ysmModelKey(mc);
        if(ysm!=null){
            ysm.setDown(false);while(ysm.consumeClick()){}
        }
    }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event){
        looks.clear();com.myhd2.hd2mission.client.hud.StaminaBarHud.reset();held=deck=false;sent=until=0;
    }
}
