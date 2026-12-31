package com.myhd2.hd2mission.client.launch;

import com.myhd2.hd2mission.launch.LaunchManifest;
import com.myhd2.hd2mission.launch.Equipment;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import com.myhd2.hd2mission.launch.DeckParty;
import static com.myhd2.hd2mission.client.launch.LoadoutGeometry.*;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import org.lwjgl.glfw.GLFW;
import java.util.*;

final class LoadoutScreen extends Screen {
    private static final int GOLD=0xffffd64e, WHITE=0xffeff9ff, MUTED=0xff99b3bc;
    private static final String[] NAMES={
            "轨道精准打击","轨道380mm高爆弹幕","轨道凝固汽油弹火力网",
            "AC-8 机炮","APW-1 反器材步枪","EAT-411 荡平者",
            "GL-21 榴弹发射器","GR-8 无后坐力炮","LAS-98 激光大炮",
            "M-1000 重装机枪","M-105 盟友","MG-206 重机枪",
            "MGX-42 子弹风暴","PLAS-45 纪元","LAS-99 类星体",
            "RS-422 磁轨炮","RL-77 空爆火箭弹","S-11 矛枪",
            "BP-6「蜂巢」补给背包"};
    private static final String[] LABELS={
            "精准打击","380mm 高爆","凝固汽油弹",
            "AC-8 机炮","APW-1 反器材","EAT-411 荡平者",
            "GL-21 榴弹","GR-8 无后坐力","LAS-98 激光炮",
            "M-1000 重机枪","M-105 盟友","MG-206 重机枪",
            "MGX-42 子弹风暴","PLAS-45 纪元","LAS-99 类星体",
            "RS-422 磁轨炮","RL-77 空爆","S-11 矛枪",
            "蜂巢背包"};

    static String shortName(int index){return LABELS[index];}
    static String fullName(int index){return NAMES[index];}
    private final int[] slots={-1,-1,-1,-1};
    private final float[] portraitYaw=new float[4];
    private long lastFrame;
    private int editing=-1,lastSlot,scroll,keyboard=-1,listFocus=-1;
    private long slideAt,noticeUntil;
    private String error="";
    private boolean modal,details;
    private int left,top,w,h;
    private LoadoutGeometry layout;
    private final EquipmentPanel equipment;
    LoadoutScreen(List<Equipment.Choice> choices) {
        super(Component.literal("出击准备"));
        equipment=new EquipmentPanel(choices);
        equipment.connect(false);
    }
    @Override public boolean isPauseScreen() { return false; }
    @Override public boolean shouldCloseOnEsc() { return false; }

    static double reserve(int width) {
        // Keep the four hatches visible beside a solo pilot. Center the camera for shared columns.
        var crew=LaunchClient.roster();
        if(crew!=null && crew.pilots().size()>1)return 0;
        int w=Math.clamp(width/3,144,192);
        return Math.min(.48,(Math.clamp(width/42,7,20)+w+4.0)/width);
    }
    @Override protected void init() {
        layout=new LoadoutGeometry(width,height);
        w=222;
        h=Math.min(layout.height-26,356);
        left=(layout.width-w)/2;
        top=(layout.height-h)/2;
    }
    private void scissor(GuiGraphics g,int x,int y,int right,int bottom){
        // In 1.21.1 scissor bounds are untransformed GUI coordinates.
        float s=layout.scale;
        g.enableScissor(Math.round(x*s),Math.round(y*s),Math.round(right*s),Math.round(bottom*s));
    }
    private static final int ROW_STEP = 34;
    private int listTop() { return top + 30; }
    private int listBottom() { return top + h - 28; }
    private int visibleCount() { return Math.max(1, (listBottom() - listTop()) / ROW_STEP); }
    private int availableCount() {
        int c = 0;
        for (int i = 0; i < NAMES.length; i++) if (LaunchClient.available(i)) c++;
        return c;
    }
    private int maxScroll() { return Math.max(0, availableCount() - visibleCount()); }
    private int row(int n) { return listTop() + (n - scroll) * ROW_STEP; }
    private int used(int choice) {
        for(int i=0;i<4;i++) if(slots[i]==choice) return i;
        return -1;
    }
    static void icon(GuiGraphics g,int id,int x,int y,int side,boolean gray) {
        var tex=ResourceLocation.fromNamespaceAndPath("hd2weapons","textures/gui/stratagem/"+
                LaunchManifest.OPTIONS.get(id).substring("hd2weapons:".length())+(gray?"_gray":"")+".png");
        CrewCards.icon(g,tex,x,y,side,0xffffffff);
    }
    private static double ease(long start) {
        double t=Math.clamp((Util.getMillis()-start)/235.0,0,1);
        return 1-Math.pow(1-t,3);
    }

