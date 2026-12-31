package com.myhd2.hd2mission.client.armory;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.myhd2.hd2mission.HD2Mission;
import net.minecraft.world.entity.player.Player;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Client-only adapter for YSM 2.6.5 via {@link YsmCompatFacade}.
 * Walks the live animated YSM bone hierarchy and emits skin-tight Terminid blood meshes
 * on the exact equipped armor plates so blood moves and bends with every YSM/TaCZ animation.
 * Never holds YSM models, bones, or player references across frames.
 */
public final class YsmArmorBlood {
    private static final String[] BONES = YsmCompatFacade.BLOOD_BONES;
    private static final int ROOT = 0, M_ALL_BODY = 1, ALL_BODY = 2,
            UP_BODY = 3, UPPER_BODY = 4,
            ALL_HEAD = 5, M_HEAD = 6, HEAD = 7,
            ARM = 8, LEFT_ARM = 9, LEFT_FOREARM = 10, RIGHT_ARM = 11, RIGHT_FOREARM = 12,
            DOWN_BODY = 13, LEFT_LEG = 14, LEFT_LOWER_LEG = 15, RIGHT_LEG = 16, RIGHT_LOWER_LEG = 17;

    // Cache only lightweight map keys per player UUID; never cache Bone/Entity instances.
    private static final Map<UUID, Object[]> KEY_CACHE = new HashMap<>();
    private static volatile boolean failed;

    private YsmArmorBlood() {}

    // Resolve only the current player's actual, already animated rig. Never set a YSM model.
    static PoseStack.Pose[] sampleSelf(Player player, Object attachment, Object rig, PoseStack pose)
            throws ReflectiveOperationException {
        if (!YsmCompatFacade.available()) return null;
        if (YsmCompatFacade.attachment(player) != attachment
                || YsmCompatFacade.rig(attachment) != rig) return null;
        Map<?, ?> map = YsmCompatFacade.bones(rig);
        if (map == null || map.isEmpty()) return null;
        Object[] keys = KEY_CACHE.computeIfAbsent(player.getUUID(), ignored -> new Object[BONES.length]);
        var transforms = new PoseStack.Pose[BONES.length];
        for (int i = 0; i < BONES.length; i++) {
            Object bone = YsmCompatFacade.resolveBone(map, BONES, keys, i);
            if (bone == null) return null;
            int parent = LocalModel.PARENTS[i];
            pose.pushPose();
            try {
                if (parent >= 0) {
                    pose.last().pose().set(transforms[parent].pose());
                    pose.last().normal().set(transforms[parent].normal());
                }
                if (apply(pose, bone) || !pose.last().pose().isFinite() || !pose.last().normal().isFinite())
                    return null;
                transforms[i] = pose.last();
            } finally {
                pose.popPose();
            }
        }
        return transforms;
    }

    public static void clear() {
        KEY_CACHE.clear();
    }

    public static boolean isAvailable() {
        return YsmCompatFacade.available() && !failed;
    }

    /** Hides YSM 2.6.5's top-left extra player preview HUD via its client config BooleanValue. */
    public static void hideHudPaperDoll() {
        YsmCompatFacade.hideHudPaperDoll();
    }

