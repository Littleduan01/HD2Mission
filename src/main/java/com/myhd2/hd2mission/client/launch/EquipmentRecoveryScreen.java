package com.myhd2.hd2mission.client.launch;

import com.myhd2.hd2mission.launch.LaunchManifest;
import com.myhd2.hd2mission.network.LaunchPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

/** One Worker replacement offer, scoped to the current dimension and the sender's life. */
final class EquipmentRecoveryScreen extends Screen {
    private final LaunchPayload.State offer;
    private final EquipmentPanel panel;
    private final int level;
    private String error="";
    private boolean sent;

    static void open(LaunchPayload.State state) {
        var mc=Minecraft.getInstance();
        if(mc.level==null || mc.player==null || !mc.level.dimension().location().getPath().startsWith("mission_"))return;
        if(mc.screen==null || mc.screen instanceof net.minecraft.client.gui.screens.ChatScreen)
            mc.setScreen(new EquipmentRecoveryScreen(state));
    }

    private EquipmentRecoveryScreen(LaunchPayload.State state) {
        super(Component.literal("本局装备补选"));
        offer=state;
        level=System.identityHashCode(Minecraft.getInstance().level);
        panel=new EquipmentPanel(state.choices());
        panel.recover();
        panel.show();
    }

    @Override public boolean isPauseScreen(){return false;}
    @Override public void tick(){
        if(System.identityHashCode(minecraft.level)!=level || minecraft.player==null ||
                !minecraft.player.isAlive() || minecraft.player.isSpectator())onClose();
    }
    @Override public void render(GuiGraphics g,int x,int y,float t){
        panel.render(g,font,width,height,x,y);
        if(!error.isEmpty())g.drawCenteredString(font,error,width/2,EquipmentPanel.top(height)+198,0xffffdc43);
    }
    @Override public boolean mouseClicked(double x,double y,int button){
        error="";
        panel.click((int)x-EquipmentPanel.left(width),(int)y-EquipmentPanel.top(height),button);
        if(!panel.open())onClose();
        return true;
    }
    @Override public boolean keyPressed(int key,int scan,int modifiers){
        if(key==GLFW.GLFW_KEY_ESCAPE){panel.back();if(!panel.open())onClose();}
        if(key==GLFW.GLFW_KEY_B && panel.overview() && !sent) {
            error=panel.requirement();
            if(!error.isEmpty())return true;
            var gear=panel.selected();
            sent=true;
            PacketDistributor.sendToServer(new LaunchPayload(LaunchPayload.RESELECT,offer.visit(),0,0,
                    offer.token(), LaunchManifest.BLANK,0,0,gear.primary(),gear.secondary(),""));
            onClose();
        }
        return true;
    }
    @Override public boolean mouseScrolled(double x,double y,double dx,double dy){
        if(dy!=0)panel.turn(dy<0?1:-1);
        return true;
    }
}
