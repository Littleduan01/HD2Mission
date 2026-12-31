package com.myhd2.hd2mission.server;

import com.myhd2.hd2mission.HD2Mission;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.protocol.game.ClientboundSetCarriedItemPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

import java.util.UUID;

/**
 * Worker-only swap journal in PlayerPersisted. The destroyer's inventory never
 * crosses the proxy. A Worker disconnect can teleport to the lobby before saving.
 * Exactly one inactive bag lives in NBT and the other is the real Inventory.
 */
@EventBusSubscriber(modid=HD2Mission.MOD_ID)
public final class MissionLoadoutStore {
    private MissionLoadoutStore() {}
    static final String ISSUED="hd2mission:equipment_mission"; // Also honours v1 clients' existing missions.
    private static final String BASE="hd2mission:equipment_base";
    private static final String PAUSED="hd2mission:equipment_paused";

    private record Bag(int selected,ItemStack[] stacks) {
        void install(Inventory inv) {
            inv.clearContent();
            for (int i=0;i<stacks.length;i++) if (!stacks[i].isEmpty()) inv.setItem(i,stacks[i]);
            inv.selected=selected;
            inv.setChanged();
        }
    }

    private static HolderLookup.Provider registry(Inventory inv) {
        return inv.player!=null ? inv.player.registryAccess()
                : RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
    }

    private static CompoundTag save(Inventory inv) {
        var registry=registry(inv);
        var tag=new CompoundTag();
        var items=new ListTag();
        for(int i=0;i<inv.getContainerSize();i++) {
            var stack=inv.getItem(i);
            if(stack.isEmpty())continue;
            var slot=new CompoundTag();
            slot.putInt("slot",i);
            slot.put("item",stack.save(registry));
            items.add(slot);
        }
        tag.putInt("selected",inv.selected);
        tag.put("items",items);
        return tag;
    }

    /** Decode the entire inactive bag before changing either side of the swap. */
    private static Bag decode(CompoundTag tag,Inventory inv) {
        int selected=tag.getInt("selected");
        if(!tag.contains("selected",Tag.TAG_INT) || !Inventory.isHotbarSlot(selected)
                || !(tag.get("items") instanceof ListTag list)
                || (!list.isEmpty() && list.getElementType()!=Tag.TAG_COMPOUND))
            throw new IllegalArgumentException("Invalid inventory snapshot");
        var registry=registry(inv);
        ItemStack[] items=new ItemStack[inv.getContainerSize()];
        java.util.Arrays.fill(items,ItemStack.EMPTY);
        for(int i=0;i<list.size();i++) {
            var entry=list.getCompound(i);
            int slot=entry.getInt("slot");
            if(!entry.contains("slot",Tag.TAG_INT) || slot<0 || slot>=items.length || !items[slot].isEmpty())
                throw new IllegalArgumentException("Invalid inventory slot");
            items[slot]=ItemStack.parse(registry,entry.getCompound("item")).orElseThrow(
                    ()->new IllegalArgumentException("Unavailable inventory item"));
        }
        return new Bag(selected,items);
    }

    static void begin(Inventory inv,CompoundTag data,UUID mission,ItemStack primary,ItemStack secondary) {
        if(data.contains(BASE))throw new IllegalStateException("Worker base inventory is already stored");
        data.put(BASE,save(inv));
        data.remove(PAUSED);
        inv.clearContent();
        inv.setItem(0,primary);
        inv.setItem(1,secondary);
        inv.selected=0;
        inv.setChanged();
        data.putString(ISSUED,mission.toString());
    }

    static boolean pause(Inventory inv,CompoundTag data) {
        if(!data.contains(BASE))return false;
        Bag restored=decode(data.getCompound(BASE),inv);
        var carried=save(inv);
        restored.install(inv);
        data.put(PAUSED,carried);
        data.remove(BASE);
        return true;
    }

    static boolean resume(Inventory inv,CompoundTag data,UUID mission) {
        if(!mission.toString().equals(data.getString(ISSUED)) || !data.contains(PAUSED))return false;
        Bag carried=decode(data.getCompound(PAUSED),inv);
        var original=save(inv);
        carried.install(inv);
        data.put(BASE,original);
        data.remove(PAUSED);
        return true;
    }

    static void sync(ServerPlayer player) {
        if(player.connection==null || !player.connection.isAcceptingMessages())return;
        player.inventoryMenu.broadcastChanges();
        player.connection.send(new ClientboundSetCarriedItemPacket(player.getInventory().selected));
    }

    private static void outside(Player entity,boolean leaving) {
        if(!(entity instanceof ServerPlayer p) || (!leaving && MissionLifeServer.isMissionWorld(p.serverLevel())))return;
        var data=p.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG);
        if(!data.contains(BASE))return;
        try {
            // Dimension exit precedes the normal stratagem cleanup. Never snapshot a temporary ball.
            com.myhd2.hd2weapons.stratagem.StratagemRuntime.reclaimBall(p);
            if(pause(p.getInventory(),data) && !leaving)sync(p);
        } catch(RuntimeException problem) {
            // Preserve the undecodable bag for recovery instead of installing a partial inventory.
            if(leaving || p.tickCount%1200==0)
                HD2Mission.logger().warn("[Loadout] Unable to restore Worker inventory for {}",p.getUUID(),problem);
        }
    }

    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void entered(PlayerEvent.PlayerLoggedInEvent e){outside(e.getEntity(),false);}
    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void moved(PlayerEvent.PlayerChangedDimensionEvent e){outside(e.getEntity(),false);}
    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void logout(PlayerEvent.PlayerLoggedOutEvent e){outside(e.getEntity(),true);}
    @SubscribeEvent public static void fallback(PlayerTickEvent.Post e) {
        if(e.getEntity() instanceof ServerPlayer p && p.tickCount%10==0)outside(p,false);
    }
}