    /**
     * Emits skin-tight blood meshes on every YSM armor bone in the player's current animated pose.
     * The caller must already have positioned {@code pose} at player world pos, scaled by {@code player.getScale()},
     * and rotated by {@code 180 - bodyYaw}.
     *
     * @return {@code true} if YSM bone transforms were applied and rendered, {@code false} to fall back.
     */
    public static boolean render(Player player, PoseStack pose, VertexConsumer vc,
                                 int light, String helmet, String armor) {
        if (!YsmCompatFacade.available() || failed || !ArmorStandModel.hasBloodGeometry()) return false;
        try {
            Object attachment = YsmCompatFacade.attachment(player);
            if (attachment == null) return false;
            Object rig = YsmCompatFacade.rig(attachment);
            if (rig == null) return false;
            Map<?, ?> boneMap = YsmCompatFacade.bones(rig);
            if (boneMap == null || boneMap.isEmpty()) return false;

            if (KEY_CACHE.size() > 64) KEY_CACHE.clear();
            Object[] keys = KEY_CACHE.computeIfAbsent(player.getUUID(), ignored -> new Object[BONES.length]);
            Object[] resolved = YsmCompatFacade.resolveBones(boneMap, BONES, keys, new Object[BONES.length]);
            // Require core skeleton bones so we don't draw misaligned on non-Helldiver custom YSM rigs.
            if (resolved[ROOT] == null || resolved[ALL_BODY] == null
                    || resolved[UP_BODY] == null || resolved[UPPER_BODY] == null) {
                return false;
            }

            pose.pushPose();
            try {
                // YSM's model-space origin offset after getScale() and body yaw (verified in OO0OOoo0ooooOoO0O0o00Ooo)
                pose.translate(0.0F, 0.01F, 0.0F);
                if (apply(pose, resolved[ROOT])) return true;
                if (apply(pose, resolved[M_ALL_BODY])) return true;
                if (apply(pose, resolved[ALL_BODY])) return true;

                // Upper body branch
                pose.pushPose();
                try {
                    if (!apply(pose, resolved[UP_BODY])) {
                        ArmorStandModel.emitBoneBlood(pose, vc, light, helmet, armor, "UpBody");
                        if (!apply(pose, resolved[UPPER_BODY])) {
                            ArmorStandModel.emitBoneBlood(pose, vc, light, helmet, armor, "UpperBody");

                            // Head branch
                            pose.pushPose();
                            try {
                                if (!apply(pose, resolved[ALL_HEAD])
                                        && !apply(pose, resolved[M_HEAD])
                                        && !apply(pose, resolved[HEAD])) {
                                    ArmorStandModel.emitBoneBlood(pose, vc, light, helmet, armor, "Head");
                                }
                            } finally {
                                pose.popPose();
                            }

                            // Arms branch
                            pose.pushPose();
                            try {
                                if (!apply(pose, resolved[ARM])) {
                                    pose.pushPose();
                                    try {
                                        if (!apply(pose, resolved[LEFT_ARM])) {
                                            ArmorStandModel.emitBoneBlood(pose, vc, light, helmet, armor, "LeftArm");
                                            if (!apply(pose, resolved[LEFT_FOREARM])) {
                                                ArmorStandModel.emitBoneBlood(pose, vc, light, helmet, armor, "LeftForeArm");
                                            }
                                        }
                                    } finally {
                                        pose.popPose();
                                    }

                                    pose.pushPose();
                                    try {
                                        if (!apply(pose, resolved[RIGHT_ARM])) {
                                            ArmorStandModel.emitBoneBlood(pose, vc, light, helmet, armor, "RightArm");
                                            if (!apply(pose, resolved[RIGHT_FOREARM])) {
                                                ArmorStandModel.emitBoneBlood(pose, vc, light, helmet, armor, "RightForeArm");
                                            }
                                        }
                                    } finally {
                                        pose.popPose();
                                    }
                                }
                            } finally {
                                pose.popPose();
                            }
                        }
                    }
                } finally {
                    pose.popPose();
                }

                // Lower body branch
                pose.pushPose();
                try {
                    if (!apply(pose, resolved[DOWN_BODY])) {
                        pose.pushPose();
                        try {
                            if (!apply(pose, resolved[LEFT_LEG])) {
                                ArmorStandModel.emitBoneBlood(pose, vc, light, helmet, armor, "LeftLeg");
                                if (!apply(pose, resolved[LEFT_LOWER_LEG])) {
                                    ArmorStandModel.emitBoneBlood(pose, vc, light, helmet, armor, "LeftLowerLeg");
                                }
                            }
                        } finally {
                            pose.popPose();
                        }

                        pose.pushPose();
                        try {
                            if (!apply(pose, resolved[RIGHT_LEG])) {
                                ArmorStandModel.emitBoneBlood(pose, vc, light, helmet, armor, "RightLeg");
                                if (!apply(pose, resolved[RIGHT_LOWER_LEG])) {
                                    ArmorStandModel.emitBoneBlood(pose, vc, light, helmet, armor, "RightLowerLeg");
                                }
                            }
                        } finally {
                            pose.popPose();
                        }
                    }
                } finally {
                    pose.popPose();
                }
            } finally {
                pose.popPose();
            }
            return true;
        } catch (ReflectiveOperationException | LinkageError | ClassCastException e) {
            failed = true;
            HD2Mission.logger().warn("[Blood] YSM bone render failed, switching to fallback", e);
            return false;
        }
    }

    /** Applies bone transform to PoseStack. Returns true if the bone is zero-scaled (hidden). */
    private static boolean apply(PoseStack pose, Object bone) throws ReflectiveOperationException {
        return YsmCompatFacade.applyTransform(pose, bone);
    }
}
