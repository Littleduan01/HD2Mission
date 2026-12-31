package com.myhd2.hd2mission.client.medic;

import com.mojang.blaze3d.platform.InputConstants;
import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.client.EvacPanelClient;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.MovementInputUpdateEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import org.lwjgl.glfw.GLFW;

/**
 * Toggle crouch bound to {@code C} by default:
 * press {@code C} to crouch, press {@code C} again to stand up.
 * Sprinting forward, diving, climbing, swimming, flying, mounting, or dying cleanly exits crouch;
 * pressing {@code C} while prone rises into crouch.
 */
@EventBusSubscriber(modid = HD2Mission.MOD_ID, value = Dist.CLIENT)
public final class CrouchClient {
    private CrouchClient() {}

    public static final KeyMapping KEY = new KeyMapping("key.hd2mission.crouch", KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_C, "key.categories.hd2mission.field");

    private static boolean crouched;
    private static boolean crouchAfterRise;
    private static int levelId;

    @SubscribeEvent
    public static void register(RegisterKeyMappingsEvent event) {
        event.register(KEY);
    }

    public static boolean isCrouched() {
        return crouched;
    }

    public static void clear() {
        crouched = false;
        crouchAfterRise = false;
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        clear();
        levelId = 0;
        KEY.setDown(false);
        while (KEY.consumeClick()) {}
    }

    @SubscribeEvent
    public static void onTick(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        int nextLevel = System.identityHashCode(mc.level);
        if (levelId != nextLevel) {
            clear();
            levelId = nextLevel;
        }

        boolean clicked = false;
        while (KEY.consumeClick()) clicked = true;

        var p = mc.player;
        if (p == null || !p.isAlive() || p.isSpectator() || p.isPassenger()) {
            clear();
            return;
        }
        if (crouchAfterRise && !DiveClient.isDiving()) {
            crouchAfterRise = false;
            if (!p.isSwimming() && !p.getAbilities().flying && !FieldBodyClient.isClimbing()) {
                crouched = true;
            }
        }
        if (mc.screen != null || !mc.isWindowActive() || mc.getCameraEntity() != p
                || EvacPanelClient.ownsPanel(p)) {
            return;
        }
        if (DiveClient.isProne()) {
            crouched = false;
            if (clicked && DiveClient.requestStandUp()) {
                crouchAfterRise = true;
            }
            return;
        }
        if (DiveClient.isDiving() || FieldBodyClient.isClimbing() || p.isSwimming() || p.getAbilities().flying) {
            crouched = false;
            return;
        }
        if (clicked) {
            crouched = !crouched;
            if (!crouched && mc.options.toggleCrouch().get()) {
                mc.options.keyShift.setDown(false);
            }
        }
    }

    @SubscribeEvent(priority = EventPriority.LOW)
    public static void onMovement(MovementInputUpdateEvent event) {
        var mc = Minecraft.getInstance();
        var p = mc.player;
        if (p == null || event.getEntity() != p) return;
        if (!p.isAlive() || p.isSpectator() || p.isPassenger() || p.isSwimming() || p.getAbilities().flying
                || DiveClient.isDiving() || FieldBodyClient.isClimbing()) {
            crouched = false;
            return;
        }
        var input = event.getInput();
        if (crouched && mc.options.keySprint.isDown() && (input.forwardImpulse > 0.0F || input.up)) {
            crouched = false;
            return;
        }
        if (crouched) {
            input.shiftKeyDown = true;
            p.setSprinting(false);
        }
    }
}
