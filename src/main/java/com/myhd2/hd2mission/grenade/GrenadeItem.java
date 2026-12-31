package com.myhd2.hd2mission.grenade;

import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

/**
 * The carried grenade of the mission kit. Holding the use key only raises the arm: the client
 * sends one authoritative throw request on release and the server spawns from its own pouch.
 * The stack never decides the count on its own; the server rewrites it from the pouch.
 */
public final class GrenadeItem extends Item {
    private final GrenadeType type;

    public GrenadeItem(GrenadeType type){
        super(new Properties().stacksTo(GrenadePouch.CAPACITY));
        this.type=type;
    }

    public GrenadeType type(){return type;}

    @Override public int getUseDuration(ItemStack stack,LivingEntity entity){return 72000;}

    @Override public InteractionResultHolder<ItemStack> use(Level level,Player player,InteractionHand hand){
        player.startUsingItem(hand);
        return InteractionResultHolder.consume(player.getItemInHand(hand));
    }

    @Override public void releaseUsing(ItemStack stack,Level level,LivingEntity entity,int remaining){}

    @Override public boolean shouldCauseReequipAnimation(ItemStack before,ItemStack after,boolean slotChanged){
        return slotChanged;
    }
}
