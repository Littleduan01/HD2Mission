package com.myhd2.hd2mission.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.client.medic.*;
import com.myhd2.hd2mission.field.FieldKit;
import com.myhd2.hd2mission.field.FieldHud;
import static net.neoforged.neoforge.client.gui.VanillaGuiLayers.*;
import com.myhd2.hd2mission.field.TacticalMap.*;
import com.myhd2.hd2mission.network.TacticalPayload;
import com.myhd2.hd2mission.network.TacticalPayload.Snapshot;
import com.myhd2.hd2weapons.data.*;
import com.myhd2.hd2weapons.stratagem.client.StratagemClient;
import com.myhd2.hd2weapons.stratagem.client.StratagemClientState;
import net.minecraft.client.*;
import net.minecraft.client.gui.GuiGraphics;
import com.myhd2.hd2mission.field.WristMap;
import com.myhd2.hd2mission.network.WristPayload;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.HashMap;
import java.util.Map;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.*;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

@EventBusSubscriber(modid=HD2Mission.MOD_ID,value=Dist.CLIENT)
public final class TacticalClient {
    private TacticalClient(){}
    private static final int WHITE=0xffecf8ff,MINT=0xff7fffd7,GOLD=0xffffcf5b,RED=0xffff6259,BLUE=0xff55cfff;
    private static KeyMapping binding(String name,int key){
        return new KeyMapping("key.hd2mission.tactical_"+name,KeyConflictContext.IN_GAME,
                InputConstants.Type.KEYSYM,key,"key.categories.hd2mission.field");
    }
    private static final KeyMapping MAP=binding("map",GLFW.GLFW_KEY_TAB), HUD=binding("hud",GLFW.GLFW_KEY_UNKNOWN);
    private static Snapshot latest;
    private static int age;
    private static long sequence;
    private static boolean hidden;
    @SubscribeEvent public static void keys(RegisterKeyMappingsEvent e){e.register(MAP);e.register(HUD);}
    @SubscribeEvent public static void leave(ClientPlayerNetworkEvent.LoggingOut e){
        cursor=null;dragging=false;motions.clear();radarBlips.clear();radarTicks=0;
        if(com.myhd2.hd2mission.client.launch.LaunchClient.departing()
                || (e.getConnection()!=null && e.getConnection().isConnected())) {
            WristTerrain.leaveKeepCommitted();
        } else {
            WristTerrain.clear();
        }
        latest=null;sequence=0;ammo=null;currentSlot=-1;hotbar=0;
    }
    public static void accept(Snapshot data){
        if(latest!=null && latest.attempt().equals(data.attempt()) && latest.revision()>=data.revision())return;
        EchoModels.observe(latest,data);
        latest=data;age=0;
    }
    static View current(){
        var s=MedicClient.local();
        var mc=Minecraft.getInstance();
        return latest!=null && s!=null && s.attempt().equals(latest.attempt()) && mc.player!=null
                && mc.level!=null && mc.level.dimension().location().equals(s.world())
                && s.block()!=FieldKit.Block.LOCKED && mc.player.isAlive() && !mc.player.isSpectator()
                && mc.getCameraEntity()==mc.player && !mc.player.isPassenger() ? latest.view():null;
    }
    @SubscribeEvent public static void tick(ClientTickEvent.Post e){
        var mc=Minecraft.getInstance();
        if(mc.level==null || ++age>150)latest=null;
        sample(mc);
        boolean open=false;
        while(MAP.consumeClick())open=true;
        while(HUD.consumeClick())if(mc.screen==null && mc.isWindowActive())hidden=!hidden;
        updateMap(mc,open);
    }

    private static WristMap.Cursor cursor;
    private static int mapSlot,previousX,previousZ,clock;
    private static UUID boundAttempt;
    private static int boundLife;
    private static net.minecraft.resources.ResourceLocation heldGun;
    private static final Map<UUID,Motion> motions=new HashMap<>();
    private record Motion(int start,int last){}

    // 20-block wrist radar pulse wave & periodic enemy blip snapshot (no Entity references held).
    private static final double RADAR_RANGE=20.0D;
    private static final int RADAR_PERIOD_TICKS=36;
    private record RadarBlip(double x,double z){}
    private static final List<RadarBlip> radarBlips=new ArrayList<>();
    private static int radarTicks;

