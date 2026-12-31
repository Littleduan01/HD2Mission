package com.myhd2.hd2mission.client.launch;

import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.network.LaunchPayload.Catalog;
import com.myhd2.hd2weapons.data.LoadoutItems;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;

import java.util.HashMap;
import java.util.Map;

/** Mission inventory only. Show authorized items that are actually present, never grant them here. */
@EventBusSubscriber(modid=HD2Mission.MOD_ID,value=Dist.CLIENT)
public final class WeaponBar {
    private static final Map<String,Catalog.Entry> catalog=new HashMap<>();
    private static final String[] LABELS={"主手","副手","支援","背包"};
    private static String world="";
    private WeaponBar() {}

    public static void accept(Catalog data) {
        var mc=Minecraft.getInstance();
        if(mc.level==null || !data.world().equals(mc.level.dimension().location().toString()))return;
        world=data.world();
        catalog.clear();
        for(var item:data.entries())catalog.put(item.id(),item);
    }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        world="";
        catalog.clear();
    }

    @SubscribeEvent public static void render(ScreenEvent.Render.Post e) {
        if(!(e.getScreen() instanceof InventoryScreen screen))return;
        var mc=Minecraft.getInstance();
        if(mc.player==null || mc.level==null || !world.equals(mc.level.dimension().location().toString())
                || !mc.level.dimension().location().getPath().startsWith("mission_"))return;
        int left=screen.getGuiLeft();
        int right=left+screen.getXSize();
        boolean onLeft=!screen.getRecipeBookComponent().isVisible();
        if(!onLeft && !mc.player.getActiveEffects().isEmpty())return;
        int w=Math.min(112,(onLeft?left:screen.width-right)-8);
        if(w<60 || screen.getGuiTop()<0)return;
        int x=onLeft?left-w-4:right+4,y=screen.getGuiTop();
        var inv=mc.player.getInventory();
        int[] slots={-1,-1,-1,-1};
        String[] names={"","","",""};
        for(int i=0;i<inv.items.size();i++) {
            var id=LoadoutItems.gunId(inv.getItem(i));
            if(id==null)continue;
            var known=catalog.get(id.toString());
            if(known==null)continue;
            int index=known.slot();
            if(slots[index]<0 || i==inv.selected) {
                slots[index]=i;
                names[index]=known.label();
            }
        }
        var g=e.getGuiGraphics();
        var font=mc.font;
        String tooltip="";
        g.fill(x,y,x+w,y+160,0xf2091923);
        g.fill(x,y,x+w,y+2,0xffffd64e);
        g.drawString(font,"本局装备",x+5,y+6,0xffffd64e,false);
        for(int i=0;i<4;i++) {
            int top=y+19+i*35,slot=slots[i];
            boolean current=slot>=0 && slot==inv.selected;
            int color=current?0xffffd64e:slot<0?0xff91a7b2:0xffeff9ff;
            g.fill(x+3,top,x+w-3,top+33,current?0xff51482a:0xff1c333f);
            if(current)g.renderOutline(x+3,top,w-6,33,color);
            if(slot>=0)g.renderItem(inv.getItem(slot),x+6,top+2);
            String name=slot>=0?names[i]:i==3?"未开放":"空位";
            g.drawString(font,LABELS[i],x+24,top+6,color,false);
            g.drawString(font,font.plainSubstrByWidth(name,w-12),x+6,top+21,color,false);
            if(slot>=0 && e.getMouseX()>=x && e.getMouseX()<x+w
                    && e.getMouseY()>=top && e.getMouseY()<top+33)
                tooltip=name+(current?" · 当前选中":"");
        }
        if(!tooltip.isEmpty())g.renderTooltip(font,Component.literal(tooltip),e.getMouseX(),e.getMouseY());
    }
}
