package com.myhd2.hd2mission.core;

/**
 * Pure-JDK radial drop wheel state (Hold X): tracks a normalized 2D cursor offset
 * relative to the wheel center and resolves left (backpack) vs right (support weapon)
 * with a central deadzone so releasing without moving cancels safely.
 */
public final class DropWheelState {
    public enum Slot {
        NONE,
        BACKPACK,
        SUPPORT_WEAPON
    }

    /** Normalized deadzone radius relative to the wheel outer radius. */
    public static final double DEADZONE = 0.24D;
    /** Maximum normalized cursor travel radius. */
    public static final double MAX_RADIUS = 1.0D;

    private double cursorX;
    private double cursorY;

    public void reset() {
        cursorX = 0.0D;
        cursorY = 0.0D;
    }

    public double cursorX() {
        return cursorX;
    }

    public double cursorY() {
        return cursorY;
    }

    public void move(double dx, double dy) {
        if (!Double.isFinite(dx) || !Double.isFinite(dy)) return;
        double nx = cursorX + dx;
        double ny = cursorY + dy;
        double dist = Math.hypot(nx, ny);
        if (dist > MAX_RADIUS) {
            double scale = MAX_RADIUS / dist;
            nx *= scale;
            ny *= scale;
        }
        cursorX = nx;
        cursorY = ny;
    }

    public Slot selection() {
        return classify(cursorX, cursorY);
    }

    public static Slot classify(double x, double y) {
        if (!Double.isFinite(x) || !Double.isFinite(y)) return Slot.NONE;
        if (Math.hypot(x, y) < DEADZONE) return Slot.NONE;
        return x < 0.0D ? Slot.BACKPACK : Slot.SUPPORT_WEAPON;
    }
}
