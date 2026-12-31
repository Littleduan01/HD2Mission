package com.myhd2.hd2mission.client.launch;

import com.mojang.math.Axis;
import com.myhd2.hd2mission.armory.Outfit;
import com.myhd2.hd2mission.client.armory.ArmorStandModel;
import com.myhd2.hd2mission.client.launch.LoadoutGeometry.Box;
import com.myhd2.hd2mission.launch.LaunchManifest;
import com.myhd2.hd2mission.launch.ReadyWindow;
import com.myhd2.hd2mission.network.LaunchPayload.Crew;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;

import java.util.List;

import static com.myhd2.hd2mission.client.launch.LoadoutGeometry.*;

/** The cards never resolve a remote player entity. Each pilot can be on a different private ship. */
final class CrewCards {
    private static final int GOLD=0xffffd64e, WHITE=0xfff4f8fb, DIM=0xffb3c3d2, DARK=0xff10161c;
    private static final int[] ACCENT=com.myhd2.hd2mission.launch.SquadColors.ARGB;
    private static final ResourceLocation VITALITY=mission("vitality");
    record Grant(String name,ResourceLocation icon) {}
    private static ResourceLocation mission(String key){
        return ResourceLocation.fromNamespaceAndPath("hd2mission","textures/gui/mission/"+key+".png");
    }
    private static ResourceLocation stratagem(String key){
        return ResourceLocation.fromNamespaceAndPath("hd2weapons","textures/gui/stratagem/"+key+".png");
    }
    private static final Grant REINFORCE=new Grant("增援",stratagem("reinforce"));
    private static final Grant SUPPLY=new Grant("补给",stratagem("resupply"));
    private static final Grant UPLOAD=new Grant("就近上传数据",stratagem("data_upload"));
    private static final List<Grant> STANDARD=List.of(REINFORCE,SUPPLY);
    private static final List<Grant> RESEARCH=List.of(REINFORCE,SUPPLY,UPLOAD);
    private static final List<Grant> FLIGHT_LOG=List.of(REINFORCE,SUPPLY,
            new Grant("黑匣子接入发射台后上传飞行记录",stratagem("data_upload")));
    private static final List<Grant> ECHO=List.of(REINFORCE,SUPPLY,new Grant("就近呼叫回声记录仪",mission("m01")),UPLOAD);
    private static final List<Grant> HIVE=List.of(REINFORCE,SUPPLY,new Grant("封闭两座外巢后，在母巢呼叫稳定器",mission("m08")));
    static List<Grant> grants(String template){
        // Hidden side missions never appear on the ship, even when their definition contains a utility.
        return switch(template) {
            case "M01" -> ECHO;
            case "M08" -> HIVE;
            case "M06" -> FLIGHT_LOG;
            case "" -> RESEARCH;
            default -> STANDARD;
        };
    }
    private final Font font;
    private final LoadoutGeometry l;
    private final GuiGraphics g;
    private final int mx,my;
    private final float[] portraitYaw;
    private String hint="";

    CrewCards(GuiGraphics g,Font font,LoadoutGeometry layout,int mx,int my,float[] portraitYaw) {
        this.g=g;
        this.font=font;
        this.l=layout;
        this.mx=mx;
        this.my=my;
        this.portraitYaw=portraitYaw;
    }

