package com.myhd2.hd2mission.client.armory;

import com.mojang.blaze3d.vertex.PoseStack;
import com.myhd2.hd2mission.HD2Mission;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.common.ModConfigSpec;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.Optional;

/**
 * Single lazy reflection facade for YSM 2.6.5 obfuscated symbols plus Sable ragdoll part handles.
 * Every class/method/field and MethodHandle is resolved at most once and pre-adapted with asType so
 * hot-path calls use invokeExact without per-bone reflection lookup or primitive boxing.
 * Never references YSM classes in field or method descriptors, so missing YSM degrades quietly.
 */
public final class YsmCompatFacade {
    private static final String PKG = "com.elfmcys.yesstevemodel.";
    private static final String OOOO_SYMBOL = "OoooO0OO0000O00oo0Oo00OO";
    private static final String ATTACHMENT_CLASS = PKG + OOOO_SYMBOL;
    private static final String BONE_CLASS = PKG + "ooOO0OoOoO0o0o00oO0oo00o";
    private static final String TRANSFORM_CLASS = PKG + "oOOOOOOO0ooOo0OoOOO0ooOO";
    private static final String CONFIG_CLASS = PKG + "OoOO000ooooO0oooo0o0o0OO";
    private static final String M_ATTACHMENT_OF = "oOoo00O0o0oO0o0oO00OO0O0";
    private static final String M_RIG = "O00OOOo00Oo0OO0000oOo0oo";
    private static final String M_BONES = "OO000o0ooOooooOOOOO0Ooo0";
    private static final String M_BONE_NAME = "OOO0oooOOo00OOooo0OooOOo";
    private static final String M_TRANSFORM = OOOO_SYMBOL;
    private static final String F_PAPER_DOLL = "oOo0OO0O0o000OO0O000oo0o";

    private static final String PART_CLASS_NAME = "dev.leo.sableplayerragdoll.block.entity.RagdollPartBlockEntity";
    private static final String SEAT_CLASS_NAME = "dev.leo.sableplayerragdoll.entity.RagdollSeatEntity";

    /** 18 armor bones in LocalModel order; cached once. Callers must not mutate. */
    public static final String PLAYER_RENDERER_CLASS = "com.elfmcys.yesstevemodel.Oo00o00OOooooO0OooooOooO";
    public static final String[] BLOOD_BONES = LocalModel.BONES.clone();
    /** 5-bone shoulder chain; cached once. Callers must not mutate. */
    public static final String[] SHOULDER_CHAIN = {"Root", "MAllBody", "AllBody", "UpBody", "UpperBody"};

    private static final MethodType TYPE_OBJECT_TO_OBJECT = MethodType.methodType(Object.class, Object.class);
    private static final MethodType TYPE_TRANSFORM = MethodType.methodType(boolean.class, PoseStack.class, Object.class);
    private static final MethodType TYPE_VOID_TO_OBJECT = MethodType.methodType(Object.class);
    private static final MethodType TYPE_OBJ_TO_BOOLEAN = MethodType.methodType(boolean.class, Object.class);
    private static final MethodType TYPE_2OBJ_TO_OBJECT = MethodType.methodType(Object.class, Object.class, Object.class);

    private static volatile YsmHandles ysmHandles;
    private static volatile boolean ysmResolved;

    private static volatile MethodHandle paperDollGetter;
    private static volatile boolean paperDollResolved;
    private static volatile boolean hudDisabled;

    private static volatile RagdollHandles ragdollHandles;
    private static volatile boolean ragdollResolved;

    private YsmCompatFacade() {}

    private static final class YsmHandles {
        final MethodHandle attachmentOf, rigOf, bonesOf, boneName, transform;
        YsmHandles(MethodHandle attachmentOf, MethodHandle rigOf, MethodHandle bonesOf,
                   MethodHandle boneName, MethodHandle transform) {
            this.attachmentOf = attachmentOf;
            this.rigOf = rigOf;
            this.bonesOf = bonesOf;
            this.boneName = boneName;
            this.transform = transform;
        }
    }

    private static final class RagdollHandles {
        final Class<?> partClass, seatClass;
        final MethodHandle bodyPart, skinProfile, isCorpse, itemBySlot;
        RagdollHandles(Class<?> partClass, Class<?> seatClass, MethodHandle bodyPart,
                       MethodHandle skinProfile, MethodHandle isCorpse, MethodHandle itemBySlot) {
            this.partClass = partClass;
            this.seatClass = seatClass;
            this.bodyPart = bodyPart;
            this.skinProfile = skinProfile;
            this.isCorpse = isCorpse;
            this.itemBySlot = itemBySlot;
        }
    }

    private static MethodHandle unreflect(Method m) throws IllegalAccessException {
        MethodHandles.Lookup lookup = MethodHandles.lookup();
        try {
            return lookup.unreflect(m);
        } catch (IllegalAccessException e) {
            m.setAccessible(true);
            return lookup.unreflect(m);
        }
    }