    private static boolean isRadarEnemy(LivingEntity e){
        if(!e.isAlive() || e.isSpectator() || e instanceof Player)return false;
        var key=BuiltInRegistries.ENTITY_TYPE.getKey(e.getType());
        return (key!=null && "hd2enemies".equals(key.getNamespace())) || e instanceof Enemy;
    }
    private static void refreshRadarBlips(Minecraft mc){
        radarBlips.clear();
        if(mc.level==null || mc.player==null)return;
        var p=mc.player;
        var box=p.getBoundingBox().inflate(RADAR_RANGE+2.0D,24.0D,RADAR_RANGE+2.0D);
        double maxSq=RADAR_RANGE*RADAR_RANGE;
        for(LivingEntity e:mc.level.getEntitiesOfClass(LivingEntity.class,box,TacticalClient::isRadarEnemy)){
            double dx=e.getX()-p.getX(),dz=e.getZ()-p.getZ();
            if(dx*dx+dz*dz<=maxSq){
                radarBlips.add(new RadarBlip(e.getX(),e.getZ()));
            }
        }
    }
    public static boolean reading(){return cursor!=null;}
    public static float wrist(UUID actor,float partial){
        Motion motion=motions.get(actor);
        if(motion==null || clock-motion.last>25)return 0;
        float x=Math.clamp((clock-motion.start+partial)/5f,0f,1f);
        return x*x*(3-2*x);
    }
    public static void observe(WristPayload packet){
        var state=MedicClient.local();
        if(state==null || !state.attempt().equals(packet.attempt()))return;
        if(packet.open()){
            var previous=motions.get(packet.actor());
            motions.put(packet.actor(),new Motion(previous==null?clock:previous.start,clock));
        }else motions.remove(packet.actor());
    }
    private static void pose(boolean open){
        var mc=Minecraft.getInstance();
        var s=MedicClient.local();
        if(s==null || mc.player==null || mc.getConnection()==null)return;
        var packet=new WristPayload(mc.player.getUUID(),s.attempt(),s.life(),open);
        observe(packet);
        PacketDistributor.sendToServer(packet);
    }
    public static void cancelMap(){
        dragging=false;
        radarBlips.clear();
        radarTicks=0;
        if(cursor!=null){
            cursor=null;heldGun=null;
            pose(false);
        }
    }
    private static boolean available(Minecraft mc){
        return current()!=null && mc.screen==null && mc.getOverlay()==null && mc.isWindowActive()
                && mc.mouseHandler.isMouseGrabbed() && !mc.options.hideGui
                && !StratagemClient.STRATAGEM_KEY.isDown() && !StratagemClientState.inputting()
                && !EvacPanelClient.ownsPanel(mc.player) && MedicClient.local().block()==FieldKit.Block.FREE
                && MedicClient.local().stage()==FieldKit.Stage.IDLE && !mc.player.isUsingItem()
                && !mc.options.keyAttack.isDown() && !mc.options.keyUse.isDown()
                && !mc.player.isVisuallySwimming() && !mc.player.isFallFlying()
                && !com.myhd2.hd2weapons.client.WristGunUse.busy(mc.player);
    }
    private static void updateMap(Minecraft mc,boolean toggle){
        clock++;
        var s=MedicClient.local();
        if(s==null || !s.attempt().equals(boundAttempt) || s.life()!=boundLife){
            cursor=null;heldGun=null;motions.clear();
            boundAttempt=s==null?null:s.attempt();boundLife=s==null?0:s.life();
        }
        motions.values().removeIf(m->clock-m.last>25);
        if(cursor!=null){
            if(toggle || !available(mc) || mapSlot!=mc.player.getInventory().selected
                    || !java.util.Objects.equals(heldGun,LoadoutItems.gunId(mc.player.getMainHandItem())))cancelMap();
            else {
                int x=mc.player.getBlockX(),z=mc.player.getBlockZ();
                cursor.follow(x-previousX,z-previousZ);
                previousX=x;previousZ=z;
                radarTicks++;
                if(radarTicks%RADAR_PERIOD_TICKS==0)refreshRadarBlips(mc);
                if(clock%10==0)pose(true);
            }
        }else if(toggle && available(mc)){
            previousX=mc.player.getBlockX();previousZ=mc.player.getBlockZ();
            mapSlot=mc.player.getInventory().selected;
            heldGun=LoadoutItems.gunId(mc.player.getMainHandItem());
            cursor=new WristMap.Cursor(previousX+.5,previousZ+.5);
            radarTicks=0;
            refreshRadarBlips(mc);
            pose(true);
        }
        WristTerrain.tick(s==null?null:s.mission(),boundAttempt,reading());
    }
    private static KeyMapping[] cachedCancelKeySource;
    private static KeyMapping[] cachedCancelKeys = new KeyMapping[0];

    private static KeyMapping[] cancelKeys(Minecraft mc) {
        var all = mc.options.keyMappings;
        if (all != cachedCancelKeySource) {
            cachedCancelKeySource = all;
            List<KeyMapping> matched = new ArrayList<>();
            for (var binding : all) {
                String id = binding.getName();
                if (id.startsWith("key.tacz.") || id.startsWith("key.hd2weapons.")
                        || id.startsWith("key.hd2mission.") || id.equals("key.hd2objectives.interact")
                        || id.startsWith("key.hotbar.") || binding == mc.options.keyDrop
                        || binding == mc.options.keySwapOffhand || binding == mc.options.keyAttack
                        || binding == mc.options.keyUse || binding == mc.options.keyInventory) {
                    matched.add(binding);
                }
            }
            cachedCancelKeys = matched.toArray(new KeyMapping[0]);
        }
        return cachedCancelKeys;
    }

