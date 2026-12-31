package com.myhd2.hd2mission.client.starmap;

import com.myhd2.hd2mission.starmap.SectorView;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BiFunction;

/** GUI units shared by the two cards, mouse picking and the sphere projection. */
record MissionCardLayout(int width, int height, float scale, Rect report, Rect mission,
                         Rect button, int centerWidth, boolean compact) {
    record Rect(int x, int y, int w, int h) {
        int right() { return x + w; }
        int bottom() { return y + h; }
        int cx() { return x + w / 2; }
        boolean contains(double px, double py) {
            return px >= x && px < right() && py >= y && py < bottom();
        }
    }

    static MissionCardLayout of(int width, int height) {
        float scale = Math.min(width / 600f, height / 336f);
        if (scale < 1) scale = Math.min(1, Math.min(width / 320f, height / 240f));
        scale = Math.max(1f / 320, scale);
        int w = Math.round(width / scale);
        int h = Math.round(height / scale);
        int edge = Math.clamp(w / 48, 5, 18);
        int leftWidth = Math.clamp(w * 29 / 100, 102, 186);
        int rightWidth = Math.clamp(w * 26 / 100, 102, 164);
        int leftHeight = Math.min(h - 66, 111 + leftWidth * 13 / 32);
        int rightHeight = Math.min(h - 66, 225);
        Rect report = new Rect(edge, (h - leftHeight) / 2 - 5, leftWidth, leftHeight);
        Rect mission = new Rect(w - edge - rightWidth, (h - rightHeight) / 2 - 3, rightWidth, rightHeight);
        Rect button = new Rect(mission.x + 5, mission.bottom() - 23, mission.w - 10, 18);
        // Keep the same clear corridor on Tab. A stationary pointer must not move the globe.
        int center = Math.max(0, (int) ((w - 2 * (edge + leftWidth + 3)) * scale));
        return new MissionCardLayout(w, h, scale, report, mission, button, center, w < 412);
    }

    boolean showsReport(boolean tab) { return !compact || tab; }
    boolean showsMission(boolean tab) { return !compact || !tab; }

    boolean choose(double x, double y, boolean tab) {
        return showsMission(tab) && button.contains(x / scale, y / scale);
    }

    boolean contains(double x, double y, boolean tab) {
        return showsMission(tab) && mission.contains(x / scale, y / scale)
                || showsReport(tab) && report.contains(x / scale, y / scale);
    }

    /** Never concatenate a network field into a texture or a translation key. */
    static String key(String id, boolean discovered) {
        if (id == null || id.length() != 3) return "unknown";
        String key = id.toLowerCase(Locale.ROOT);
        char type = key.charAt(0), a = key.charAt(1), b = key.charAt(2);
        if (a < '0' || a > '9' || b < '0' || b > '9') return "unknown";
        int index = (a - '0') * 10 + b - '0';
        if (index > 0 && (type == 'm' && index <= 10 || type == 's' && discovered && index <= 20)) return key;
        return "unknown";
    }

    /** A dispatch depends on all three frozen missions, independent of player focus and play order. */
    static String dispatch(List<SectorView.Slot> slots, boolean flare) {
        if (slots.size() != 3) return "dispatch";
        int mask = 0;
        for (var slot : slots) {
            String name = slot.template();
            int index = (name.charAt(1)-'0')*10 + name.charAt(2)-'0';
            mask |= 1 << index;
        }
        return switch (mask) {
            case 1<<1 -> flare ? "echo_flare" : "echo";
            case (1<<1)|(1<<6)|(1<<8) -> "dispatch_rift";
            case (1<<1)|(1<<2)|(1<<6) -> "dispatch_power";
            case (1<<1)|(1<<2)|(1<<8) -> "dispatch_tunnels";
            case (1<<2)|(1<<6)|(1<<8) -> "dispatch_crash";
            case (1<<2)|(1<<4)|(1<<5) -> "dispatch_industry";
            case (1<<3)|(1<<7)|(1<<9) -> "dispatch_ridge";
            case (1<<4)|(1<<8)|(1<<10) -> "dispatch_relay";
            case (1<<2)|(1<<5)|(1<<7) -> "dispatch_pressure";
            case (1<<3)|(1<<6)|(1<<10) -> "dispatch_archive";
            default -> "dispatch";
        };
    }

    /** Keep closing punctuation with the preceding Han character and do not split short English words. */
    static List<String> wrap(String text, int width, BiFunction<String, Integer, String> fit) {
        var result = new ArrayList<String>();
        String rest = text.strip();
        while (!rest.isEmpty()) {
            int n = fit.apply(rest, width).length();
            if (n >= rest.length()) {
                result.add(rest);
                break;
            }
            if (n == 0) n = Character.charCount(rest.codePointAt(0));
            if (n < rest.length()) {
                int space = rest.lastIndexOf(' ', n);
                if (space > 0 && rest.charAt(n) < 128) n = space;
                else if (n > Character.charCount(rest.codePointAt(0)) && "。，、！？”）】".indexOf(rest.charAt(n)) >= 0) {
                    n = rest.offsetByCodePoints(n, -1);
                }
            }
            result.add(rest.substring(0, n).stripTrailing());
            rest = rest.substring(n).stripLeading();
        }
        return result;
    }

    /** Rewards follow success order. A missed extraction need not have a personal credit. */
    static String tier(int completedMask, int claimedMask, int index) {
        int wins = Integer.bitCount(completedMask & 7);
        if (index == wins) return "next";
        if (index > wins) return "tier";
        return (claimedMask & 1 << index) == 0 ? "missed" : "claimed";
    }
}
