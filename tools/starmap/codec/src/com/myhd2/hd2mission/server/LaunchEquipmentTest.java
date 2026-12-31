package com.myhd2.hd2mission.server;

import com.myhd2.hd2mission.launch.Equipment;
import com.myhd2.hd2mission.launch.LaunchManifest;
import net.minecraft.SharedConstants;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.LoadingModList;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.myhd2.hd2mission.server.LaunchEquipment.Result.*;
import static org.junit.jupiter.api.Assertions.*;

class LaunchEquipmentTest {
    private static final List<Equipment.Choice> CATALOG = List.of(
            new Equipment.Choice("test:first","主手",true),new Equipment.Choice("test:second","副手",false));

    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        ModList.of(List.of(),List.of());
        Bootstrap.bootStrap();
    }

    private static LaunchManifest launch() {
        return new LaunchManifest(UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),"cinder","cinder_rift",
                1,LaunchManifest.BLANK,new LaunchManifest.Drop(-1,2),new Equipment("test:first","test:second"));
    }

    @Test void realInventoryClearsAllCompartmentsOncePerMission() {
        var inventory = new Inventory(null);
        var data = new CompoundTag();
        var launch = launch();
        assertEquals(41,inventory.getContainerSize());
        for (int i=0;i<41;i++) inventory.setItem(i,new ItemStack(Items.STONE));
        inventory.selected=6;
        assertEquals(UNAVAILABLE,LaunchEquipment.apply(inventory,data,launch,List.of(),id -> fail()));
        assertEquals(UNAVAILABLE,LaunchEquipment.apply(inventory,data,launch,CATALOG,
                id -> id.getPath().equals("first") ? new ItemStack(Items.APPLE) : ItemStack.EMPTY));
        for (int i=0;i<41;i++) assertTrue(inventory.getItem(i).is(Items.STONE));
        assertEquals(6,inventory.selected);

        assertEquals(ISSUED,LaunchEquipment.apply(inventory,data,launch,CATALOG,
                id -> new ItemStack(id.getPath().equals("first") ? Items.APPLE : Items.CARROT)));
        assertEquals(0,inventory.selected);
        assertTrue(inventory.getSelected().is(Items.APPLE));
        assertTrue(inventory.getItem(1).is(Items.CARROT));
        for (int i=2;i<41;i++) assertTrue(inventory.getItem(i).isEmpty());
        inventory.setItem(8,new ItemStack(Items.BREAD));
        inventory.selected=8;
        var saved = data.copy();
        assertEquals(UNCHANGED,LaunchEquipment.apply(inventory,saved,launch,CATALOG,id -> fail()));
        assertTrue(inventory.getSelected().is(Items.BREAD));
        assertEquals(ISSUED,LaunchEquipment.apply(inventory,saved,launch(),CATALOG,id -> new ItemStack(Items.APPLE)));
        assertTrue(inventory.getItem(8).isEmpty());
    }

    @Test void workerLobbyRoundTripRestoresOriginalInventoryAndTheSameMissionLoot() {
        var inv=new Inventory(null);
        var nbt=new CompoundTag();
        var m=launch();
        for(int i=0;i<41;i++)inv.setItem(i,new ItemStack(Items.STONE,i+1));
        inv.selected=7;
        assertEquals(ISSUED,LaunchEquipment.apply(inv,nbt,m,CATALOG,id->new ItemStack(Items.APPLE)));
        inv.setItem(0,ItemStack.EMPTY);
        inv.setItem(8,new ItemStack(Items.BREAD,3));
        inv.setItem(40,new ItemStack(Items.STICK,6));
        inv.selected=8;
        assertTrue(MissionLoadoutStore.pause(inv,nbt));
        assertFalse(MissionLoadoutStore.pause(inv,nbt));
        assertEquals(7,inv.selected);
        for(int i=0;i<41;i++){
            assertTrue(inv.getItem(i).is(Items.STONE));
            assertEquals(i+1,inv.getItem(i).getCount());
        }
        // Reconnect with a fresh NBT instance and a changed lobby inventory.
        var saved=nbt.copy();
        inv.setItem(2,new ItemStack(Items.PAPER,5));
        assertFalse(MissionLoadoutStore.resume(inv,saved,UUID.randomUUID()));
        assertEquals(RESUMED,LaunchEquipment.apply(inv,saved,m,List.of(),id->fail()));
        assertEquals(8,inv.selected);
        assertTrue(inv.getItem(0).isEmpty());
        assertEquals(3,inv.getItem(8).getCount());
        assertEquals(6,inv.getItem(40).getCount());
        assertEquals(UNCHANGED,LaunchEquipment.apply(inv,saved,m,List.of(),id->fail()));
        assertTrue(MissionLoadoutStore.pause(inv,saved));
        assertTrue(inv.getItem(2).is(Items.PAPER));
        assertEquals(5,inv.getItem(2).getCount());

        var another=launch();
        assertEquals(ISSUED,LaunchEquipment.apply(inv,saved,another,CATALOG,id->new ItemStack(Items.CARROT)));
        assertTrue(inv.getItem(8).isEmpty());
        assertTrue(inv.getItem(40).isEmpty());
        assertTrue(MissionLoadoutStore.pause(inv,saved));
        assertTrue(inv.getItem(2).is(Items.PAPER));
    }

    @Test void missingItemsCanRetryOnceAndTwoOwnersNeverShareABag() {
        var m=launch();
        var a=new Inventory(null);
        var b=new Inventory(null);
        var da=new CompoundTag();
        var db=new CompoundTag();
        var other=new LaunchManifest(m.request(), UUID.randomUUID(), UUID.randomUUID(), m.planet(), m.point(),
                2,m.slots(),m.drop(),m.equipment());
        a.setItem(7,new ItemStack(Items.DIAMOND));
        b.setItem(7,new ItemStack(Items.EMERALD));
        assertEquals(UNAVAILABLE,LaunchEquipment.apply(a,da,m,CATALOG,id->ItemStack.EMPTY));
        assertFalse(MissionLoadoutStore.pause(a,da));
        assertTrue(da.contains(LaunchEquipment.PENDING));
        assertFalse(da.contains(MissionLoadoutStore.ISSUED));
        assertEquals(ISSUED,LaunchEquipment.apply(b,db,other,CATALOG,id->new ItemStack(Items.CARROT)));
        assertTrue(a.getItem(7).is(Items.DIAMOND));
        assertEquals(ISSUED,LaunchEquipment.apply(a,da,m,CATALOG,id->new ItemStack(Items.BREAD)));
        assertFalse(da.contains(LaunchEquipment.PENDING));
        assertEquals(UNCHANGED,LaunchEquipment.apply(a,da,m,CATALOG,id->fail()));
        assertTrue(a.getItem(0).is(Items.BREAD));
        assertTrue(b.getItem(0).is(Items.CARROT));
        assertTrue(MissionLoadoutStore.pause(a,da));
        assertTrue(MissionLoadoutStore.pause(b,db));
        assertTrue(a.getItem(7).is(Items.DIAMOND));
        assertTrue(b.getItem(7).is(Items.EMERALD));
    }

    @Test void legacyManifestLeavesAllCompartmentsUntouched() {
        var m=launch();
        var inv=new Inventory(null);
        var data=new CompoundTag();
        inv.setItem(40,new ItemStack(Items.APPLE));
        for(var drop:new LaunchManifest.Drop[]{null,m.drop()}) {
            var old=new LaunchManifest(m.request(),m.owner(),m.visit(),m.planet(),m.point(),m.bay(),m.slots(),drop);
            assertEquals(UNCHANGED,LaunchEquipment.apply(inv,data,old,CATALOG,id->fail()));
            assertTrue(data.isEmpty());
            assertTrue(inv.getItem(40).is(Items.APPLE));
        }
    }

    @Test void failedDirectTransferKeepsOldMissionLootSeparateFromTheLobby() {
        var inv=new Inventory(null);
        var data=new CompoundTag();
        inv.setItem(1,new ItemStack(Items.DIAMOND));
        var m=launch();
        assertEquals(ISSUED,LaunchEquipment.apply(inv,data,m,CATALOG,id->new ItemStack(Items.APPLE)));
        inv.setItem(3,new ItemStack(Items.BREAD));
        assertEquals(UNAVAILABLE,LaunchEquipment.apply(inv,data,launch(),List.of(),id->fail()));
        assertTrue(inv.getItem(1).is(Items.DIAMOND));
        assertTrue(inv.getItem(3).isEmpty());
        assertEquals(RESUMED,LaunchEquipment.apply(inv,data,m,List.of(),id->fail()));
        assertTrue(inv.getItem(3).is(Items.BREAD));
    }
}