    /** Return true only when the map owns a key. All hand actions fall through intact. */
    public static boolean mapKey(int key,int scan,int action){
        var mc=Minecraft.getInstance();
        if(mc.screen!=null || mc.player==null)return false;
        if(MAP.matches(key,scan))return action==GLFW.GLFW_REPEAT && current()!=null;
        if(!reading() || action!=GLFW.GLFW_PRESS)return false;
        if(key==GLFW.GLFW_KEY_ESCAPE){cancelMap();return true;}
        for(var binding:cancelKeys(mc)){
            if(binding.matches(key,scan)){
                cancelMap();break;
            }
        }
        return false;
    }
    public static boolean point(double dx,double dy){
        var mc=Minecraft.getInstance();
        if(!reading() || !available(mc))return false;
        double units=Math.max(1,mc.getWindow().getScreenHeight()*.282);
        if(dragging)cursor.pan(dx/units,dy/units);
        else cursor.move(dx/units,dy/units);
        return true;
    }
    public static boolean scroll(long window,double dy){
        var mc=Minecraft.getInstance();
        if(!reading() || window!=mc.getWindow().getWindow() || !available(mc))return false;
        if(dy!=0)cursor.zoom((int)Math.signum(dy));
        return true;
    }
    private static boolean dragging;
    public static boolean click(long window,int button,int action){
        var mc=Minecraft.getInstance();
        if(!reading() || window!=mc.getWindow().getWindow() || !available(mc))return false;
        if(button==GLFW.GLFW_MOUSE_BUTTON_RIGHT){
            // Right button drags the map view; it no longer erases marks.
            dragging=action==GLFW.GLFW_PRESS;
            return true;
        }
        if(button!=GLFW.GLFW_MOUSE_BUTTON_LEFT){
            if(action==GLFW.GLFW_PRESS)cancelMap();
            return false;
        }
        if(action==GLFW.GLFW_PRESS){
            var cell=cursor.lens.pick(cursor.pointer);
            if(cell!=null)PacketDistributor.sendToServer(new TacticalPayload(latest.attempt(),latest.session(),
                    boundLife,++sequence,cell.x(),cell.z(),false));
        }
        return true;
    }

