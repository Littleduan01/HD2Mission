package com.myhd2.hd2mission.client;

import com.mojang.math.Axis;
import com.myhd2.hd2mission.client.armory.ArmorStandModel;
import com.myhd2.hd2mission.core.Debrief;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import org.lwjgl.glfw.GLFW;

import java.util.List;

/** A private view of the squad as it was at extraction. All input is local. */
final class DebriefScreen extends Screen {
    private static final int GOLD=0xffffd350, INK=0xff0b1117, WHITE=0xffeff6f9, DIM=0xff9db1ba;
    private static final int[] TEAM=com.myhd2.hd2mission.launch.SquadColors.ARGB;
    private static final String[] LABELS={"行军距离","击杀数","战备次数","增援次数","死亡次数","射击次数","命中率"};
    private static final int CARD=128, GAP=7, BUTTON=240, BOTTOM=268, FOOT=277, HEIGHT=300;
    private final List<Debrief.Card> cards;
    private final ResourceLocation deck;
    private final boolean[] detail;
    private int first;
    private boolean eDown;

    DebriefScreen(Debrief data, ResourceLocation deck) {
        super(Component.literal("撤离成功"));
        this.cards=data==null ? List.of() : data.cards();
        this.deck=deck;
        detail=new boolean[cards.size()];
    }

    @Override public boolean isPauseScreen() { return false; }
    @Override public void tick() {
        if (minecraft.level==null || !deck.equals(minecraft.level.dimension().location())) onClose();
    }

    private int count() { return Math.min(4,cards.size()-first); }
    private int span() { return Math.max(280,count()*(CARD+GAP)-GAP); }
    private float scale() { return Math.min(width/(span()+24f),height/(HEIGHT+22f)); }
    private int left(int slot) { return (span()-count()*(CARD+GAP)+GAP)/2+slot*(CARD+GAP); }
    private int x(double mouse) { return (int)((mouse-width*.5)/scale()+span()*.5); }
    private int y(double mouse) { return (int)((mouse-height*.5)/scale()+HEIGHT*.5); }

    @Override public void render(GuiGraphics g,int mx,int my,float partial) {
        // Never blur the world. Leave the upper stage clear for the live lift tableau.
        g.fillGradient(0,0,width,height/4,0x99050c12,0x00050c12);
        g.fillGradient(0,height*2/3,width,height,0x00050c12,0x87050c12);
        int x=x(mx),y=y(my),w=span();
        float scale=scale();
        var pose=g.pose();
        pose.pushPose();
        pose.translate((width-w*scale)/2,(height-HEIGHT*scale)/2,0);
        pose.scale(scale,scale,1);
        g.fill(0,1,4,19,GOLD);
        pose.pushPose();
        pose.translate(10,3,0);
        pose.scale(1.6f,1.6f,1);
        g.drawString(font,"撤离成功",0,0,GOLD,false);
        pose.popPose();
        long returned=cards.stream().filter(Debrief.Card::extracted).count();
        String roster=cards.isEmpty()?"小队战报":"小队战报   /   已撤离 "+returned+" / "+cards.size();
        g.drawString(font,roster,w-font.width(roster),8,WHITE,false);
        g.fill(0,24,w,25,0x77c3d5df);
        if (cards.isEmpty()) {
            g.drawCenteredString(font,"本次战绩明细未同步",w/2,244,WHITE);
        } else {
            for (int i=0;i<count();i++) drawCard(g,i,x,y);
            g.drawString(font,com.myhd2.hd2mission.client.input.ClientInputRouter.interactBracket(
                    com.myhd2.hd2mission.client.input.ClientInputRouter.interactLabel(),"  切换全队统计"),0,FOOT+5,WHITE,false);
        }
        if (cards.size()>4) {
            g.drawCenteredString(font,"‹   "+(first/4+1)+" / "+((cards.size()+3)/4)+"   ›",w/2,FOOT+5,GOLD);
        }
        boolean hover=x>=w-90 && x<w && y>=FOOT && y<FOOT+20;
        g.fill(w-90,FOOT,w,FOOT+20,hover?GOLD:0xff283943);
        g.drawCenteredString(font,"[Esc]  返回舰桥",w-45,FOOT+6,hover?INK:WHITE);
        pose.popPose();
    }

