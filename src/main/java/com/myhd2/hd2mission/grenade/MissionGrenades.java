package com.myhd2.hd2mission.grenade;

import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.network.GrenadePayload;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/** No recipe, dispenser, loot table, third-party mixin or standalone mod entrypoint. */
public final class MissionGrenades {
    private MissionGrenades() {}
    public static final ResourceLocation ID=ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID,"grenade");
    /** Fourth hotbar slot. Slots 0/1 hold primary/secondary and slot 2 holds the support weapon. */
    public static final int SLOT=3;
    private static final DeferredRegister<EntityType<?>> TYPES=DeferredRegister.create(Registries.ENTITY_TYPE,HD2Mission.MOD_ID);
    private static final DeferredRegister<Item> ITEMS=DeferredRegister.create(Registries.ITEM,HD2Mission.MOD_ID);
    public static final DeferredHolder<EntityType<?>,EntityType<FieldGrenadeEntity>> TYPE=TYPES.register("grenade",
            ()->EntityType.Builder.<FieldGrenadeEntity>of(FieldGrenadeEntity::new,MobCategory.MISC)
                    .sized(.25f,.25f).noSave().noSummon().clientTrackingRange(8).updateInterval(1).build(ID.toString()));
    public static final DeferredHolder<Item,GrenadeItem> FRAG=ITEMS.register("frag_grenade",
            ()->new GrenadeItem(GrenadeType.FRAG));
    public static final DeferredHolder<Item,GrenadeItem> IMPACT=ITEMS.register("impact_grenade",
            ()->new GrenadeItem(GrenadeType.IMPACT));

    public static void register(IEventBus modBus){
        TYPES.register(modBus);
        ITEMS.register(modBus);
        modBus.addListener(GrenadePayload::register);
    }

    public static GrenadeItem item(GrenadeType type){
        return type==GrenadeType.IMPACT ? IMPACT.get() : FRAG.get();
    }

    public static ItemStack stack(GrenadeType type,int count){
        var stack=new ItemStack(item(type));
        stack.setCount(Math.clamp(count,0,GrenadePouch.CAPACITY));
        return stack;
    }

    /** Null for every stack that is not one of the two carried grenades. */
    public static GrenadeType typeOf(ItemStack stack){
        return stack!=null && stack.getItem() instanceof GrenadeItem item ? item.type() : null;
    }
}
