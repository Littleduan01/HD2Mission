package com.myhd2.hd2mission.client.launch;

import com.myhd2.hd2mission.launch.Equipment;
import com.myhd2.hd2mission.grenade.GrenadeType;
import com.myhd2.hd2mission.grenade.MissionGrenades;
import com.myhd2.hd2weapons.data.LoadoutItems;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import org.lwjgl.glfw.GLFW;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import com.myhd2.hd2mission.armory.Outfit;
import com.myhd2.hd2mission.client.armory.ArmoryClient;
import com.myhd2.hd2mission.client.armory.LocalAppearance;

/** Modal within the boarding screen so the drop and stratagem choices survive navigation. */
final class EquipmentPanel {
    private static final int GOLD=0xffffd64e, WHITE=0xffeff9ff, MUTED=0xff91a7b2;
    private static final int W=294, H=218, PER_PAGE=12;
    private static final String[] LABELS={"头盔","护甲","披风","主手","副手","手雷"};
    private final Map<String,ItemStack> icons=new HashMap<>();
    private List<Equipment.Choice> choices, options=List.of();
    private Equipment.Choice primary, secondary;
    /** Carried grenade token. Only one type is issued, so the slot always holds a value. */
    private String grenade=GrenadeType.FRAG.token();
    private static final List<Equipment.Choice> GRENADES=List.of(
            new Equipment.Choice(GrenadeType.FRAG.token(),"破片手雷",false),
            new Equipment.Choice(GrenadeType.IMPACT.token(),"冲击手雷",false));
    private boolean open,connected,station,recovery,appearance;
    private String primaryHint="",secondaryHint="";
    void recover(){recovery=true;}
    boolean overview(){return slot<0;}
    String requirement(){
        if(primary==null && secondary==null)return "请选齐主手和副手";
        if(primary==null)return "请选择主手";
        if(secondary==null)return "请选择副手";
        if(stack(primary).isEmpty())return "主手缺少本地资源，请重选";
        if(stack(secondary).isEmpty())return "副手缺少本地资源，请重选";
        return "";
    }
    private static final String[][] VALUES={{"basic","scout"},{"basic","scout"},{"gold","green","none"}};
    private static final String[][] TITLES={{"堡垒 · 全罩","苔影 · 窄镜"},{"堡垒 · 标准","苔影 · 侦察"},{"昼星","林隙","不穿披风"}};
    private static final String[][] DETAILS={{"全封闭面罩  /  无属性","侧置传感器  /  无属性"},
        {"护甲 12  ·  韧性 2  ·  移速 100%","护甲 8  ·  移速 110%  ·  耐力恢复 120%"},
        {"黑金织纹  /  无属性","深绿织纹  /  无属性","隐藏披风  /  无属性"}};

    void connect(boolean station) {
        this.station=station;
        connected=true;
        restore(ArmoryClient.self());
    }
    void restore(Outfit o) {
        if(o==null)return;
        primary=choices.stream().filter(c->c.primary() && c.id().equals(o.primary())).findFirst().orElse(null);
        secondary=choices.stream().filter(c->!c.primary() && c.id().equals(o.secondary())).findFirst().orElse(null);
        if(GrenadeType.parse(o.grenade())!=null)grenade=o.grenade();
        primaryHint=primary==null && !"-".equals(o.primary())?"已下架，请重选":"";
        secondaryHint=secondary==null && !"-".equals(o.secondary())?"已下架，请重选":"";
    }
    private static int pick(Outfit o,int i) {
        String id=i==0?o.helmet():i==1?o.armor():o.cape();
        return Math.max(0,List.of(VALUES[i]).indexOf(id));
    }
    private void change(int index) {
        var o=ArmoryClient.self();
        if(o==null || ArmoryClient.pending())return;
        String v=slot<3?VALUES[slot][index]:slot==5?options.get(index).id():"";
        ArmoryClient.save(new Outfit(slot==0?v:o.helmet(),slot==1?v:o.armor(),slot==2?v:o.cape(),
                primary==null?"-":primary.id(),secondary==null?"-":secondary.id(),
                slot==5?v:grenade));
    }
    private static void symbol(GuiGraphics g,int x,int y,int slot,int n) {
        int metal=n==0?0xff52657a:0xff54785e, gold=n==0?GOLD:0xfface4a8;
        if(slot==0) {
            g.fill(x-11,y-8,x+11,y+9,metal);
            g.fill(x-9,y-5,x+9,y+(n==0?3:0),0xff0c2129);
            g.fill(x-8,y-5,x+7,y-4,0xff77d2dc);
            g.fill(x-4,y+5,x+4,y+10,0xff14202b);
            g.fill(x-2,y-10,x+2,y-6,gold);
        } else if(slot==1) {
            g.fill(x-10,y-8,x+10,y+10,metal);
            g.fill(x-15,y-9,x-10,y,metal);g.fill(x+10,y-9,x+15,y,metal);
            g.fill(x-6,y-10,x+6,y-6,0xff112229);
            g.fill(x-8,y-2,x+8,y,gold);g.fill(x-9,y+6,x+9,y+8,0xff17252b);
        } else if(n!=2) {
            g.fill(x-9,y-10,x+9,y+10,n==0?0xff10171f:0xff204433);
            g.fill(x-9,y+8,x+9,y+10,gold);g.fill(x-2,y-5,x+2,y+4,gold);
            g.fill(x-5,y-3,x+5,y-1,gold);
        } else g.fill(x-6,y,x+6,y+1,MUTED);
    }
    private int slot=-1, page, focus=-1;