    private static void text(GuiGraphics g,String label,int x,int y,int limit,int color){
        var font=Minecraft.getInstance().font;
        if(limit>0)g.drawString(font,font.plainSubstrByWidth(label,limit),x,y,color,false);
    }
    private static int distance(int x,int z){
        var p=Minecraft.getInstance().player;
        return (int)Math.round(Math.hypot(p.getX()-x-.5,p.getZ()-z-.5));
    }
    private static String fieldId(Site site) {
        int n=site.device().value();
        int number=n%100;
        return (n>=100?"S":"M")+(number<10?"0":"")+number;
    }
    private static String name(Site s){
        return switch(s.kind()){
            case EVAC -> "撤离";
            case AREA -> "未知区域";
            case NEST -> s.primary()?"主线虫巢":"虫巢";
            case RADAR -> "雷达";
            case STATION_A -> "侦测站 A";
            case STATION_B -> "侦测站 B";
            case STATION_C -> "侦测站 C";
            case ECHO, ECHO_CLEAR -> "回声记录仪";
            case RECEIVER -> "让雷达转起来";
            case CRANE -> "引回货箱";
            case POI -> "战术标记";
            case FIELD -> com.myhd2.hd2mission.client.starmap.MissionCards.intelligence(fieldId(s),true).title()
                    +(s.primary()?" "+(char)('A'+s.step()-1):"");
        };
    }
    private static String progress(Site s){
        if(s.done())return " 完成";
        if(s.kind()==Kind.EVAC || s.kind()==Kind.AREA || s.kind()==Kind.POI)return "";
        return (s.steps()>0?" "+s.step()+"/"+s.steps():"")+" "+s.progress()+"%";
    }
    private static String supplies(View view){
        return "增援 "+view.reinforcements()+"   "+supplyLabel();
    }
    private static String supplyLabel(){
        var list=StratagemClientState.loadout();
        for(int i=0;i<list.size();i++)if("hd2weapons:resupply".equals(list.get(i).id())){
            int t=(StratagemClientState.loadoutCooldown(i)+19)/20;
            return "补给 "+(t==0?"就绪":t+"s");
        }
        return "";
    }
    private static MagazineView.Readout ammo;
    private static int currentSlot=-1, hotbar, lastStamina=-1, recovering;
    private static final net.minecraft.resources.ResourceLocation TACTICAL_AMMO=
            net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("tacz","tac_gun_hud_overlay");
    private static final net.minecraft.resources.ResourceLocation MAP_RESUPPLY=
            net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID,"textures/gui/field/map_resupply.png");
    private static final net.minecraft.resources.ResourceLocation MAP_PACK=
            net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("hd2weapons","textures/gui/stratagem/bp6_hive.png");
    private static boolean hasTracker;
    @SubscribeEvent public static void setup(net.neoforged.fml.event.lifecycle.FMLClientSetupEvent event){
        if(net.neoforged.fml.ModList.get().isLoaded("hd2objectives"))event.enqueueWork(Tracker::connect);
    }
    private static final class Tracker {
        static void connect(){
            com.myhd2.hd2objectives.client.ObjectiveHud.fieldTracker(TacticalClient::active);
            hasTracker=true;
        }
        static String detail(Site site){
            return com.myhd2.hd2objectives.client.ObjectiveHud.fieldDetail(site.x(),site.z());
        }
    }
    private static void sample(Minecraft mc){
        if(mc.player==null || current()==null){
            ammo=null;currentSlot=-1;hotbar=0;lastStamina=-1;recovering=0;return;
        }
        int value=MedicClient.local().stamina();
        if(lastStamina>=0 && value>lastStamina)recovering=7;
        else if(value<lastStamina)recovering=0;
        else if(recovering>0)recovering--;
        lastStamina=value;
        int slot=mc.player.getInventory().selected;
        boolean changed=slot!=currentSlot;
        if(changed){currentSlot=slot;hotbar=32;}
        else if(hotbar>0)hotbar--;
        if(LoadoutItems.gunId(mc.player.getMainHandItem())==null)ammo=null;
        else if(changed || mc.player.tickCount%3==0)ammo=MagazineView.read(mc.player);
    }
    public static String localBadgeTag(){
        var v=current();
        var p=Minecraft.getInstance().player;
        if(v==null || p==null)return null;
        for(var peer:v.peers())if(peer.id().equals(p.getUUID()))return peer.badge().tag();
        return null;
    }
    public static boolean active(){
        var mc=Minecraft.getInstance();
        // A physical panel owns movement and wrist input, but the field HUD stays in place.
        return !hidden && current()!=null && !mc.options.hideGui && mc.screen==null;
    }
    @SubscribeEvent public static void layer(RenderGuiLayerEvent.Pre e){
        var mc=Minecraft.getInstance();
        var id=e.getName();
        if(id.equals(TAB_LIST) && current()!=null && MAP.getKey().equals(mc.options.keyPlayerList.getKey())){
            e.setCanceled(true);
            return;
        }
        if(reading() && id.equals(CROSSHAIR)){e.setCanceled(true);return;}
        if(!active())return;
        if(id.equals(PLAYER_HEALTH) && mc.player.getAbsorptionAmount()==0
                || id.equals(ARMOR_LEVEL) || id.equals(EXPERIENCE_BAR) || id.equals(EXPERIENCE_LEVEL)
                || id.equals(FOOD_LEVEL)
                || id.equals(HOTBAR) && hotbar==0
                || id.equals(TACTICAL_AMMO) && ammo!=null)e.setCanceled(true);
    }
    private record Ink(GuiGraphics g,net.minecraft.client.gui.Font font) implements FieldHud.Pen{
        public void box(int x,int y,int w,int h,int color){g.fill(x,y,x+w,y+h,color);}
        public void reinforcementIcon(int x,int y,boolean empty){
            var loadout=StratagemClientState.loadout();
            var icon=net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("hd2weapons",
                    empty?"textures/gui/stratagem/reinforce_gray.png":"textures/gui/stratagem/reinforce.png");
            for(int i=0;i<loadout.size();i++){
                var entry=loadout.get(i);
                if(!entry.isReinforcement())continue;
                icon=empty?entry.iconGray():entry.icon();
                break;
            }
            com.mojang.blaze3d.systems.RenderSystem.enableBlend();
            com.mojang.blaze3d.systems.RenderSystem.defaultBlendFunc();
            g.blit(icon,x,y,23,23,0f,0f,64,64,64,64);
        }
        public void weaponIcon(int x,int y){WeaponSilhouette.draw(g,x,y);}
        public int width(String s){return font.width(s);}
        public void text(String s,int x,int y,int max,int color){
            if(!s.isEmpty())g.drawString(font,font.plainSubstrByWidth(s,max),x,y,color,color!=0xff271f16);
        }
    }
    private static String mapName(){
        return MAP.getKey().getValue()==GLFW.GLFW_KEY_TAB?"TAB":MAP.getTranslatedKeyMessage().getString();
    }
    @SubscribeEvent public static void draw(RenderGuiEvent.Post e){
        if(!active())return;
        var mc=Minecraft.getInstance();
        var p=mc.player;
        var v=current();
        var s=MedicClient.local();
        var g=e.getGuiGraphics();
        var l=FieldHud.Layout.fit(g.guiWidth(),g.guiHeight());
        var ink=new Ink(g,mc.font);
        g.pose().pushPose();
        try{
            g.pose().scale(l.scale(),l.scale(),1);
            boolean panel=StratagemClientState.panelWanted() || StratagemClientState.visible();
            int row=0;
            for(var peer:v.peers()){
                if(peer.id().equals(p.getUUID())){
                    int progress=s.stage()==FieldKit.Stage.IDLE?-1:
                            Math.clamp(100*(s.elapsed()-s.windup())/Math.max(1,s.duration()),0,100);
                    String pose=DiveClient.label();
                    if(pose.isEmpty())pose=p.isCrouching()?"蹲伏":p.isSprinting()?"冲刺":p.isSwimming()?"游泳":"";
                    FieldHud.player(ink,l,peer.badge(),p.getHealth(),p.getMaxHealth(),s.stamina(),
                            s.count(),s.capacity(),MedicClient.treatment(),progress,pose);
                }else if(!panel)FieldHud.teammate(ink,l,row++,peer.badge(),peer.name(),
                        distance(peer.x(),peer.z())+"m",peer.health(),peer.waiting());
            }
            var item=p.getMainHandItem();
            String mode=ammo==null?"":switch(ammo.mode()){
                case "AUTO" -> "全自动";
                case "SEMI" -> "半自动";
                case "BURST" -> "点射";
                default -> "";
            };
            int grenadeX=l.left()+1,grenadeY=l.baseline()-23;
            FieldHud.grenade(ink,l,GrenadeClient.keyName(),GrenadeClient.typeName(),
                    GrenadeClient.count(),GrenadeClient.capacity());
            com.mojang.blaze3d.systems.RenderSystem.enableBlend();
            g.blit(GrenadeClient.icon(),grenadeX+16,grenadeY-2,15,15,0f,0f,16,16,16,16);
            com.mojang.blaze3d.systems.RenderSystem.disableBlend();
            FieldHud.weapon(ink,l,""+(p.getInventory().selected+1),item.isEmpty()?"空手":item.getHoverName().getString(),
                    ammo==null?"":ammo.loaded()+"/"+ammo.capacity(),
                    ammo==null?"":ammo.reserve()<0?"∞":"×"+ammo.reserve()+(ammo.limit()>0?"/"+ammo.limit():""),mode);
            SupplyPackClient.drawStock(g, p, l.left()+203, l.baseline()-1);
            if(!panel)FieldHud.reserve(ink,l,v.reinforcements(),v.rechargeSeconds());
            FieldHud.endurance(ink,l,s.stamina(),p.isSprinting(),recovering>0,net.minecraft.Util.getMillis());
            if(!reading())FieldHud.mapKey(ink,l,mapName());
            int index=0;
            List<Site> display=v.sites();
            if(display.stream().anyMatch(site->site.device()!=null)) {
                display=new ArrayList<>(display);
                display.sort(java.util.Comparator.comparingInt(site->site.done()?3:
                        distance(site.x(),site.z())<18?0:site.primary()?1:2));
            }
            for(int pass=0;pass<2;pass++)for(var site:display){
                if(reading() || site.kind()==Kind.AREA || site.kind()==Kind.POI || site.kind()==Kind.EVAC || (display==v.sites()?site.primary()!=(pass==0):pass!=0)
                        || index*34+52>l.height()/2)continue;
                var detail=hasTracker?Tracker.detail(site):"";
                if(detail.isEmpty())detail=distance(site.x(),site.z())+"m";
                String title=(site.primary()?"主线  ":"支线  ")+(site.kind()==Kind.NEST?"摧毁虫巢":site.kind()==Kind.RADAR?"启动雷达站":name(site));
                if(site.done())title+="  ✓";
                FieldHud.objective(ink,l,index++,title,detail,site.progress(),site.primary(),site.done(),
                        com.myhd2.hd2mission.client.hud.ClientHudRouter.fieldObjectiveMinLayoutY(
                                com.myhd2.hd2mission.client.social.SocialHud.topRightBottomY(),l.scale()));
            }
        }finally{g.pose().popPose();}
        if(!reading())drawCompass(g,mc.font,p,v);
    }

    private static final String[] CARDINALS={"S","SW","W","NW","N","NE","E","SE"};
    private static final double COMPASS_HALF_FOV=75.0D;

    private static double wrapDeg(double deg){
        double d=deg%360.0D;
        if(d>=180.0D)d-=360.0D;
        if(d<-180.0D)d+=360.0D;
        return d;
    }

    private static Site siteAtPin(View v,int px,int pz){
        Site best=null;
        double bestDist=Double.MAX_VALUE;
        for(var s:v.sites()){
            double limit=s.kind()==Kind.AREA?44.0D:16.0D;
            double d=Math.hypot(px-s.x(),pz-s.z());
            if(d<=limit && d<bestDist){bestDist=d;best=s;}
        }
        return best;
    }

    private static void drawCompass(GuiGraphics g,net.minecraft.client.gui.Font font,
                                    net.minecraft.client.player.LocalPlayer p,View v){
        int guiW=g.guiWidth();
        int guiH=g.guiHeight();
        // Reference screenshot proportions (rendered straight/flat): ~34% width, ~2.5% from top, sleek thin bar.
        int barW=com.myhd2.hd2mission.client.hud.CompassLayout.barWidth(guiW);
        int half=barW/2;
        int cx=guiW/2;
        int y=com.myhd2.hd2mission.client.hud.CompassLayout.topY(guiH);
        int h=com.myhd2.hd2mission.client.hud.CompassLayout.barHeight(guiH);
        double playerYaw=p.getYRot();
        float labelScale=0.72F;

        // Sleek flat translucent bar matching screenshot
        g.fill(cx-half-4,y,cx+half+4,y+h,0x4410161c);
        g.fill(cx-half-4,y+h,cx+half+4,y+h+1,0x55d8e6ee);
        // Center indicator caret
        g.fill(cx-1,y-2,cx+2,y+1,WHITE);
        g.fill(cx,y+1,cx+1,y+h,0x88ecf8ff);

        // 15° tick marks
        int startStep=(int)Math.floor((playerYaw-COMPASS_HALF_FOV)/15.0D)*15;
        int endStep=(int)Math.ceil((playerYaw+COMPASS_HALF_FOV)/15.0D)*15;
        for(int deg=startStep;deg<=endStep;deg+=15){
            double delta=wrapDeg(deg-playerYaw);
            if(Math.abs(delta)>COMPASS_HALF_FOV)continue;
            int tx=cx+(int)Math.round(delta/COMPASS_HALF_FOV*half);
            int norm=((deg%360)+360)%360;
            boolean cardinal=(norm%45==0);
            if(cardinal){
                String lbl=CARDINALS[norm/45];
                int col=norm==180?GOLD:(norm%90==0?WHITE:0xffb8ccd8);
                g.pose().pushPose();
                g.pose().translate(tx,y+2.5F,0.0F);
                g.pose().scale(labelScale,labelScale,1.0F);
                g.drawCenteredString(font,lbl,0,0,col);
                g.pose().popPose();
            }else{
                g.fill(tx,y+h-3,tx+1,y+h,0x66ecf8ff);
            }
        }

        // Pin markers (show objective icon when pinned on an objective)
        for(var peer:v.peers()){
            var pin=peer.mark();
            if(pin==null)continue;
            double dx=pin.x()+0.5D-p.getX();
            double dz=pin.z()+0.5D-p.getZ();
            double dist=Math.hypot(dx,dz);
            double targetYaw=Math.toDegrees(Math.atan2(-dx,dz));
            double delta=wrapDeg(targetYaw-playerYaw);
            boolean inside=Math.abs(delta)<=COMPASS_HALF_FOV;
            double clamped=Math.max(-COMPASS_HALF_FOV,Math.min(COMPASS_HALF_FOV,delta));
            int mx=cx+(int)Math.round(clamped/COMPASS_HALF_FOV*half);
            int my=y+h+5;
            var site=siteAtPin(v,pin.x(),pin.z());
            int color=peer.badge().tint().rgb;
            if(site!=null){
                int scol=site.done()?MINT:site.kind()==Kind.EVAC?BLUE:site.primary()?GOLD:RED;
                switch(site.kind()){
                    case EVAC -> {
                        for(int i=-3;i<=3;i++){
                            g.fill(mx+i,my+3-Math.abs(i),mx+i+1,my+4-Math.abs(i),BLUE);
                            g.fill(mx+i,my-3+Math.abs(i),mx+i+1,my-2+Math.abs(i),BLUE);
                        }
                    }
                    case RADAR -> {
                        g.fill(mx-3,my,mx+4,my+1,scol);
                        g.fill(mx,my-3,mx+1,my+4,scol);
                    }
                    case NEST, STATION_A, STATION_B, STATION_C, ECHO, ECHO_CLEAR, RECEIVER, CRANE, POI, FIELD -> g.fill(mx-2,my-2,mx+3,my+3,scol);
                    case AREA -> {
                        g.fill(mx-3,my-3,mx+4,my-2,scol);
                        g.fill(mx-3,my+3,mx+4,my+4,scol);
                        g.fill(mx-3,my-3,mx-2,my+4,scol);
                        g.fill(mx+3,my-3,mx+4,my+4,scol);
                    }
                }
            }else{
                // Pin flag icon in squad member's tint color
                g.fill(mx,my-4,mx+1,my+4,color);
                g.fill(mx+1,my-4,mx+5,my-1,color);
            }
            if(inside){
                String dText=Math.round(dist)+"m";
                g.pose().pushPose();
                g.pose().translate(mx,my+5.5F,0.0F);
                g.pose().scale(labelScale,labelScale,1.0F);
                g.drawCenteredString(font,dText,0,0,site!=null?(site.done()?MINT:site.kind()==Kind.EVAC?BLUE:site.primary()?GOLD:RED):color);
                g.pose().popPose();
            }
        }
    }
    private static void dot(GuiGraphics g,int x,int y,int c){g.fill(x-1,y-1,x+2,y+2,c);}
    @SubscribeEvent public static void map(RenderGuiEvent.Post event){
        if(!reading() || !available(Minecraft.getInstance()))return;
        var g=event.getGuiGraphics();
        var frame=WristMap.Frame.fit(g.guiWidth(),g.guiHeight());
        var lens=cursor.lens;
        var v=current();
        var p=Minecraft.getInstance().player;
        WristTerrain.draw(g,frame,lens);
        var font=Minecraft.getInstance().font;
        int r=frame.r(),x=frame.x(),y=frame.y();
        g.drawCenteredString(font,"N",x,y-r+5,WHITE);
        g.drawCenteredString(font,supplies(v),x,y-r-12,GOLD);
        String focus="";
        double nearest=12;
        int mx=frame.sx(cursor.pointer.x()),my=frame.sy(cursor.pointer.z());
        for(var site:v.sites()){
            var q=lens.project(site.x()+.5,site.z()+.5);
            int color=site.done()?MINT:site.kind()==Kind.EVAC?BLUE:site.primary()?GOLD:RED;
            if(site.kind()==Kind.AREA || site.kind()==Kind.NEST || site.kind()==Kind.ECHO || site.kind()==Kind.ECHO_CLEAR){
                double radius=site.kind()==Kind.NEST?4d/r:(site.kind()==Kind.ECHO_CLEAR?22:44)/lens.radius();
                int samples=Math.clamp((int)(radius*r*7),22,360);
                for(int i=0;i<samples;i++){
                    double a=i*2*Math.PI/samples;
                    double dx=q.x()+radius*Math.cos(a),dz=q.z()+radius*Math.sin(a);
                    if(dx*dx+dz*dz<.92)dot(g,frame.sx(dx),frame.sy(dz),color);
                }
            }
            var at=q.clamp(.9);
            int sx=frame.sx(at.x()),sy=frame.sy(at.z());
            double here=Math.hypot(sx-mx,sy-my);
            if(here<nearest){
                nearest=here;
                focus=name(site)+progress(site)+" "+distance(site.x(),site.z())+"m";
            }
            if(!q.inside()){dot(g,sx,sy,color);continue;}
            switch(site.kind()){
                case EVAC -> {for(int i=-4;i<=4;i++){dot(g,sx+i,sy+4-Math.abs(i),BLUE);dot(g,sx+i,sy-4+Math.abs(i),BLUE);}}
                case RADAR -> {g.fill(sx-4,sy-1,sx+5,sy+2,color);g.fill(sx-1,sy-4,sx+2,sy+5,color);}
                case NEST -> dot(g,sx,sy,color);
                case STATION_A, STATION_B, STATION_C, ECHO, ECHO_CLEAR, RECEIVER, CRANE -> {
                    String key=site.kind()==Kind.RECEIVER?"s01":site.kind()==Kind.CRANE?"s02":"m01";
                    com.myhd2.hd2mission.client.starmap.MissionCards.symbol(g,key,sx,sy,12,color);
                    if(site.kind().name().startsWith("STATION_"))
                        g.drawString(font,name(site).substring(4),sx+6,sy-4,color,true);
                }
                case FIELD -> com.myhd2.hd2mission.client.starmap.MissionCards.symbol(
                        g,fieldId(site).toLowerCase(java.util.Locale.ROOT),sx,sy,13,color);
                case POI -> {g.fill(sx-2,sy-2,sx+3,sy+3,MINT);dot(g,sx,sy,WHITE);}
                case AREA -> {}
            }
        }
        // Called-down resupplies (white outline icon) & support weapons (actual white side-profile weapon silhouettes)
        for(var eq:v.equipment()){
            var q=lens.project(eq.x()+.5,eq.z()+.5).clamp(.88);
            int sx=frame.sx(q.x()),sy=frame.sy(q.z());
            boolean isResupply=com.myhd2.hd2mission.field.TacticalMap.RESUPPLY_ICON.equals(eq.icon());
            if("hd2mission:supply_pack".equals(eq.icon())){
                g.blit(MAP_PACK,sx-8,sy-8,16,16,0f,0f,64,64,64,64);
            }else if("hd2mission:echo_recorder".equals(eq.icon())){
                com.myhd2.hd2mission.client.starmap.MissionCards.symbol(g,"m01",sx,sy,14,GOLD);
            }else if("hd2mission:cave_seal".equals(eq.icon()) || "hd2mission:field_stabilizer".equals(eq.icon())){
                com.myhd2.hd2mission.client.starmap.MissionCards.symbol(g,eq.icon().endsWith("seal")?"s13":"m08",sx,sy,14,GOLD);
            }else if(isResupply){
                drawResupplyMapIcon(g,sx,sy);
            }else{
                var gunTex=WeaponSilhouette.gunTexture(eq.icon());
                if(gunTex!=null){
                    WeaponSilhouette.drawIcon(g,gunTex,sx-12,sy-4,24,8,true);
                }else{
                    g.fill(sx-5,sy-3,sx+6,sy+3,0xcc0c1218);
                    g.fill(sx-4,sy-2,sx+5,sy,WHITE);
                    g.fill(sx-3,sy,sx-1,sy+2,WHITE);
                    g.fill(sx+1,sy,sx+2,sy+2,WHITE);
                }
            }
            double here=Math.hypot(sx-mx,sy-my);
            if(here<nearest){
                nearest=here;
                String displayLabel=isResupply?eq.label():SupplyRenderer.localizedGunName(eq.icon(),eq.label());
                focus=displayLabel+" "+distance(eq.x(),eq.z())+"m";
            }
        }
        // Continuous 20-block expanding white radar pulse centered on local player + enemy red blips
        float radarPartial=event.getPartialTick().getGameTimeDeltaPartialTick(true);
        double wavePhase=Math.clamp(((radarTicks%RADAR_PERIOD_TICKS)+radarPartial)/(double)RADAR_PERIOD_TICKS,0.0D,1.0D);
        var selfMapPos=lens.project(p.getX(),p.getZ());
        double maxMapRad=RADAR_RANGE/lens.radius();
        // Subtle 20m outer radar boundary ring
        drawRadarRing(g,frame,selfMapPos.x(),selfMapPos.z(),maxMapRad,0x44e6f4ff,true);
        // Trailing inner glow + crisp leading expanding white radar wave
        double waveRad=maxMapRad*wavePhase;
        int leadAlpha=Math.clamp((int)Math.round((1.0D-wavePhase*0.72D)*235.0D),42,235);
        if(waveRad>0.008D){
            drawRadarRing(g,frame,selfMapPos.x(),selfMapPos.z(),waveRad*0.86D,((leadAlpha/3)<<24)|0x00eaf6ff,false);
            drawRadarRing(g,frame,selfMapPos.x(),selfMapPos.z(),waveRad,(leadAlpha<<24)|0x00ffffff,false);
        }
        // Enemy red dots captured on each white wave refresh
        int blipAlpha=Math.clamp((int)Math.round((1.0D-wavePhase*0.18D)*255.0D),200,255);
        int blipCore=(blipAlpha<<24)|0x00ff2a2a;
        int blipRim=((blipAlpha*3/4)<<24)|0x001a0404;
        for(var blip:radarBlips){
            var q=lens.project(blip.x(),blip.z());
            if(q.x()*q.x()+q.z()*q.z()>=0.89D)continue;
            int bx=frame.sx(q.x()),by=frame.sy(q.z());
            g.fill(bx-2,by-2,bx+3,by+3,blipRim);
            g.fill(bx-1,by-1,bx+2,by+2,blipCore);
        }
        for(var peer:v.peers()){
            int color=peer.badge().tint().rgb;
            boolean self=peer.id().equals(p.getUUID());
            if(!peer.waiting()){
                var q=(self?lens.project(p.getX(),p.getZ()):lens.project(peer.x()+.5,peer.z()+.5)).clamp(.85);
                int sx=frame.sx(q.x()),sy=frame.sy(q.z());
                if(self){
                    double yaw=Math.toRadians(p.getYRot());
                    for(int i=0;i<9;i++)dot(g,sx-(int)Math.round(Math.sin(yaw)*i),sy+(int)Math.round(Math.cos(yaw)*i),WHITE);
                }
                g.fill(sx-2,sy-2,sx+3,sy+3,color);
                g.drawString(font,peer.badge().tag(),sx+(q.x()>.55?-16:5),sy-5,color,true);
            }
            var pin=peer.mark();
            if(pin!=null){
                var q=lens.project(pin.x()+.5,pin.z()+.5).clamp(.84);
                int sx=frame.sx(q.x()),sy=frame.sy(q.z());
                g.fill(sx,sy-7,sx+1,sy+1,color);g.fill(sx+1,sy-7,sx+6,sy-4,color);
                if(Math.hypot(mx-sx,my-sy)<9)focus=peer.badge().tag()+"  "+distance(pin.x(),pin.z())+"m";
            }
        }
        g.fill(mx-6,my,mx-1,my+1,WHITE);g.fill(mx+2,my,mx+7,my+1,WHITE);
        g.fill(mx,my-6,mx+1,my-1,WHITE);g.fill(mx,my+2,mx+1,my+7,WHITE);
        var cell=lens.pick(cursor.pointer);
        if(focus.isEmpty())focus=cell==null?"任务区域外":"X "+cell.x()+"  Z "+cell.z()+"   "+distance(cell.x(),cell.z())+"m";
        g.drawCenteredString(font,font.plainSubstrByWidth(focus,2*r),x,y+r+3,WHITE);
        g.drawCenteredString(font,"左键标点  右键清除  滚轮缩放",x,y+r+14,GOLD);
    }

    private static void drawResupplyMapIcon(GuiGraphics g,int sx,int sy){
        int ix=sx-9,iy=sy-9;
        com.mojang.blaze3d.systems.RenderSystem.enableBlend();
        com.mojang.blaze3d.systems.RenderSystem.defaultBlendFunc();
        try{
            g.setColor(0.03f,0.05f,0.08f,0.68f);
            g.blit(MAP_RESUPPLY,ix+1,iy+1,0,0,18,18,18,18);
            g.setColor(1.0f,1.0f,1.0f,1.0f);
            g.blit(MAP_RESUPPLY,ix,iy,0,0,18,18,18,18);
        }finally{
            g.setColor(1.0f,1.0f,1.0f,1.0f);
            com.mojang.blaze3d.systems.RenderSystem.defaultBlendFunc();
            com.mojang.blaze3d.systems.RenderSystem.enableBlend();
        }
    }

    private static void drawRadarRing(GuiGraphics g,WristMap.Frame frame,double cx,double cz,
                                      double radius,int color,boolean dashed){
        if(radius<=0.002D)return;
        int samples=Math.clamp((int)Math.round(radius*frame.r()*10.0D),28,360);
        for(int i=0;i<samples;i++){
            if(dashed && ((i/3)&1)!=0)continue;
            double a=i*Math.TAU/samples;
            double nx=cx+radius*Math.cos(a),nz=cz+radius*Math.sin(a);
            if(nx*nx+nz*nz>=0.895D)continue;
            int px=frame.sx(nx),py=frame.sy(nz);
            g.fill(px,py,px+2,py+2,color);
        }
    }
}
