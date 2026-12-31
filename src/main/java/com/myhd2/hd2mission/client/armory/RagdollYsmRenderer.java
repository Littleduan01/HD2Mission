package com.myhd2.hd2mission.client.armory;

import com.mojang.authlib.GameProfile;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.armory.Outfit;
import com.myhd2.hd2mission.client.medic.FieldBodyClient;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.UUID;

/**
 * Client-only soft-optional renderer that replaces Sable: Ragdolls' vanilla Steve limb blocks
 * with the exact Helldiver YSM model (basic/scout helmet + armor + cape) and Terminid blood stains
 * for both live player ragdolls and persistent death corpses. Reflection handles come from YsmCompatFacade.
 */
public final class RagdollYsmRenderer {
    private static boolean failed;

    private RagdollYsmRenderer() {}

    /** True when the given entity is currently seated inside a Sable ragdoll. */
    public static boolean isRagdolled(net.minecraft.world.entity.Entity entity) {
        if (entity == null || failed) return false;
        return YsmCompatFacade.isRagdollSeat(entity.getVehicle());
    }

    /**
     * Renders one Sable ragdoll/corpse limb with the player's Helldiver YSM armor, cape, and blood.
     *
     * @return {@code true} if handled (caller should skip Sable's vanilla Steve renderer);
     *         {@code false} to fall back to the default renderer.
     */
    public static boolean render(BlockEntity blockEntity, float partialTick,
                                 PoseStack pose, MultiBufferSource buffers, int packedLight) {
        if (failed || blockEntity == null) return false;
        if (!YsmCompatFacade.isRagdollPart(blockEntity)) return false;
        if (!ArmorStandModel.hasModels()) return false;

        try {
            Object rawPart = YsmCompatFacade.ragdollBodyPart(blockEntity);
            if (!(rawPart instanceof Enum<?> partEnum)) return false;
            String partName = partEnum.name();

            GameProfile profile = (GameProfile) YsmCompatFacade.ragdollSkinProfile(blockEntity);
            UUID playerId = profile != null ? profile.getId() : null;
            boolean corpse = YsmCompatFacade.ragdollIsCorpse(blockEntity);

            // Match Sable's first-person head hide so the helmet interior never blocks the local FP camera.
            Minecraft mc = Minecraft.getInstance();
            if ("HEAD".equals(partName) && !corpse
                    && mc.options.getCameraType() == CameraType.FIRST_PERSON
                    && mc.player != null
                    && YsmCompatFacade.isRagdollSeat(mc.player.getVehicle())
                    && mc.player.getUUID().equals(playerId)) {
                return true;
            }

            // Read outfit IDs from the CHEST snapshot; blood comes from the synced client blood map.
            String helmet = null, armor = null, cape = null;
            Object rawChest = YsmCompatFacade.ragdollItemBySlot(blockEntity, EquipmentSlot.CHEST);
            if (rawChest instanceof ItemStack chest && !chest.isEmpty()) {
                CustomData custom = chest.get(DataComponents.CUSTOM_DATA);
                if (custom != null) {
                    // Read-only view of internal tag; never mutate it.
                    CompoundTag tag = custom.getUnsafe();
                    if (tag.contains("hd2_helmet")) helmet = tag.getString("hd2_helmet");
                    if (tag.contains("hd2_armor")) armor = tag.getString("hd2_armor");
                    if (tag.contains("hd2_cape")) cape = tag.getString("hd2_cape");
                }
            }

            Outfit liveOutfit = playerId != null ? ArmoryClient.outfit(playerId) : null;
            if (helmet == null || helmet.isEmpty()) {
                helmet = liveOutfit != null ? liveOutfit.helmet() : Outfit.DEFAULT.helmet();
            }
            if (armor == null || armor.isEmpty()) {
                armor = liveOutfit != null ? liveOutfit.armor() : Outfit.DEFAULT.armor();
            }
            if (cape == null || cape.isEmpty()) {
                cape = liveOutfit != null ? liveOutfit.cape() : Outfit.DEFAULT.cape();
            }

            // Clean client blood metadata lookup (no leather-chestplate NBT smuggling).
            int blood = corpse
                    ? Math.max(FieldBodyClient.bloodLevel(playerId), FieldBodyClient.recentBloodLevel(playerId))
                    : FieldBodyClient.bloodLevel(playerId);

            // Exact Sable RagdollPartBlockEntityRenderer.positionPart + centerVisiblePart + ArmorStandModel.Joint.align
            pose.pushPose();
            try {
                pose.translate(0.5F, 0.5F, 0.5F);
                pose.mulPose(Axis.YP.rotationDegrees(180.0F));
                float s = SuitActor.PLAYER_SCALE;
                pose.scale(-s, -s, s);
                switch (partName) {
                    case "HEAD"      -> pose.translate(0.0F, 28.0F / 16.0F, 0.0F);
                    case "TORSO"     -> pose.translate(0.0F, 17.5F / 16.0F, 0.0F);
                    case "LEFT_ARM"  -> pose.translate(-7.0F / 16.0F, 18.0F / 16.0F, 0.0F);
                    case "RIGHT_ARM" -> pose.translate(5.0F / 16.0F, 18.0F / 16.0F, 0.0F);
                    case "LEFT_LEG"  -> pose.translate(-2.9F / 16.0F, 6.0F / 16.0F, 0.0F);
                    case "RIGHT_LEG" -> pose.translate(0.9F / 16.0F, 6.0F / 16.0F, 0.0F);
                    default          -> { return false; }
                }
                pose.scale(-1.0F, -1.0F, 1.0F);
                ArmorStandModel.drawRagdollPart(pose, buffers, packedLight, partName, helmet, armor, cape, blood);
                return true;
            } finally {
                pose.popPose();
            }
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            failed = true;
            HD2Mission.logger().warn("[Ragdoll] YSM ragdoll render failed, falling back to Sable default", e);
            return false;
        }
    }
}
