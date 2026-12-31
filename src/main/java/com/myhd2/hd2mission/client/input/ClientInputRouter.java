package com.myhd2.hd2mission.client.input;

/**
 * Client keyboard and movement-lock router.
 *
 * <p>Replaces the 8-way {@code ||} chain in EvacPanelKeyboardMixin with an explicit, ordered
 * short-circuit handler chain. The order is identical to the original chain:
 * SocialClient -> DropWheelClient -> TacticalClient.mapKey -> ArmoryClient -> EvacPanelClient
 * (internally delegating to RadarPanelClient) -> LaunchClient -> StarMapClient -> SupplyPackClient.
 *
 * <p>Pure helpers (routing over supplied lists, movement-lock bitmasks and prompt text templates)
 * never touch Minecraft singletons so plain JUnit tests can exercise them offline.
 */
public final class ClientInputRouter {
    private ClientInputRouter() {
    }

    @FunctionalInterface
    public interface KeyHandler {
        boolean onKey(int key, int scan, int action);
    }

    /** Short-circuits on the first handler returning true. Pure over the supplied list. */
    public static boolean routeHandlers(java.util.List<KeyHandler> handlers, int key, int scan, int action) {
        for (KeyHandler handler : handlers) {
            if (handler.onKey(key, scan, action)) return true;
        }
        return false;
    }

    /** Lazy holder so loading ClientInputRouter for pure tests never initializes client screens. */
    private static final class Defaults {
        static final java.util.List<KeyHandler> HANDLERS = java.util.List.of(
                (key, scan, action) -> com.myhd2.hd2mission.client.social.SocialClient.key(key, action),
                (key, scan, action) -> com.myhd2.hd2mission.client.DropWheelClient.key(key, scan, action),
                (key, scan, action) -> com.myhd2.hd2mission.client.TacticalClient.mapKey(key, scan, action),
                com.myhd2.hd2mission.client.armory.ArmoryClient::key,
                (key, scan, action) -> com.myhd2.hd2mission.client.EvacPanelClient.key(key, scan, action),
                (key, scan, action) -> com.myhd2.hd2mission.client.launch.LaunchClient.key(key, scan, action),
                (key, scan, action) -> com.myhd2.hd2mission.client.starmap.StarMapClient.key(key, scan, action),
                (key, scan, action) -> com.myhd2.hd2mission.client.SupplyPackClient.key(key, action)
        );
    }

    /** Entry point called by EvacPanelKeyboardMixin (already scoped to the Minecraft window). */
    public static boolean onKey(int key, int scan, int action) {
        return routeHandlers(Defaults.HANDLERS, key, scan, action);
    }

    // ------------------------------------------------------------------ movement lock flags

    public static final int WASD = 1;
    public static final int JUMP = 1 << 1;
    public static final int SHIFT = 1 << 2;
    public static final int SPRINT = 1 << 3;

    public static boolean locks(int flags, int flag) {
        return (flags & flag) != 0;
    }

    /** EvacPanelClient lock: WASD + jump only — shift is deliberately KEPT (long-evac Shift+E). */
    public static int evacPanelMovementLock(boolean ownsPanel) {
        return ownsPanel ? WASD | JUMP : 0;
    }

    /** StarMapClient lock: WASD + jump + shift when screen/cinema active and local player. */
    public static int starMapMovementLock(boolean activeOrCinema, boolean localPlayer) {
        return activeOrCinema && localPlayer ? WASD | JUMP | SHIFT : 0;
    }

    /** LaunchClient lock: WASD + jump + shift when boarding/film active and local player. */
    public static int launchMovementLock(boolean enteredOrFilm, boolean localPlayer) {
        return enteredOrFilm && localPlayer ? WASD | JUMP | SHIFT : 0;
    }

    /** FieldBodyClient climb phase lock: WASD + jump plus entity sprint cleared by caller. */
    public static int climbMovementLock(boolean climbing) {
        return climbing ? WASD | JUMP | SPRINT : 0;
    }

    /** FieldBodyClient low-HP / broken-leg lock: sprint only (WASD and jump stay free). */
    public static int fieldSprintLock(boolean lowHealth, boolean brokenLeg) {
        return lowHealth || brokenLeg ? SPRINT : 0;
    }

    // ------------------------------------------------------------------ D5 interact key & labels

    private static final class InteractSupport {
        static boolean matches(int keyCode, int scan) {
            var mapping = com.myhd2.hd2objectives.client.ObjectiveHud.interactKey();
            return mapping != null && mapping.matches(keyCode, scan);
        }

        static String label() {
            return com.myhd2.hd2objectives.client.ObjectiveHud.interactLabel();
        }
    }

    /** D5=A unified interact key test (ObjectiveHud.interactKey, default E, user-rebindable). */
    public static boolean interactMatches(int keyCode, int scan) {
        return InteractSupport.matches(keyCode, scan);
    }

    /** Current translated label of ObjectiveHud.interactKey (defaults to "E"). */
    public static String interactLabel() {
        return InteractSupport.label();
    }

    // Pure prompt templates. With label = "E" each reproduces the pre-change literal verbatim.

    public static String armoryPrompt(String label) {
        return "[ " + label + " ]  军械库";
    }

    public static String interactBracket(String label, String suffix) {
        return "[" + label + "]" + suffix;
    }

    public static String promptWithLabel(String label, String suffix) {
        return label + suffix;
    }

    public static String evacShortPrompt(String label) {
        return label + "  短撤离 02:00";
    }

    public static String evacLongPrompt(String label) {
        return "Shift+" + label + "  长撤离 03:00";
    }

    public static String radarValvePrompt(String label) {
        return label + "  转动阀门";
    }

    public static String radarReleasePrompt(String label) {
        return "A  ↶     ↷  D     " + label + "  松开";
    }
}