    private void drawCard(GuiGraphics g,int slot,int mx,int my) {
        int i=first+slot,x=left(slot),r=x+CARD,mid=x+CARD/2,accent=TEAM[i%4];
        Debrief.Card c=cards.get(i);
        boolean self=minecraft.player!=null && minecraft.player.getUUID().equals(c.id());
        boolean hover=mx>=x+6 && mx<r-6 && my>=BUTTON && my<BOTTOM-6;
        int top=detail[i]?126:180;
        g.fillGradient(x,top,r,BOTTOM,0x8a0d1e2a,0xb207111a);
        g.renderOutline(x,top,CARD,BOTTOM-top,self?GOLD:0x927c939e);
        g.fill(x,top,r,top+2,accent);
        int nameX=x+(detail[i]?7:40);
        int nameY=top+(detail[i]?9:14);
        g.drawString(font,font.plainSubstrByWidth(c.name(),r-nameX-5),nameX,nameY,WHITE,true);
        String status=(self?"你  ·  ":"")+(c.extracted()?"已撤离":"未撤离");
        g.drawString(font,status,nameX,nameY+(detail[i]?12:16),c.extracted()?0xffa0e6c0:0xffffa77a,true);
        if (detail[i]) {
            String[] values={c.meters()+" m",""+c.kills(),""+c.stratagems(),""+c.reinforcements(),
                    ""+c.deaths(),""+c.shots(),c.accuracy()};
            for(int k=0;k<LABELS.length;k++) {
                int row=top+34+11*k;
                if ((k&1)==0) g.fill(x+5,row-1,r-5,row+9,0x29000000);
                g.drawString(font,LABELS[k],x+9,row,0xffcfdee5,true);
                g.drawString(font,values[k],r-9-font.width(values[k]),row,k==6?GOLD:WHITE,true);
            }
        } else {
            var pose=g.pose();
            g.flush();
            pose.pushPose();
            try {
                pose.translate(x+21,BUTTON-5,50);
                pose.scale(23,-23,23);
                pose.mulPose(Axis.YP.rotationDegrees(168+(i%2)*24));
                ArmorStandModel.draw(pose,minecraft.renderBuffers().bufferSource(),0x00f000f0,
                        c.scoutHelmet()?"scout":"basic",c.scoutArmor()?"scout":"basic");
                minecraft.renderBuffers().bufferSource().endBatch();
            } finally {
                pose.popPose();
            }
        }
        g.fill(x+6,BUTTON,r-6,BOTTOM-6,hover?0xffffe889:detail[i]?0x992d4759:0xe4ffd350);
        String label=detail[i]?"返回角色":"统计信息";
        g.drawString(font,label,mid-font.width(label)/2,BUTTON+7,
                detail[i]&&!hover?WHITE:INK,false);
    }

    private void page(int step) {
        int size=(cards.size()+3)/4;
        if (size>1) first=4*Math.floorMod(first/4+step,size);
    }
    @Override public boolean mouseClicked(double mx,double my,int button) {
        if (button!=0) return false;
        int x=x(mx),y=y(my),w=span();
        if(y>=FOOT && y<FOOT+20) {
            if(x>=w-90 && x<w) onClose();
            else if (Math.abs(x-w/2)<34) page(x<w/2?-1:1);
            return true;
        }
        for(int i=0;i<count();i++) {
            if(x>=left(i)+6 && x<left(i)+CARD-6 && y>=BUTTON && y<BOTTOM-6) {
                detail[first+i]=!detail[first+i];
                return true;
            }
        }
        return false;
    }
    @Override public boolean keyPressed(int key,int scan,int mods) {
        if (com.myhd2.hd2mission.client.input.ClientInputRouter.interactMatches(key,scan)) {
            if (!eDown) {
                boolean all=true;
                for(boolean visible:detail) all&=visible;
                java.util.Arrays.fill(detail,!all);
            }
            eDown=true;
            return true;
        }
        if (key==GLFW.GLFW_KEY_RIGHT || key==GLFW.GLFW_KEY_LEFT) {
            page(key==GLFW.GLFW_KEY_LEFT?-1:1);
            return true;
        }
        return super.keyPressed(key,scan,mods);
    }
    @Override public boolean keyReleased(int key,int scan,int mods) {
        if(com.myhd2.hd2mission.client.input.ClientInputRouter.interactMatches(key,scan)) { eDown=false; return true; }
        return super.keyReleased(key,scan,mods);
    }
}
