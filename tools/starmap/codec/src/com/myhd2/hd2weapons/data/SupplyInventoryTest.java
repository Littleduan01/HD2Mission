package com.myhd2.hd2weapons.data;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.LoadingModList;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class SupplyInventoryTest {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        ModList.of(List.of(),List.of());
        Bootstrap.bootStrap();
    }

    @Test void reserveLimitAndOnlyFreeStorageAreUsed() {
        var slots=new ArrayList<ItemStack>();
        for(int i=0;i<36;i++)slots.add(new ItemStack(Items.STONE,64));
        var sample=new ItemStack(Items.APPLE);
        assertEquals(0,SupplyItems.stage(slots,sample,32));
        slots.set(0,ItemStack.EMPTY);
        assertEquals(0,SupplyItems.stage(slots,sample,32));
        slots.set(8,new ItemStack(Items.APPLE,63));
        assertEquals(1,SupplyItems.stage(slots,sample,32));
        assertEquals(64,slots.get(8).getCount());
        slots.set(9,ItemStack.EMPTY);
        assertEquals(0,SupplyItems.stage(slots,sample,32));
        assertTrue(slots.get(9).isEmpty());
        slots.set(8,new ItemStack(Items.APPLE,4));
        assertEquals(32,SupplyItems.stage(slots,sample,32));
        assertEquals(36,slots.get(8).getCount());
        assertEquals(28,SupplyItems.stage(slots,sample,32));
        assertTrue(slots.get(9).isEmpty());
        assertTrue(slots.get(0).isEmpty());
    }
}
