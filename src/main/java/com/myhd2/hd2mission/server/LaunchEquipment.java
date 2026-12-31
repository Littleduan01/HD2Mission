package com.myhd2.hd2mission.server;

import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.grenade.GrenadePouch;
import com.myhd2.hd2mission.grenade.GrenadeType;
import com.myhd2.hd2mission.grenade.MissionGrenades;
import com.myhd2.hd2mission.network.LaunchPayload.Catalog;
import net.neoforged.neoforge.network.PacketDistributor;
import com.myhd2.hd2mission.launch.Equipment;
import com.myhd2.hd2mission.launch.LaunchManifest;
import com.myhd2.hd2weapons.data.HD2WeaponDefinition.WeaponSlot;
import com.myhd2.hd2weapons.data.HD2WeaponRegistry;
import com.myhd2.hd2weapons.data.LoadoutItems;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

import java.util.List;
import java.util.function.Function;

final class LaunchEquipment {
    static final String PENDING = "hd2mission:equipment_pending";
    /** Carried grenade of the issued kit. Read by FieldGrenades, written once per issued mission. */
    static final String GRENADE = "hd2mission:grenade_type";
    private LaunchEquipment() {}

    static List<Equipment.Choice> choices() {
        return HD2WeaponRegistry.all().stream()
                .filter(def -> def.weaponSlot()==WeaponSlot.PRIMARY || def.weaponSlot()==WeaponSlot.SECONDARY)
                .filter(def -> Equipment.validId(def.gunId().toString()) && LoadoutItems.available(def.gunId()))
                .limit(Equipment.MAX_CHOICES)
                .map(def -> {
                    String name = def.displayName();
                    if (name == null || name.isBlank()) name = def.gunId().getPath();
                    return new Equipment.Choice(def.gunId().toString(),
                            name.substring(0, Math.min(name.length(), Equipment.MAX_LABEL)),
                            def.weaponSlot()==WeaponSlot.PRIMARY);
                }).toList();
    }

    static void sendCatalog(ServerPlayer player) {
        var entries=HD2WeaponRegistry.all().stream()
                .filter(def -> def.weaponSlot()!=WeaponSlot.UNSPECIFIED)
                .filter(def -> Equipment.validId(def.gunId().toString()) && LoadoutItems.available(def.gunId()))
                .limit(Equipment.MAX_CHOICES)
                .map(def -> {
                    String label=def.displayName();
                    if(label==null || label.isBlank())label=def.gunId().getPath();
                    int slot=switch(def.weaponSlot()){
                        case PRIMARY -> 0;
                        case SECONDARY -> 1;
                        case SUPPORT -> 2;
                        default -> throw new IllegalStateException("unexpected slot");
                    };
                    return new Catalog.Entry(def.gunId().toString(),label.substring(0,Math.min(label.length(),Equipment.MAX_LABEL)),slot);
                }).toList();
        PacketDistributor.sendToPlayer(player,new Catalog(player.serverLevel().dimension().location().toString(),entries));
    }

    enum Result { UNCHANGED, ISSUED, UNAVAILABLE, RESUMED, BLOCKED }

    /** Owner and mission have already been checked by LaunchManifest.read. Entry can repeat on reconnect. */
    static Result issueOnce(ServerPlayer player, LaunchManifest manifest) {
        if (manifest.equipment()==null || !manifest.owner().equals(player.getUUID())) return Result.UNCHANGED;
        var data=InitialMissionInsertion.persisted(player);
        Result result;
        try {
            result=apply(player.getInventory(),data,manifest,choices(),LoadoutItems::create);
        } catch(RuntimeException error) {
            HD2Mission.logger().warn("[Launch] Inventory swap blocked for {}",player.getUUID(),error);
            player.sendSystemMessage(Component.literal("无法读取任务物品，请联系管理员。已保留物品记录。"));
            return Result.BLOCKED;
        }
        if (result==Result.ISSUED) {
            var inventory=player.getInventory();
            var grenade=grenade(manifest);
            data.putString(GRENADE,grenade.token());
            inventory.setItem(MissionGrenades.SLOT,MissionGrenades.stack(grenade,GrenadePouch.CAPACITY));
            com.myhd2.hd2weapons.data.SupplyItems.plan(inventory).apply(inventory);
        }
        if (result==Result.ISSUED || result==Result.RESUMED) {
            MissionLoadoutStore.sync(player);
        } else if (result==Result.UNAVAILABLE) {
            HD2Mission.logger().warn("[Launch] equipment unavailable for mission={} owner={}",
                    manifest.request(),player.getUUID());
            player.sendSystemMessage(Component.literal("任务服缺少所选装备，原背包已保留。落地后点击此处或输入 /hd2gear 重新选择。")
                    .withStyle(style -> style.withUnderlined(true)
                            .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND,"/hd2gear"))));
        }
        return result;
    }

    static GrenadeType grenade(LaunchManifest manifest) {
        var type=GrenadeType.parse(manifest.grenade());
        return type==null?GrenadeType.FRAG:type;
    }

    static Result apply(Inventory inventory, CompoundTag data, LaunchManifest manifest,
                        List<Equipment.Choice> catalog, Function<ResourceLocation,ItemStack> factory) {
        String mission=manifest.request().toString();
        Equipment gear=manifest.equipment();
        if(gear==null)return Result.UNCHANGED;
        if(mission.equals(data.getString(MissionLoadoutStore.ISSUED))) {
            return MissionLoadoutStore.resume(inventory,data,manifest.request()) ? Result.RESUMED : Result.UNCHANGED;
        }

        // A hybrid server can move directly between two mission dimensions without
        // passing through its base world. The prior mission must never become the new kit.
        MissionLoadoutStore.pause(inventory,data);
        // Both resources must materialize before the Worker replaces the base inventory.
        if (Equipment.resolve(catalog,gear.primary(),gear.secondary())!=null) {
            var primary=factory.apply(ResourceLocation.parse(gear.primary()));
            var secondary=factory.apply(ResourceLocation.parse(gear.secondary()));
            if(!primary.isEmpty() && !secondary.isEmpty()) {
                MissionLoadoutStore.begin(inventory,data,manifest.request(),primary,secondary);
                data.remove(PENDING);
                return Result.ISSUED;
            }
        }
        data.putString(PENDING,mission);
        return Result.UNAVAILABLE;
    }
}