    EquipmentPanel(List<Equipment.Choice> choices) { refresh(choices); }

    void refresh(List<Equipment.Choice> choices) {
        focus=-1;
        this.choices=choices;
        if (primary!=null && !choices.contains(primary)) primary=null;
        if (secondary!=null && !choices.contains(secondary)) secondary=null;
        if(slot>=3) {
            options=slot==5 ? GRENADES : choices.stream().filter(c -> c.primary()==(slot==3)).toList();
            page=Math.min(page,pages()-1);
        }
        icons.clear();
    }

    Equipment selected() {
        return primary==null || secondary==null ? null : new Equipment(primary.id(),secondary.id());
    }

    String grenade(){return grenade;}

    private Equipment.Choice grenadeChoice(){
        return GRENADES.stream().filter(c->c.id().equals(grenade)).findFirst().orElse(GRENADES.getFirst());
    }

    boolean open() { return open; }
    boolean previewing() { return appearance; }
    void show() { open=true;focus=-1; }
    void back() {
        focus=-1;
        if (appearance) { appearance=false; LocalAppearance.cancel(); return; }
        if (slot<0) open=false;
        else slot=-1;
    }

    private int pages() { return Math.max(1,(options.size()+PER_PAGE-1)/PER_PAGE); }
    void turn(int delta) {
        if (appearance) LocalAppearance.select(delta);
        else page=Math.clamp(page+delta,0,pages()-1);
        focus=-1;
    }

    void mouseMoved(){focus=-1;}
    /** Same slot hitboxes and save/validation path for controller-style keyboard navigation. */
    void key(int code) {
        if(code==GLFW.GLFW_KEY_ESCAPE){back();return;}
        if(appearance){
            if(code==GLFW.GLFW_KEY_LEFT)turn(-1);
            if(code==GLFW.GLFW_KEY_RIGHT)turn(1);
            if(code==GLFW.GLFW_KEY_ENTER && LocalAppearance.apply())appearance=false;
            return;
        }
        if(station && slot==1 && code==GLFW.GLFW_KEY_T){click(120,153,0);return;}
        if(slot>=3 && (code==GLFW.GLFW_KEY_PAGE_UP || code==GLFW.GLFW_KEY_PAGE_DOWN)){
            turn(code==GLFW.GLFW_KEY_PAGE_UP?-1:1);
            return;
        }
        int min=slot<0 && !connected?3:0;
        int limit=slot<0?6:slot<3?VALUES[slot].length:options.size();
        if(limit<=min)return;
        if(code==GLFW.GLFW_KEY_ENTER || code==GLFW.GLFW_KEY_KP_ENTER || code==GLFW.GLFW_KEY_SPACE){
            if(focus<0)focus=slot>=3?page*PER_PAGE:min;
            int n=focus,previous=slot;
            if(slot<0)click(54+n%3*93,68+n/3*79,0);
            else if(slot<3)click(145,56+n*51,0);
            else click(72+n%2*139,42+n%PER_PAGE/2*26,0);
            if(previous>=0 && slot<0)focus=previous;
            return;
        }
        int row=slot<0?3:slot<3?1:2;
        int delta=switch(code) {
            case GLFW.GLFW_KEY_RIGHT -> 1;
            case GLFW.GLFW_KEY_LEFT -> -1;
            case GLFW.GLFW_KEY_DOWN -> row;
            case GLFW.GLFW_KEY_UP -> -row;
            default -> 0;
        };
        if(delta==0)return;
        if(focus<0)focus=slot>=3?page*PER_PAGE:min;
        else focus=min+Math.floorMod(focus-min+delta,limit-min);
        if(slot>=3)page=focus/PER_PAGE;
    }

    private static boolean inside(int x,int y,int left,int top,int w,int h) {
        return x>=left && x<left+w && y>=top && y<top+h;
    }