    private void label(String text,int x,int y,int width,int color) {
        String s=font.width(text)>width ? font.plainSubstrByWidth(text,width-font.width("…"))+"…" : text;
        g.drawString(font,s,x,y,color,false);
    }
    private void center(String text,Box box,int color) {
        String cut=font.plainSubstrByWidth(text,box.w()-4);
        g.drawString(font,cut,box.cx()-font.width(cut)/2,box.cy()-4,color,false);
    }
    private void fill(Box box,int color){g.fill(box.x(),box.y(),box.right(),box.bottom(),color);}
    private void border(Box box,int color){g.renderOutline(box.x(),box.y(),box.w(),box.h(),color);}
    private void trapezoid(float a,float b,float c,float d,float top,float bottom,int color) {
        var mat=g.pose().last().pose();
        var vertices=g.bufferSource().getBuffer(RenderType.gui());
        vertices.addVertex(mat,a,top,0).setColor(color);
        vertices.addVertex(mat,c,bottom,0).setColor(color);
        vertices.addVertex(mat,d,bottom,0).setColor(color);
        vertices.addVertex(mat,b,top,0).setColor(color);
    }
    private void stripe(Box box,int color) {
        for(int x=box.x()+1;x+box.h()+4<box.right();x+=9)
            trapezoid(x,x+4,x+box.h(),x+box.h()+4,box.y()+1,box.bottom()-1,color);
        g.flush();
    }
    private void hex(Box box,int inset,int color) {
        float cx=box.cx(),cy=box.cy(),r=box.w()*.49f-inset,h=r*.87f;
        trapezoid(cx-r*.5f,cx+r*.5f,cx-r,cx+r,cy-h,cy,color);
        trapezoid(cx-r,cx+r,cx-r*.5f,cx+r*.5f,cy,cy+h,color);
    }
    /** Tint the vertices, preserving the caller's blend and shader color state. */
    static void icon(GuiGraphics g,ResourceLocation texture,int x,int y,int size,int tint){
        var mat=g.pose().last().pose();
        var out=g.bufferSource().getBuffer(RenderType.text(texture));
        out.addVertex(mat,x,y,0).setColor(tint).setUv(0,0).setLight(0xf000f0);
        out.addVertex(mat,x,y+size,0).setColor(tint).setUv(0,1).setLight(0xf000f0);
        out.addVertex(mat,x+size,y+size,0).setColor(tint).setUv(1,1).setLight(0xf000f0);
        out.addVertex(mat,x+size,y,0).setColor(tint).setUv(1,0).setLight(0xf000f0);
        g.flush();
    }
    private void symbol(ResourceLocation texture,Box box,int size,int tint){
        icon(g,texture,box.cx()-size/2,box.cy()-size/2,size,tint);
    }
    private void booster(Box box,boolean chosen,boolean hot) {
        if(hot)hex(box,-1,WHITE);
        hex(box,0,GOLD);
        if(!chosen)hex(box,2,hot?0xff685424:DARK);
        g.flush();
        if(chosen)symbol(VITALITY,box,Math.round(box.w()*.67f),DARK);
        else plus(box,GOLD);
    }
    private void plus(Box box,int color) {
        g.fill(box.cx()-3,box.cy(),box.cx()+4,box.cy()+1,color);
        g.fill(box.cx(),box.cy()-3,box.cx()+1,box.cy()+4,color);
    }
    private void portrait(Box box,Outfit outfit,float rot) {
        if(outfit==null || !ArmorStandModel.hasModels()){
            center("等待装备同步",box,DIM);
            return;
        }
        float size=Math.min((box.h()-2)/2.12f,box.w()/1.55f);
        g.flush();
        var pose=g.pose();
        pose.pushPose();
        try {
            pose.translate(box.cx(),box.bottom()-1,100);
            pose.scale(size,-size,size);
            pose.mulPose(Axis.YP.rotationDegrees(154+rot));
            ArmorStandModel.portrait(pose,g.bufferSource(),0x00f000f0,outfit);
            g.bufferSource().endBatch();
        } finally {pose.popPose();}
    }
    private void details(Box box,Crew.Pilot pilot,int[] selected,boolean self) {
        Outfit o=pilot.outfit();
        if(o==null){center("等待装备同步",box,DIM);return;}
        String armor=o.scout()?"苔影 · 侦察":"堡垒 · 标准";
        String cape=switch(o.cape()){case "gold"->"昼星";case "green"->"林隙";default->"无";};
        int step=Math.min(16,box.h()/6);
        int y=box.cy()-3*step+(step-9)/2;
        label(armor,box.x()+5,y,box.w()-10,WHITE);
        label("披风  "+cape,box.x()+5,y+step,box.w()-10,DIM);
        for(int i=0;i<4;i++) {
            int id=self?selected[i]:LaunchManifest.OPTIONS.indexOf(pilot.slots().get(i));
            label((i+1)+"   "+(id<0?"空位":LoadoutScreen.shortName(id)),box.x()+5,y+(i+2)*step,
                    box.w()-10,id<0?DIM:GOLD);
        }
    }
    private void pilot(int col,int rosterIdx,Crew.Pilot player,boolean self,int[] selected,int focus,boolean detail,
                       List<Grant> grants) {
        int x=l.left(col),right=x+l.card;
        int accent=ACCENT[Math.clamp(rosterIdx,0,3)];
        var header=l.header(col);
        g.fillGradient(x,l.top,right,l.bottom,0xde11171d,0xed0d1217);
        g.renderOutline(x,l.top,l.card,l.bottom-l.top,self?0x94f5eabc:0x60778893);
        g.fill(x,l.top,right,l.top+3,accent);
        g.fill(x+5,l.top+6,x+25,l.top+26,0xbb03080d);
        center("P"+(rosterIdx+1),new Box(x+5,l.top+6,20,20),accent);
        label(player.name(),x+30,l.top+7,l.card-35,WHITE);
        String level="经验等级 "+player.experience();
        label(level,x+30,l.top+18,l.card-35,DIM);
        if(header.contains(mx,my))hint=player.name()+"   /   "+(rosterIdx==0?"主持人":"队员")+"   /   "+level;
        if(detail)details(l.portrait(col),player,selected,self);
        else portrait(l.portrait(col),player.outfit(),portraitYaw[col]);
        var gear=l.config(col);
        boolean available=self && !LaunchClient.waiting();
        boolean hot=available && focus==GEAR;
        fill(gear,hot?WHITE:0xb2060b10);
        border(gear,hot?WHITE:0x99acc1c9);
        center(self?"R   装备":rosterIdx==0?"主持人":"队员",gear,hot?DARK:WHITE);
        label("任务所需战略配备",x+5,l.tasks-13,l.card-10,DIM);
        for(int i=0;i<grants.size();i++) {
            var box=l.mission(col,i);
            var grant=grants.get(i);
            fill(box,0xff101b20);
            border(box,0xbde5ca60);
            symbol(grant.icon,box,box.w()-3,GOLD);
            if(box.contains(mx,my))hint=grant.name+"   /   任务授予，不占自选位";
        }
        for(int i=0;i<4;i++) {
            var box=l.slot(col,i);
            int id=self?selected[i]:LaunchManifest.OPTIONS.indexOf(player.slots().get(i));
            hot=available && focus==i;
            fill(box,hot?0xff584b21:0xff0d1b26);
            border(box,hot?GOLD:id>=0?0xffbbdffe:0xff587789);
            if(id>=0)LoadoutScreen.icon(g,id,box.x()+2,box.y()+2,box.w()-4,false);
            else plus(box,hot?GOLD:DIM);
            if(box.contains(mx,my) || hot)hint="战备 "+(i+1)+"  /  "+(id<0?"空位":LoadoutScreen.fullName(id))
                    +(self && id>=0?"    右键移除":"");
        }
        booster(l.slot(col,BOOSTER),player.boosterId()!=null,available && focus==BOOSTER);
        var bar=l.bar(col);
        boolean ready=self?LaunchClient.waiting():player.ready();
        hot=available && focus==READY;
        fill(bar,ready?GOLD:hot?0xff6b5625:0xff151b21);
        if(!ready)stripe(bar,self?0x67cda820:0x485b666c);
        border(bar,self || ready?GOLD:0x89acc1c9);
        long ms=self?LaunchClient.undoRemaining():0;
        if(ms>0)g.fill(x,bar.bottom()-2,x+(int)(bar.w()*ms/ReadyWindow.UNDO_MS),bar.bottom(),DARK);
        String caption=self?(LaunchClient.assembled()?"等待队友 · B 取消":ms>0?"B   撤销准备":ready?"准备就绪":"B   准备就绪")
                :ready?"准备就绪":player.boarded()?"配置中":"等待登舱";
        center(caption,bar,ready?DARK:self?GOLD:WHITE);
    }