    private int self(){
        var crew=LaunchClient.roster();
        return crew==null || minecraft.player==null ? -1 : crew.index(minecraft.player.getUUID());
    }

    @Override public void render(GuiGraphics g,int mx,int my,float partial) {
        LaunchClient.overlay(g);
        if (LaunchClient.picking())return;
        if (equipment.open()) {
            equipment.render(g,font,width,height,mx,my);
            return;
        }
        int self=self();
        if(self<0) {
            g.drawCenteredString(font,"等待小队配装同步…",width/2,height-24,WHITE);
            return;
        }
        mx=layout.cursor(mx);
        my=layout.cursor(my);
        // Local player's card is ALWAYS rendered in column 0 (leftmost).
        int focus=keyboard<0?layout.hot(0,mx,my):keyboard;
        long now=Util.getMillis();
        if(now>noticeUntil)error="";
        double blend=1-Math.exp(-Math.clamp(now-lastFrame,0L,80L)/90.0);
        lastFrame=now;
        for(int i=0;i<4;i++){
            var box=layout.portrait(i);
            float target=!modal && editing<0 && box.contains(mx,my)?(mx-box.cx())*270f/box.w():0;
            portraitYaw[i]+=(float)((target-portraitYaw[i])*blend);
        }
        g.pose().pushPose();
        try {
            g.pose().scale(layout.scale,layout.scale,1);
            new CrewCards(g,font,layout,mx,my,portraitYaw).render(LaunchClient.roster(),self,slots,focus,details,modal,error);
            if(editing>=0 || slideAt!=0 && ease(slideAt)<1)drawChoices(g,mx,my);
        } finally {g.pose().popPose();}
    }
    private void drawChoices(GuiGraphics g,int mx,int my) {
        int r=left+w,b=top+h;
        double progress=editing<0 ? 1-ease(slideAt) : ease(slideAt);
        scissor(g,left,top,r,b);
        g.pose().pushPose();
        g.pose().translate(0,(float)((1-progress)*h),320);
        g.fill(left,top,r,b,0xfe091923);
        g.fill(left,top,r,top+2,GOLD);
        g.drawString(font,"选择战备",left+8,top+12,WHITE,false);
        g.drawString(font,"0"+(lastSlot+1)+" / 04",r-45,top+12,GOLD,false);
        int lt = listTop(), lb = listBottom();
        scroll = Math.clamp(scroll, 0, maxScroll());
        scissor(g,left,lt,r,lb);
        int n = 0;
        for (int i = 0; i < NAMES.length; i++) {
            if (!LaunchClient.available(i)) continue;
            int y = row(n++), rh = ROW_STEP - 4;
            if (y + rh < lt || y > lb) continue;
            int at = used(i);
            boolean disabled = at >= 0 && at != editing;
            boolean hit = !disabled && (listFocus>=0 ? listFocus==n-1
                    : my>=lt && my<lb && mx>=left+6 && mx<r-8 && my>=y && my<y+rh);
            g.fill(left + 6, y, r - 8, y + rh, hit ? 0x885c5123 : 0xa91c313e);
            g.fill(left + 6, y, left + 8, y + rh, hit ? GOLD : i < 3 ? 0xffc86442 : 0xff45acc8);
            int iconSize = Math.min(rh - 4, 24);
            icon(g, i, left + 10, y + (rh - iconSize) / 2, iconSize, disabled);
            int x = left + iconSize + 15;
            g.drawString(font, font.plainSubstrByWidth(NAMES[i], r - x - 11), x, y + rh / 2 - 9, disabled ? MUTED : WHITE, false);
            String sub = at >= 0 ? "已装备 / 0" + (at + 1)
                    : i < 3 ? "轨道支援"
                    : "hd2weapons:bp6_hive".equals(LaunchManifest.OPTIONS.get(i)) ? "支援背包 · 6 盒补给" : "支援武器";
            g.drawString(font, sub, x, y + rh / 2 + 2, at < 0 ? MUTED : GOLD, false);
        }
        g.disableScissor();
        int total = availableCount(), vis = visibleCount();
        if (total > vis) {
            int trackH = lb - lt;
            int barH = Math.max(16, trackH * vis / total);
            int barY = lt + (trackH - barH) * scroll / Math.max(1, total - vis);
            g.fill(r - 5, lt, r - 3, lb, 0x33405560);
            g.fill(r - 5, barY, r - 3, barY + barH, GOLD);
        }
        g.drawString(font,"清空此槽",left+9,b-20,GOLD,false);
        g.drawString(font,"Esc 返回",r-51,b-20,MUTED,false);
        g.pose().popPose();
        g.disableScissor();
    }