    private static MethodHandle unreflectGetter(Field f) throws IllegalAccessException {
        MethodHandles.Lookup lookup = MethodHandles.lookup();
        try {
            return lookup.unreflectGetter(f);
        } catch (IllegalAccessException e) {
            f.setAccessible(true);
            return lookup.unreflectGetter(f);
        }
    }

    private static ReflectiveOperationException wrap(Throwable t) {
        return t instanceof ReflectiveOperationException roe ? roe : new ReflectiveOperationException(t);
    }

    private static YsmHandles ysm() {
        YsmHandles local = ysmHandles;
        if (local != null || ysmResolved) return local;
        synchronized (YsmCompatFacade.class) {
            local = ysmHandles;
            if (local == null && !ysmResolved) {
                try {
                    ClassLoader loader = YsmCompatFacade.class.getClassLoader();
                    Class<?> attachment = Class.forName(ATTACHMENT_CLASS, false, loader);
                    Method rigMethod = attachment.getMethod(M_RIG);
                    Class<?> bone = Class.forName(BONE_CLASS, false, loader);
                    Class<?> transforms = Class.forName(TRANSFORM_CLASS, false, loader);
                    local = new YsmHandles(
                            unreflect(attachment.getMethod(M_ATTACHMENT_OF, Player.class)).asType(TYPE_OBJECT_TO_OBJECT),
                            unreflect(rigMethod).asType(TYPE_OBJECT_TO_OBJECT),
                            unreflect(rigMethod.getReturnType().getMethod(M_BONES)).asType(TYPE_OBJECT_TO_OBJECT),
                            unreflect(bone.getMethod(M_BONE_NAME)).asType(TYPE_OBJECT_TO_OBJECT),
                            unreflect(transforms.getMethod(M_TRANSFORM, PoseStack.class, bone)).asType(TYPE_TRANSFORM));
                    ysmHandles = local;
                } catch (ClassNotFoundException ignored) {
                    // YSM not installed: quiet fallback, no warn spam and no crash.
                    local = null;
                } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
                    HD2Mission.logger().warn("[YSM] YSM 2.6.5 bone API unavailable, using fallback: {}", e.toString());
                    local = null;
                }
                ysmResolved = true;
            }
            return local;
        }
    }

    public static boolean available() {
        return ysm() != null;
    }

    public static Object attachment(Player player) throws ReflectiveOperationException {
        YsmHandles h = ysm();
        if (h == null || player == null) return null;
        try {
            Object optObj = h.attachmentOf.invokeExact((Object) player);
            return optObj instanceof Optional<?> opt ? opt.orElse(null) : null;
        } catch (Throwable t) {
            throw wrap(t);
        }
    }

    public static Object rig(Object attachment) throws ReflectiveOperationException {
        YsmHandles h = ysm();
        if (h == null || attachment == null) return null;
        try {
            return h.rigOf.invokeExact(attachment);
        } catch (Throwable t) {
            throw wrap(t);
        }
    }

    public static Map<?, ?> bones(Object rig) throws ReflectiveOperationException {
        YsmHandles h = ysm();
        if (h == null || rig == null) return null;
        try {
            Object map = h.bonesOf.invokeExact(rig);
            return map instanceof Map<?, ?> m ? (Map<?, ?>) m : null;
        } catch (Throwable t) {
            throw wrap(t);
        }
    }

    public static String boneName(Object bone) throws ReflectiveOperationException {
        YsmHandles h = ysm();
        if (h == null || bone == null) return null;
        try {
            Object name = h.boneName.invokeExact(bone);
            return name instanceof String s ? s : null;
        } catch (Throwable t) {
            throw wrap(t);
        }
    }

    /** Applies YSM's bone transform onto {@code pose}; returns true if the bone is zero-scaled (hidden). */
    public static boolean applyTransform(PoseStack pose, Object bone) throws ReflectiveOperationException {
        YsmHandles h = ysm();
        if (h == null || bone == null) return false;
        try {
            return (boolean) h.transform.invokeExact(pose, bone);
        } catch (Throwable t) {
            throw wrap(t);
        }
    }

    /** Resolves one bone via caller-supplied key cache (slot keys[i]), scanning the map once on cache miss. */
    public static Object resolveBone(Map<?, ?> bones, String[] names, Object[] keys, int i)
            throws ReflectiveOperationException {
        if (bones == null) return null;
        Object bone = keys[i] != null ? bones.get(keys[i]) : null;
        if (bone != null && names[i].equals(boneName(bone))) return bone;
        for (Map.Entry<?, ?> entry : bones.entrySet()) {
            Object candidate = entry.getValue();
            if (candidate != null && names[i].equals(boneName(candidate))) {
                keys[i] = entry.getKey();
                return candidate;
            }
        }
        keys[i] = null;
        return null;
    }

    /** Batch-resolves names into caller-provided {@code out} buffer (reused, never reallocated here). */
    public static Object[] resolveBones(Map<?, ?> bones, String[] names, Object[] keys, Object[] out)
            throws ReflectiveOperationException {
        for (int i = 0; i < names.length; i++) {
            out[i] = resolveBone(bones, names, keys, i);
        }
        return out;
    }

    /** Resolves and applies each bone in {@code names} in order; returns false if any bone is missing. */
    public static boolean applyChainTransforms(PoseStack pose, Map<?, ?> bones, String[] names, Object[] keys)
            throws ReflectiveOperationException {
        for (int i = 0; i < names.length; i++) {
            Object bone = resolveBone(bones, names, keys, i);
            if (bone == null) return false;
            applyTransform(pose, bone);
        }
        return true;
    }

    /** Hides YSM 2.6.5's top-left extra player preview HUD via its cached client config BooleanValue handle. */
    public static void hideHudPaperDoll() {
        if (hudDisabled) return;
        MethodHandle getter = paperDollGetter;
        if (!paperDollResolved) {
            synchronized (YsmCompatFacade.class) {
                if (!paperDollResolved) {
                    MethodHandle resolved = null;
                    try {
                        Class<?> cfg = Class.forName(CONFIG_CLASS, false, YsmCompatFacade.class.getClassLoader());
                        resolved = unreflectGetter(cfg.getField(F_PAPER_DOLL)).asType(TYPE_VOID_TO_OBJECT);
                    } catch (ClassNotFoundException ignored) {
                        // YSM absent: disable quietly below.
                    } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
                        HD2Mission.logger().warn("[YSM] paper-doll config lookup unavailable: {}", e.toString());
                    }
                    paperDollGetter = resolved;
                    paperDollResolved = true;
                    getter = resolved;
                } else {
                    getter = paperDollGetter;
                }
            }
        }
        if (getter == null) {
            hudDisabled = true;
            return;
        }
        try {
            Object val = getter.invokeExact();
            if (val instanceof ModConfigSpec.BooleanValue flag) {
                if (!Boolean.TRUE.equals(flag.get())) {
                    flag.set(Boolean.TRUE);
                    flag.save();
                }
                hudDisabled = true;
            }
        } catch (IllegalStateException ignored) {
            // Config spec not loaded yet; retry on next tick.
        } catch (Throwable t) {
            hudDisabled = true;
        }
    }

    private static RagdollHandles ragdoll() {
        RagdollHandles local = ragdollHandles;
        if (local != null || ragdollResolved) return local;
        synchronized (YsmCompatFacade.class) {
            local = ragdollHandles;
            if (local == null && !ragdollResolved) {
                try {
                    ClassLoader cl = YsmCompatFacade.class.getClassLoader();
                    Class<?> part = Class.forName(PART_CLASS_NAME, false, cl);
                    Class<?> seat = Class.forName(SEAT_CLASS_NAME, false, cl);
                    local = new RagdollHandles(
                            part, seat,
                            unreflect(part.getMethod("bodyPart")).asType(TYPE_OBJECT_TO_OBJECT),
                            unreflect(part.getMethod("skinProfile")).asType(TYPE_OBJECT_TO_OBJECT),
                            unreflect(part.getMethod("isCorpse")).asType(TYPE_OBJ_TO_BOOLEAN),
                            unreflect(part.getMethod("itemBySlot", EquipmentSlot.class)).asType(TYPE_2OBJ_TO_OBJECT));
                    ragdollHandles = local;
                } catch (ClassNotFoundException ignored) {
                    local = null;
                } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
                    HD2Mission.logger().warn("[Ragdoll] Sable ragdoll handle hook unavailable: {}", e.toString());
                    local = null;
                }
                ragdollResolved = true;
            }
            return local;
        }
    }

    public static boolean ragdollAvailable() {
        return ragdoll() != null;
    }

    public static boolean isRagdollPart(Object obj) {
        RagdollHandles r = ragdoll();
        return r != null && obj != null && r.partClass.isInstance(obj);
    }

    public static boolean isRagdollSeat(Object obj) {
        RagdollHandles r = ragdoll();
        return r != null && obj != null && r.seatClass.isInstance(obj);
    }

    public static Object ragdollBodyPart(Object part) throws ReflectiveOperationException {
        RagdollHandles r = ragdoll();
        if (r == null || part == null) return null;
        try {
            return r.bodyPart.invokeExact(part);
        } catch (Throwable t) {
            throw wrap(t);
        }
    }

    public static Object ragdollSkinProfile(Object part) throws ReflectiveOperationException {
        RagdollHandles r = ragdoll();
        if (r == null || part == null) return null;
        try {
            return r.skinProfile.invokeExact(part);
        } catch (Throwable t) {
            throw wrap(t);
        }
    }

    public static boolean ragdollIsCorpse(Object part) throws ReflectiveOperationException {
        RagdollHandles r = ragdoll();
        if (r == null || part == null) return false;
        try {
            return (boolean) r.isCorpse.invokeExact(part);
        } catch (Throwable t) {
            throw wrap(t);
        }
    }

    public static Object ragdollItemBySlot(Object part, EquipmentSlot slot) throws ReflectiveOperationException {
        RagdollHandles r = ragdoll();
        if (r == null || part == null) return null;
        try {
            return r.itemBySlot.invokeExact(part, (Object) slot);
        } catch (Throwable t) {
            throw wrap(t);
        }
    }
}