    // Coordinates are relative to the panel. The grid and the list share the same click geometry.
    private int hit(int x,int y) {
        if (slot<0) {
            for (int i=connected?0:3;i<=5;i++) if (inside(x,y,10+i%3*93,31+i/3*79,88,74)) return i;
        } else if(slot<3) {
            for(int i=0;i<VALUES[slot].length;i++)if(inside(x,y,10,33+i*51,274,46))return i;
        } else {
            for (int i=0;i<PER_PAGE && page*PER_PAGE+i<options.size();i++) {
                if (inside(x,y,10+i%2*139,31+i/2*26,135,23)) return page*PER_PAGE+i;
            }
        }
        return -1;
    }

    void click(int x,int y,int button) {
        focus=-1;
        if (appearance) {
            if(button==1 || inside(x,y,10,188,62,22)) back();
            else if(inside(x,y,78,188,116,22)){LocalAppearance.disable();appearance=false;}
            else if(inside(x,y,200,188,84,22) && LocalAppearance.apply())appearance=false;
            else if(inside(x,y,149,123,20,20)) turn(-1);
            else if(inside(x,y,264,123,20,20)) turn(1);
            return;
        }
        if(station && slot==1 && button==0 && inside(x,y,10,137,274,42)){
            appearance=true;
            LocalAppearance.open();
            return;
        }
        if (button==1 || inside(x,y,8,191,80,22)) { back(); return; }
        if(connected && (ArmoryClient.pending() || ArmoryClient.self()==null))return;
        int index=hit(x,y);
        if (slot<0) {
            if (index<0) return;
            slot=index;
            if(slot<3){options=List.of();page=0;return;}
            if(slot==5){options=GRENADES;page=0;return;}
            options=choices.stream().filter(c -> c.primary()==(slot==3)).toList();
            var current=slot==3?primary:secondary;
            int selected=current==null ? -1 : options.indexOf(current);
            page=Math.max(0,selected)/PER_PAGE;
        } else if (index>=0) {
            if (slot<3){ change(index);back();return; }
            if((connected || recovery) && stack(options.get(index)).isEmpty())return;
            if (slot==3) primary=options.get(index);
            else if (slot==4) secondary=options.get(index);
            else grenade=options.get(index).id();
            if(connected) change(index);
            back();
        } else if (inside(x,y,175,191,48,22)) turn(-1);
        else if (inside(x,y,236,191,48,22)) turn(1);
    }

    private ItemStack stack(Equipment.Choice item) {
        return icons.computeIfAbsent(item.id(), id -> {
            var type=GrenadeType.parse(id);
            return type==null ? LoadoutItems.create(ResourceLocation.parse(id)) : new ItemStack(MissionGrenades.item(type));
        });
    }
    private boolean icon(GuiGraphics g,Equipment.Choice choice,int x,int y) {
        var stack=stack(choice);
        if(stack.isEmpty()) {
            g.drawString(net.minecraft.client.Minecraft.getInstance().font,"!",x+5,y+4,0xffff8050,false);
            return false;
        }
        g.renderItem(stack,x,y);
        return true;
    }

    static int left(int width) { return (width-W)/2; }
    static int top(int height) { return (height-H)/2; }