    private void configure() {
        error="";
        slideAt=0;
        equipment.show();
    }
    @Override public void mouseMoved(double x,double y) {
        keyboard=listFocus=-1;
        equipment.mouseMoved();
    }
    @Override public boolean mouseScrolled(double x,double y,double dx,double dy) {
        if (equipment.open() && dy!=0) equipment.turn(dy<0?1:-1);
        else if (editing>=0 && dy!=0) {
            listFocus=-1;
            scroll=Math.clamp(scroll+(dy<0?1:-1),0,maxScroll());
        }
        return true;
    }
    private List<String> selected() {
        return Arrays.stream(slots).mapToObj(i->i<0?LaunchManifest.EMPTY:LaunchManifest.OPTIONS.get(i)).toList();
    }
    private void slide(int index) {
        if(index>=0)lastSlot=index;
        editing=index;
        listFocus=-1;
        slideAt=Util.getMillis();
    }
    private void select(int slot,int value){
        if(value>=0 && (used(value)>=0 && used(value)!=slot || !LaunchClient.available(value)))return;
        slots[slot]=value;
        if(editing>=0)slide(-1);
        LaunchClient.edit(selected(),LaunchClient.booster());
    }
    private void changeBooster(){
        modal=false;
        var crew=LaunchClient.roster();
        if(crew==null || LaunchClient.editing() || LaunchClient.waiting())return;
        if(crew.owner()!=null && LaunchClient.booster()==null){
            notice(crew.owner().name()+" 已装备生命强化，全队共享");
            return;
        }
        LaunchClient.edit(selected(),LaunchClient.booster()==null?DeckParty.VITALITY:null);
    }
    private void activate(int action,boolean clear){
        if(action==READY && !clear){toggleReady();return;}
        if(LaunchClient.editing() || LaunchClient.waiting())return;
        if(action==GEAR && !clear)configure();
        else if(action==BOOSTER) {
            if(!clear)modal=true;
            else if(LaunchClient.booster()!=null)changeBooster();
        } else if(action>=0 && action<4) {
            if(clear)select(action,-1);
            else slide(action);
        }
    }
    @Override public boolean mouseClicked(double x,double y,int button) {
        if(button>1)return true;
        if(LaunchClient.picking()){
            if(button==0)LaunchClient.choose(x,y);
            else if(button==1)LaunchClient.clearRecommendation();
            return true;
        }
        if(equipment.open()){
            equipment.click((int)x-EquipmentPanel.left(width),(int)y-EquipmentPanel.top(height),button);
            return true;
        }
        int self=self();
        if(self<0)return true;
        int mx=layout.cursor(x),my=layout.cursor(y);
        keyboard=listFocus=-1;
        error="";
        if(modal){
            if(button==0 && layout.chooseBooster().contains(mx,my))changeBooster();
            else modal=false;
        } else if(editing<0){
            activate(layout.hot(0,mx,my),button==1);
        } else if(button==1 || mx<left || mx>=left+w || my<top || my>=top+h)slide(-1);
        else if(ease(slideAt)>=.98) {
            if(my>=top+h-28) {
                if(mx<left+w/2)select(editing,-1);
                else slide(-1);
            } else if(my>=listTop() && my<listBottom() && mx>=left+6 && mx<left+w-8) {
                int n=0;
                for(int i=0;i<NAMES.length;i++)if(LaunchClient.available(i)){
                    int y0=row(n++);
                    if(my>=y0 && my<y0+ROW_STEP-4){select(editing,i);break;}
                }
            }
        }
        return true;
    }
    private int option(int row){
        for(int i=0;i<NAMES.length;i++)if(LaunchClient.available(i) && row--==0)return i;
        return -1;
    }
    private void moveList(int dir) {
        int count=availableCount();
        if(count==0)return;
        if(listFocus<0)listFocus=dir>0?-1:0;
        for(int n=0;n<count;n++){
            listFocus=Math.floorMod(listFocus+dir,count);
            int existing=used(option(listFocus));
            if(existing<0 || existing==editing)break;
        }
        scroll=Math.clamp(scroll,Math.max(0,listFocus-visibleCount()+1),Math.min(listFocus,maxScroll()));
    }
    @Override public boolean keyPressed(int key,int scan,int modifiers) {
        boolean enter=key==GLFW.GLFW_KEY_ENTER || key==GLFW.GLFW_KEY_KP_ENTER || key==GLFW.GLFW_KEY_SPACE;
        boolean clear=key==GLFW.GLFW_KEY_DELETE || key==GLFW.GLFW_KEY_BACKSPACE;
        if(equipment.open()){
            equipment.key(key);
            return true;
        }
        if(LaunchClient.picking() || self()<0){
            if(key==GLFW.GLFW_KEY_ESCAPE)LaunchClient.cancel();
            return true;
        }
        if(modal){
            if(enter)changeBooster();
            else if(key==GLFW.GLFW_KEY_ESCAPE)modal=false;
            return true;
        }
        if(editing>=0) {
            if(key==GLFW.GLFW_KEY_ESCAPE)slide(-1);
            else if(clear)select(editing,-1);
            else if(key==GLFW.GLFW_KEY_UP || key==GLFW.GLFW_KEY_DOWN)moveList(key==GLFW.GLFW_KEY_UP?-1:1);
            else if(enter && listFocus>=0)select(editing,option(listFocus));
            return true;
        }
        if(key==GLFW.GLFW_KEY_TAB){details=!details;return true;}
        if(LaunchClient.waiting())return true;
        if(key==GLFW.GLFW_KEY_ESCAPE) {
            if(LaunchClient.follower()){LaunchClient.cancel();return true;}
            if(LaunchClient.editing()){notice("正在同步配装，请稍候");return true;}
            if(LaunchClient.booster()!=null)LaunchClient.edit(selected(),null);
            LaunchClient.reselect();
            error="";
            slideAt=0;
            keyboard=-1;
        } else if(key==GLFW.GLFW_KEY_R)activate(GEAR,false);
        else if(key==GLFW.GLFW_KEY_LEFT || key==GLFW.GLFW_KEY_RIGHT) {
            boolean right=key==GLFW.GLFW_KEY_RIGHT;
            keyboard=keyboard<0 || keyboard>BOOSTER ? (right?0:BOOSTER):Math.floorMod(keyboard+(right?1:-1),5);
        } else if(key==GLFW.GLFW_KEY_UP)keyboard=keyboard==READY?lastSlot:GEAR;
        else if(key==GLFW.GLFW_KEY_DOWN)keyboard=keyboard==GEAR?lastSlot:READY;
        else if(enter || clear)activate(keyboard,clear);
        return true;
    }
    void toggleReady() {
        if(LaunchClient.waiting()){LaunchClient.undoReady();return;}
        if(LaunchClient.picking() || editing>=0 || equipment.open() || modal || self()<0)return;
        if(LaunchClient.editing()){notice("正在同步配装，请稍候");return;}
        if(com.myhd2.hd2mission.client.armory.ArmoryClient.pending()){notice("请等待装备保存完成");return;}
        equipment.restore(com.myhd2.hd2mission.client.armory.ArmoryClient.self());
        String missing=equipment.requirement();
        if(!missing.isEmpty()){notice("按 R · "+missing);return;}
        error="";
        LaunchClient.ready(selected(),equipment.selected(),equipment.grenade());
    }
    void notice(String why){
        error=why;
        noticeUntil=Util.getMillis()+4000;
    }
    void denied(String why,List<Equipment.Choice> choices) {
        equipment.refresh(choices);
        notice(why);
        for(int i=0;i<4;i++)if(slots[i]>=0 && !LaunchClient.available(slots[i]))slots[i]=-1;
    }
}