    private void boosterInfo(Crew crew,int selfRosterIdx,int selfDisplayCol,boolean modal) {
        var box=l.slot(selfDisplayCol,BOOSTER);
        var owner=crew.owner();
        boolean mine=owner!=null && owner.id().equals(crew.pilots().get(selfRosterIdx).id());
        int w=modal?206:187,h=modal?100:63;
        int x=modal?(l.width-w)/2:box.right()+w+13<l.width?box.right()+7:box.x()-w-7;
        int y=modal?l.height/2-50:box.cy()-h;
        if(modal)g.fill(0,0,l.width,l.height,0x9102070b);
        g.fill(x,y,x+w,y+h,0xfa0c1721);
        g.renderOutline(x,y,w,h,GOLD);
        booster(new Box(x+6,y+5,19,19),true,false);
        label("强化资源   /   生命强化",x+30,y+10,w-34,GOLD);
        label("全队受到的伤害降低 10%",x+10,y+28,w-20,WHITE);
        label(owner==null?"全队限一份":"已装备   "+owner.name(),x+10,y+44,w-20,DIM);
        if(modal){
            var choose=l.chooseBooster();
            boolean taken=owner!=null && !mine;
            fill(choose,taken?0xff334855:choose.contains(mx,my)?WHITE:GOLD);
            center(taken?"已由队友装备   /   返回":mine?"清空强化资源":"装备生命强化",choose,taken?WHITE:DARK);
        }
    }