    void render(GuiGraphics g,Font font,int width,int height,int mx,int my) {
        int x=left(width),y=top(height);
        mx-=x;
        my-=y;
        var o=connected?ArmoryClient.self():null;
        if(appearance && o!=null) {
            AppearancePanel.render(g,font,width,height,mx,my,o,TITLES[1][pick(o,1)],DETAILS[1][pick(o,1)]);
            return;
        }
        if(o!=null && !ArmoryClient.pending())restore(o);
        int hover=focus>=0?focus:hit(mx,my);
        g.fill(0,0,width,height,0x9903070b);
        g.pose().pushPose();
        g.pose().translate(x,y,0);
        g.fill(0,0,W,H,0xfa091923);
        g.fill(0,0,W,2,GOLD);
        g.drawString(font,slot<0?(recovery?"本局装备补选":station?"舰载军械库":"配置装备"):"选择"+LABELS[slot],11,12,WHITE,false);
        String status=slot<0?((primary==null?0:1)+(secondary==null?0:1))+" / 2":(page+1)+" / "+pages();
        if(slot>=0 && slot<3)status="外观";
        if(connected && !ArmoryClient.status().isEmpty())status=font.plainSubstrByWidth(ArmoryClient.status(),170);
        g.drawString(font,status,W-11-font.width(status),12,GOLD,false);
        if (slot<0) {
            for (int i=0;i<6;i++) {
                int a=10+i%3*93,b=31+i/3*79;
                boolean active=i>=3 || (i<3 && o!=null);
                var item=i==3 ? primary : i==4 ? secondary : i==5 ? grenadeChoice() : null;
                g.fill(a,b,a+88,b+74,hover==i?0xff51482a:active?0xff1c333f:0xff12242f);
                g.renderOutline(a,b,88,74,hover==i || item!=null?GOLD:active?0xff7095a2:0xff2d414c);
                g.drawCenteredString(font,LABELS[i],a+44,b+8,active?WHITE:MUTED);
                if (!active) { g.drawCenteredString(font,i==5?"未开放":"沿用预设",a+44,b+35,MUTED); continue; }
                if(i<3) {
                    int n=pick(o,i);
                    symbol(g,a+44,b+34,i,n);
                    g.drawCenteredString(font,TITLES[i][n],a+44,b+55,GOLD);
                    continue;
                }
                if (item==null) {
                    g.drawCenteredString(font,"+",a+44,b+33,GOLD);
                    String hint=i==3?primaryHint:secondaryHint;
                    g.drawCenteredString(font,hint.isEmpty()?"空位 · 点击选择":hint,a+44,b+55,hint.isEmpty()?MUTED:0xffff8050);
                } else {
                    g.pose().pushPose();
                    g.pose().translate(a+30,b+22,0);
                    g.pose().scale(1.75f,1.75f,1);
                    boolean available=icon(g,item,0,0);
                    g.pose().popPose();
                    g.drawCenteredString(font,available?font.plainSubstrByWidth(item.label(),80):"本地资源缺失",a+44,b+55,available?WHITE:0xffff8050);
                }
            }
        } else if(slot<3) {
            for(int i=0;i<VALUES[slot].length;i++){
                int t=33+i*51;
                boolean active=o!=null && i==pick(o,slot);
                g.fill(10,t,284,t+46,hover==i?0xff51482a:0xff1c333f);
                if(active)g.renderOutline(10,t,274,46,GOLD);
                symbol(g,35,t+23,slot,i);
                g.drawString(font,TITLES[slot][i],61,t+10,active?GOLD:WHITE,false);
                if(active)g.drawString(font,"已穿戴",244,t+10,GOLD,false);
                g.drawString(font,DETAILS[slot][i],61,t+27,MUTED,false);
            }
            if (station && slot==1) {
                boolean over=inside(mx,my,10,137,274,42);
                g.fill(10,137,284,179,over?0xff51482a:0xff18343e);
                g.renderOutline(10,137,274,42,over?GOLD:0xff518693);
                g.drawString(font,"[ T ]  外观幻化",20,145,GOLD,false);
                g.drawString(font,font.plainSubstrByWidth("本地外观 · "+LocalAppearance.current(),157),119,145,WHITE,false);
                g.drawString(font,"仅自己可见，实际装备属性不变",20,162,MUTED,false);
            }
        } else {
            if (options.isEmpty()) g.drawCenteredString(font,"暂无可用装备",W/2,H/2,MUTED);
            for (int i=0;i<PER_PAGE && page*PER_PAGE+i<options.size();i++) {
                int index=page*PER_PAGE+i;
                var item=options.get(index);
                int a=10+i%2*139,b=31+i/2*26;
                boolean selected=slot==5 ? item.id().equals(grenade) : (item.equals(primary) || item.equals(secondary));
                g.fill(a,b,a+135,b+23,hover==index?0xff51482a:0xff1c333f);
                if (selected) g.renderOutline(a,b,135,23,GOLD);
                boolean present=icon(g,item,a+5,b+3);
                String text=present?item.label():"缺资源 · "+item.label();
                g.drawString(font,font.plainSubstrByWidth(text,106),a+25,b+7,!present?0xffff8050:selected?GOLD:WHITE,false);
            }
            if (pages()>1) {
                g.drawCenteredString(font,"< 上一页",199,198,page>0?GOLD:MUTED);
                g.drawCenteredString(font,"下一页 >",260,198,page+1<pages()?GOLD:MUTED);
            }
        }
        g.drawString(font,slot<0?(recovery?"Esc  退出":station?"Esc  退出军械库":"Esc  返回战备"):"Esc  返回装备",11,198,WHITE,false);
        if(recovery && slot<0)g.drawString(font,"B  确认",242,198,GOLD,false);
        g.pose().popPose();
        if (hover>=0 && (slot>=3 || slot<0 && hover>=3)) {
            var item=slot>=0 ? options.get(hover) : hover==3 ? primary : hover==4 ? secondary : grenadeChoice();
            if (item!=null && font.width(item.label())>(slot>=0 ? 106 : 80))
                g.renderTooltip(font,Component.literal(item.label()),mx+x,my+y);
        }
    }
}
