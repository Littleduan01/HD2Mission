package com.myhd2.hd2mission.client.launch;

import com.mojang.math.Axis;
import com.myhd2.hd2mission.armory.Outfit;
import com.myhd2.hd2mission.client.armory.ArmorStandModel;
import com.myhd2.hd2mission.client.armory.LocalAppearance;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

/** Station-only preview. The left column and stats always describe the server outfit. */
final class AppearancePanel {
    private static final int GOLD=0xffffd64e, WHITE=0xffeff9ff, MUTED=0xffa6bbc5;
    private AppearancePanel() {}

    static void render(GuiGraphics g, Font f, int width, int height, int mx, int my,
                       Outfit worn, String armor, String stats) {
        g.fill(0,0,width,height,0x9903070b);
        var pose=g.pose();
        pose.pushPose();
        try {
            pose.translate(EquipmentPanel.left(width),EquipmentPanel.top(height),0);
            g.fill(0,0,294,218,0xff091923);
            g.fill(0,0,294,2,GOLD);
            g.drawString(f,"外观幻化",10,10,GOLD,false);
            String active=f.plainSubstrByWidth("当前 · "+LocalAppearance.current(),196);
            g.drawString(f,active,284-f.width(active),10,WHITE,false);
            for(int side=0;side<2;side++) {
                int left=10+139*side, center=left+67;
                g.fill(left,26,left+135,144,0xff19313d);
                g.drawCenteredString(f,side==0?"实际装备":"本地外观",center,32,side==0?WHITE:GOLD);
                if (side==1 && !LocalAppearance.ready()) {
                    if(!LocalAppearance.busy()){
                        g.drawCenteredString(f,LocalAppearance.empty()?"需要标准人形骨架":"模型加载失败",center,75,MUTED);
                        g.drawCenteredString(f,"YSM 目录模型 + PNG",center,90,MUTED);
                    }
                    continue;
                }
                g.flush();
                int sx=EquipmentPanel.left(width)+left, sy=EquipmentPanel.top(height)+44;
                g.enableScissor(sx,sy,sx+135,sy+78);
                pose.pushPose();
                try {
                    pose.translate(center,120,65);
                    pose.scale(35,-35,35);
                    pose.mulPose(Axis.YP.rotationDegrees(168+Math.clamp((mx-147)*.13f,-18,18)));
                    if(side==0) ArmorStandModel.draw(pose,g.bufferSource(),0xf000f0,worn.helmet(),worn.armor());
                    else LocalAppearance.preview(pose,g.bufferSource());
                    g.flush();
                } finally {pose.popPose();g.disableScissor();}
            }
            g.drawCenteredString(f,armor,77,129,WHITE);
            g.drawCenteredString(f,f.plainSubstrByWidth(LocalAppearance.label(),92),216,129,WHITE);
            button(g,f,mx,my,149,123,20,"<",!LocalAppearance.empty());
            button(g,f,mx,my,264,123,20,">",!LocalAppearance.empty());
            g.drawString(f,"实际属性   "+stats,10,150,WHITE,false);
            g.drawString(f,"仅自己可见。模型保留在本机，护甲属性由实际装备决定。",10,168,MUTED,false);
            button(g,f,mx,my,10,188,62,"取消",true);
            button(g,f,mx,my,78,188,116,"恢复装备外观",true);
            button(g,f,mx,my,200,188,84,"应用",LocalAppearance.ready());
        } finally {pose.popPose();}
        if (mx>=169 && mx<264 && my>=123 && my<144 && f.width(LocalAppearance.label())>92)
            g.renderTooltip(f,net.minecraft.network.chat.Component.literal(LocalAppearance.label()),
                    mx+EquipmentPanel.left(width),my+EquipmentPanel.top(height));
    }

    private static void button(GuiGraphics g,Font f,int mx,int my,int x,int y,int w,String text,boolean enabled) {
        boolean over=enabled && mx>=x && mx<x+w && my>=y && my<y+20;
        g.fill(x,y,x+w,y+20,over?GOLD:0xff284651);
        g.drawCenteredString(f,text,x+w/2,y+6,over?0xff091923:enabled?GOLD:MUTED);
    }
}