    void render(Crew crew,int self,int[] slots,int focus,boolean detail,boolean modal,String error) {
        int x=l.first,y=l.top-24;
        g.fill(x,y,x+88,y+17,0xe212181d);
        g.renderOutline(x,y,88,17,GOLD);
        label("02   武装配置",x+8,y+4,75,GOLD);
        label(LaunchClient.title(),x+98,y+4,l.width-2*x-99,WHITE);
        var grants=grants(crew.template());
        int[] order=com.myhd2.hd2mission.launch.SquadColors.displayOrder(crew.pilots().size(),self);
        for(int col=0;col<4;col++) {
            var bar=l.bar(col);
            if(col<order.length) {
                int rosterIdx=order[col];
                pilot(col,rosterIdx,crew.pilots().get(rosterIdx),rosterIdx==self,slots,focus,detail,grants);
            } else {
                fill(bar,0xd510171d);
                stripe(bar,0x555d6970);
                center("空槽",bar,WHITE);
            }
        }
        g.pose().pushPose();
        g.pose().translate(0,0,250);
        try {
            g.fill(0,l.height-22,l.width,l.height,0xee05090e);
            String esc=LaunchClient.follower()?"Esc   退出":"Esc   重选落点";
            if(LaunchClient.waiting())esc=LaunchClient.assembled()?"B   取消准备":"正在确认";
            label(esc,x,l.height-15,108,WHITE);
            String actions="B   准备就绪      Tab   "+(detail?"查看角色":"切换详情")+"      ← →   选择      Enter   确认";
            label(actions,l.width-x-font.width(actions),l.height-15,l.width-2*x-112,WHITE);
            String line=!error.isEmpty()?error:LaunchClient.editing()?"正在同步配装…":hint;
            if(!line.isEmpty()){
                int w=Math.min(l.width-2*x,font.width(line)+16);
                g.fill(x,l.bottom+3,x+w,l.bottom+17,0xef07111a);
                label(line,x+6,l.bottom+6,w-12,error.isEmpty()?WHITE:GOLD);
            }
            if(modal || focus==BOOSTER)boosterInfo(crew,self,0,modal);
        } finally {g.pose().popPose();}
    }
}
