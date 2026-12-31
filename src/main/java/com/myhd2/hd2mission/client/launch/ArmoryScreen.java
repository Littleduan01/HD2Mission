package com.myhd2.hd2mission.client.launch;

import com.myhd2.hd2mission.client.armory.ArmoryClient;
import com.myhd2.hd2mission.launch.Equipment;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;
import java.util.List;

/** The same six slots are also accessible from the boarding seat. */
public final class ArmoryScreen extends Screen {
    private final EquipmentPanel panel;
    public ArmoryScreen(List<Equipment.Choice> choices) {
        super(Component.literal("舰载军械库"));
        panel=new EquipmentPanel(choices);
        panel.connect(true);
        panel.show();
    }
    @Override public boolean isPauseScreen(){return false;}
    @Override public void tick(){if(!ArmoryClient.near() || ArmoryClient.self()==null)onClose();}
    @Override public void render(GuiGraphics g,int x,int y,float t){
        panel.render(g,font,width,height,x,y);
    }
    @Override public boolean mouseClicked(double x,double y,int button){
        panel.click((int)x-EquipmentPanel.left(width),(int)y-EquipmentPanel.top(height),button);
        if(!panel.open())onClose();
        return true;
    }
    @Override public boolean keyPressed(int key,int scan,int modifiers){
        if (key==GLFW.GLFW_KEY_ESCAPE || key==GLFW.GLFW_KEY_T || panel.previewing()) panel.key(key);
        if(!panel.open())onClose();
        return true;
    }
    @Override public void removed(){
        com.myhd2.hd2mission.client.armory.LocalAppearance.cancel();
        super.removed();
    }
    @Override public boolean mouseScrolled(double x,double y,double dx,double dy){
        if(dy!=0)panel.turn(dy<0?1:-1);
        return true;
    }
}
