package com.myhd2.hd2mission.client.starmap;

import com.mojang.blaze3d.systems.RenderSystem;
import com.myhd2.hd2mission.client.starmap.MissionCardLayout.Rect;
import com.myhd2.hd2mission.starmap.SectorView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/** The briefing view is read-only. Only StarMapScreen can confirm the highlighted slot. */
@OnlyIn(Dist.CLIENT)
public final class MissionCards {
    private static final int GOLD = 0xffffdc42, WHITE = 0xfff5f7fa, ICE = 0xffbdd8e8, DARK = 0xff101a29;
    private static final Map<String, ResourceLocation> ART = art();
    private static final Chart[] CHARTS = new Chart[SectorView.SLOTS];

    private MissionCards() {}
    static void preload(net.minecraft.client.renderer.texture.TextureManager textures, java.util.concurrent.Executor executor) {
        for(var id:ART.values())textures.preload(id,executor);
    }

    private static Map<String, ResourceLocation> art() {
        var result = new HashMap<String, ResourceLocation>();
        for (String key : new String[]{"unknown", "vitality", "plate", "timer", "medal", "swarm", "flare", "cinder"}) {
            result.put(key, texture(key));
        }
        for (int i = 1; i <= 20; i++) {
            String suffix = i < 10 ? "0" + i : Integer.toString(i);
            result.put("s" + suffix, texture("s" + suffix));
            if (i <= 10) result.put("m" + suffix, texture("m" + suffix));
        }
        return Map.copyOf(result);
    }

    private static ResourceLocation texture(String key) {
        return ResourceLocation.fromNamespaceAndPath("hd2mission", "textures/gui/mission/" + key + ".png");
    }

    static int centerWidth(int width, int height) {
        return MissionCardLayout.of(width, height).centerWidth();
    }

    static boolean contains(int width, int height, double x, double y) {
        return contains(width, height, x, y, false);
    }

    static boolean contains(int width, int height, double x, double y, boolean showReport) {
        return MissionCardLayout.of(width, height).contains(x, y, showReport);
    }

    static boolean choose(int width, int height, double x, double y) {
        return choose(width, height, x, y, false);
    }

    static boolean choose(int width, int height, double x, double y, boolean showReport) {
        return MissionCardLayout.of(width, height).choose(x, y, showReport);
    }

    private static String text(String key, Object... args) {
        String resource = "hd2mission.sector." + key;
        return I18n.exists(resource) ? I18n.get(resource, args) : "等待舰队情报";
    }

    /** Safe on every HUD frame, without consulting the texture manager. */
    public static String title(String template) {
        String key = MissionCardLayout.key(template,false);
        String resource = "hd2mission.mission." + key + ".title";
        return !"unknown".equals(key) && I18n.exists(resource) ? I18n.get(resource) : text("pending");
    }

    static String dropLabel(String template) {
        String key = MissionCardLayout.key(template,false);
        String resource = "hd2mission.drop." + key;
        return !"unknown".equals(key) && I18n.exists(resource) ? I18n.get(resource) : text("pending");
    }

    /** Also used by revealed side objectives. Unknown or hidden entries share one neutral symbol. */
    public record Intel(String iconKey, String title, String briefing) {}

    public static Intel intelligence(String id, boolean discovered) {
        String key = MissionCardLayout.key(id, discovered);
        String prefix = "hd2mission.mission." + key;
        if (!"unknown".equals(key) && I18n.exists(prefix + ".title") && I18n.exists(prefix + ".briefing")
                && present(ART.get(key))) {
            return new Intel(key, I18n.get(prefix + ".title"), I18n.get(prefix + ".briefing"));
        }
        String waiting = text("pending");
        return new Intel("unknown", waiting, waiting);
    }

    private static boolean present(ResourceLocation location) {
        var manager = Minecraft.getInstance().getTextureManager();
        manager.getTexture(location);
        return manager.getTexture(location, null) != MissingTextureAtlasSprite.getTexture();
    }

    private static void image(GuiGraphics g, ResourceLocation texture, int x, int y, int w, int h, int rgb) {
        var color = RenderSystem.getShaderColor();
        float r = color[0], green = color[1], b = color[2], a = color[3];

        RenderSystem.enableBlend();
        try {
            g.setColor((rgb >> 16 & 255) / 255f, (rgb >> 8 & 255) / 255f, (rgb & 255) / 255f, 1);
            g.blit(texture, x, y, w, h, 0f, 0f, 1, 1, 1, 1);
        } finally {
            g.setColor(r, green, b, a);
            RenderSystem.defaultBlendFunc();
            RenderSystem.enableBlend();
        }
    }

    public static void symbol(GuiGraphics g, String key, int cx, int cy, int size, int rgb) {
        ResourceLocation texture = ART.get(key == null ? "unknown" : key);
        if (texture == null || !present(texture)) texture = ART.get("unknown");
        image(g, texture, cx - size / 2, cy - size / 2, size, size, rgb);
    }

    static void icon(GuiGraphics g, String template, int cx, int cy, int diameter,
                     boolean focused, boolean selected, boolean completed) {
        int d = Math.max(8, focused ? Math.round(diameter * 1.15f) : diameter);
        float r = d * .5f;
        var model = new Matrix4f(g.pose().last().pose()).translate(cx, cy, 0);
        if (selected || focused) {
            g.flush();
            LightMesh.batch(m -> {
                if (focused) m.ring(model, r * .72, r + 8, 0xcaffdf36, 0x00ffcb2e, false);
                m.ring(model, r + 1, r + 2.5, GOLD, GOLD, false);
                if (selected) m.ring(model, r + 4, r + 5, GOLD, GOLD, true);
            });
        }
        symbol(g, "plate", cx, cy, d, WHITE);
        String key = MissionCardLayout.key(template, false);
        symbol(g, key, cx, cy, Math.max(6, Math.round(d * .66f)), completed ? 0xff708086 : DARK);
        if (completed) {
            g.flush();
            float s = Math.max(5, r * .53f);
            model.translate(r * .58f, r * .60f, 0);
            LightMesh.batch(m -> {
                m.ring(model, 0, s + 1, DARK, DARK, false);
                m.ring(model, s - .5, s + .5, 0xff86ffd4, 0xff86ffd4, false);
                m.stroke(model, -.6f * s, 0, -.16f * s, .45f * s, 1.7f, WHITE);
                m.stroke(model, -.16f * s, .45f * s, .62f * s, -.4f * s, 1.7f, WHITE);
            });
        }
    }

    static void draw(GuiGraphics g, int width, int height, SectorView sector, int slot,
                     int mx, int my, String disabled) {
        draw(g, width, height, sector, slot, mx, my, disabled, false);
    }

    static void draw(GuiGraphics g, int width, int height, SectorView sector, int slot,
                     int mx, int my, String disabled, boolean showReport) {
        draw(g, width, height, sector, slot, mx, my, disabled, showReport, false);
    }

    static void draw(GuiGraphics g, int width, int height, SectorView sector, int slot,
                     int mx, int my, String disabled, boolean showReport, boolean hasActiveMission) {
        var layout = MissionCardLayout.of(width, height);
        Font font = Minecraft.getInstance().font;
        g.pose().pushPose();
        try {
            g.pose().scale(layout.scale(), layout.scale(), 1);
            header(g, font, layout, sector, slot);
            if (layout.showsReport(showReport)) report(g, font, layout.report(), sector);
            if (layout.showsMission(showReport)) {
                mission(g, font, layout, sector, slot, layout.choose(mx, my, showReport), disabled);
            }
            boolean selectable = layout.showsMission(showReport) && (disabled == null || disabled.isBlank())
                    && sector.available(slot) && slot < sector.slots().size() && sector.slots().get(slot).hasPreview();
            footer(g, font, layout, sector, selectable, hasActiveMission);
        } finally {
            g.pose().popPose();
        }
    }

    private static void header(GuiGraphics g, Font font, MissionCardLayout layout, SectorView sector, int slot) {
        int w = layout.width(), x = layout.report().x();
        g.fillGradient(0, 0, w, 36, 0xe4091220, 0x00091220);
        symbol(g, "swarm", x + 10, 15, 20, GOLD);
        g.fill(x + 23, 5, x + 24, 25, GOLD);
        int wins = Integer.bitCount(sector.completedMask() & 7);
        boolean repeated = sector.slots().size() == 3
                && sector.slots().stream().map(SectorView.Slot::template).distinct().count() < 3;
        String trial = repeated ? text("trial") + (slot >= 0 && slot < 3 ? "  ·  " + text("trial_slot", slot + 1) : "") : "";
        int left = w - x - font.width(trial) - 8;
        label(g, font, sector.name() + "  " + wins + "/3", x + 29, 4, left - x - 35, 1.20f, WHITE);
        g.drawString(font, text("control"), x + 29, 17, GOLD, false);
        if (!trial.isEmpty()) {
            g.fill(left, 6, w - x, 21, 0xcc413820);
            g.fill(left, 6, left + 1, 21, GOLD);
            g.drawString(font, trial, left + 4, 10, GOLD, false);
        }
    }

    private static void panel(GuiGraphics g, Rect box) {
        g.fill(box.x() + 2, box.y() + 3, box.right() + 2, box.bottom() + 3, 0x70020912);
        g.fillGradient(box.x(), box.y(), box.right(), box.bottom(), 0xf414202f, 0xf0243042);
        g.renderOutline(box.x(), box.y(), box.w(), box.h(), GOLD);
    }

    private static void report(GuiGraphics g, Font font, Rect box, SectorView sector) {
        panel(g, box);
        boolean flare = "flare".equals(sector.planetId());
        int banner = (box.w() - 6) * 13 / 32;
        image(g, ART.get(flare ? "flare" : "cinder"), box.x() + 3, box.y() + 3, box.w() - 6, banner, WHITE);
        String dispatch = text(MissionCardLayout.dispatch(sector.slots(),flare));
        int y = box.bottom() - 66;
        paragraph(g, font, dispatch, box.x() + 6, box.y() + banner + 8, box.w() - 12,
                y - box.y() - banner - 10);
        g.fill(box.x() + 6, y, box.right() - 6, y + 1, 0x495d819f);
        label(g, font, text("rewards"), box.x() + 6, y + 5, box.w() - 12, 1, WHITE);
        if (sector.rewards().size() != 3) return;
        for (int i = 0; i < 3; i++) {
            int x = box.x() + 4 + i * (box.w() - 6) / 3;
            int right = box.x() + 2 + (i + 1) * (box.w() - 6) / 3;
            String state = MissionCardLayout.tier(sector.completedMask(), sector.claimedMask(), i);
            boolean next = state.equals("next"), paid = state.equals("claimed");
            int color = next ? GOLD : paid ? 0xff91efcc : ICE;
            String tier = text("tier", i + 1);
            int center = (x + right) / 2;
            label(g, font, tier, Math.max(x, center - font.width(tier) / 2), y + 17, right - x, 1, color);
            if (!state.equals("tier")) {
                String status = text(state);
                label(g, font, status, Math.max(x, center - font.width(status) / 2), y + 54, right - x, 1, color);
            }
            g.fill(x, y + 29, right, y + 51, next ? 0x83564922 : 0x61486179);
            if (next) g.renderOutline(x, y + 29, right - x, 22, GOLD);
            int icon = right - x >= 38 ? 15 : 11;
            String count = Integer.toString(sector.rewards().get(i));
            int offset = Math.max(1, (right - x - icon - font.width(count) - 2) / 2);
            symbol(g, "medal", x + offset + icon / 2, y + 40, icon, GOLD);
            int tx = x + offset + icon + 1;
            label(g, font, count, tx, y + 36, right - tx - 1, 1, WHITE);
        }
    }

    private static void mission(GuiGraphics g, Font font, MissionCardLayout layout, SectorView sector,
                                int index, boolean hover, String disabled) {
        Rect box = layout.mission(), button = layout.button();
        panel(g, box);
        SectorView.Slot slot = index >= 0 && index < sector.slots().size() ? sector.slots().get(index) : null;
        int x = box.x() + 6, y = box.y(), room = box.w() - 12;
        boolean done = slot != null && (sector.completedMask() & 1 << index) != 0;
        Intel intel = intelligence(slot == null ? null : slot.template(), false);
        g.fill(box.x() + 1, y + 1, box.right() - 1, y + 19, 0x65081220);
        symbol(g, intel.iconKey(), x + 6, y + 10, 14, GOLD);
        String time = slot != null && slot.minutes() > 0 ? text("minutes", slot.minutes()) : text("unconfirmed");
        String faction = text("faction");
        int timer = Math.min(font.width(time), Math.round((room - 26) * (float) font.width(time)
                / Math.max(1, font.width(time) + font.width(faction))));
        int tx = box.right() - 6 - timer;
        label(g, font, faction, x + 14, y + 6, tx - x - 26, 1, GOLD);
        symbol(g, "timer", tx - 6, y + 10, 10, GOLD);
        label(g, font, time, tx, y + 6, timer, 1, GOLD);
        label(g, font, intel.title(), x, y + 23, room, 1.30f, GOLD);
        int body = y + 39;
        int available = button.y() - body - 8;
        int used = paragraph(g, font, intel.briefing(), x, body, room, Math.min(63, available - 48));
        int mapTop = body + used + 3;
        int mapEnd = button.y() - 5;
        int d = Math.min(room, mapEnd - mapTop);
        Chart chart = slot == null ? null : chart(index, slot);
        if (chart != null) {
            int top = mapTop + (mapEnd - mapTop - d) / 2;
            g.fill(x, top, x + room, top + d, 0x5d111d2a);
            int step = Math.max(6, d / 8);
            for (int col = box.cx() % step + (x / step) * step; col < x + room; col += step) {
                if (col >= x) g.fill(col, top, col + 1, top + d, 0x214c7da4);
            }
            for (int row = top; row <= top + d; row += step) g.fill(x, row, x + room, row + 1, 0x214c7da4);
            image(g, chart.texture(), box.cx() - d / 2, top, d, d, WHITE);
        } else {
            label(g, font, text("map_pending"), x, (mapTop + mapEnd) / 2, room, 1, ICE);
        }
        String reason = disabled == null ? "" : disabled;
        if (reason.isBlank() && done) reason = text("complete");
        if (reason.isBlank() && slot == null) reason = text("pending");
        if (reason.isBlank() && !sector.available(index)) reason = text("locked");
        if (reason.isBlank() && chart == null) reason = text("map_pending");
        boolean enabled = reason.isBlank();
        String action = enabled ? text("select") : reason;
        int fill = enabled ? hover ? 0xffffef9b : GOLD : 0x94596e80;
        g.fill(button.x(), button.y(), button.right(), button.bottom(), fill);
        label(g, font, action, Math.max(button.x() + 3, box.cx() - font.width(action) / 2),
                button.y() + 5, button.w() - 6, 1, enabled ? DARK : WHITE);
    }

    private static void footer(GuiGraphics g, Font font, MissionCardLayout layout, SectorView sector,
                               boolean selectable, boolean hasActiveMission) {
        int w = layout.width(), y = layout.height(), left = layout.report().x();
        g.fillGradient(0, y - 35, w, y, 0x00041122, 0xf0091120);
        int pending = 0;
        for (int slot = 0; slot < SectorView.SLOTS; slot++) if (sector.available(slot)) pending++;
        String status = text("difficulty", sector.difficulty()) + "    " + text("available", pending)
                + "    " + text("samples");
        int x = (w - font.width(status)) / 2;
        g.fill(x - 5, y - 31, w - x + 5, y - 17, 0xde44232c);
        g.fill(x - 5, y - 31, w - x + 5, y - 30, 0xffd7a396);
        g.drawString(font, status, x, y - 27, WHITE, false);
        String actions = text("next_key") + (selectable ? "    " + text("choose_key") : "")
                + (layout.compact() ? "    " + text("tab") : "");
        String back = text(hasActiveMission ? "cancel" : "back");
        int room = w - left * 2 - font.width(back) - 10;
        if (layout.compact() && font.width(actions) > room) {
            actions = "← →" + (selectable ? "   Enter" : "") + "   " + text("tab");
        }
        label(g, font, actions, left, y - 12, room, 1, ICE);
        g.drawString(font, back, w - left - font.width(back), y - 12, GOLD, false);
    }

    private static void label(GuiGraphics g, Font font, String line, int x, int y, int width, float factor, int color) {
        if (width <= 0 || line.isBlank()) return;
        float scale = Math.min(factor, (float) width / Math.max(1, font.width(line)));
        scale = Math.max(.72f, scale);
        if (font.width(line) * scale > width + .1) {
            line = font.plainSubstrByWidth(line, Math.max(1, (int) (width / scale) - font.width("…"))) + "…";
        }
        g.pose().pushPose();
        try {
            g.pose().translate(x, y, 0);
            g.pose().scale(scale, scale, 1);
            g.drawString(font, line, 0, 0, color, false);
        } finally {
            g.pose().popPose();
        }
    }

    private static int paragraph(GuiGraphics g, Font font, String value, int x, int y, int width, int height) {
        var lines = MissionCardLayout.wrap(value, width, font::plainSubstrByWidth);
        int dy = font.lineHeight + 1;
        float scale = 1;
        while (lines.size() * dy * scale > height && scale > .66f) {
            scale -= .05f;
            lines = MissionCardLayout.wrap(value, (int) (width / scale), font::plainSubstrByWidth);
        }
        g.pose().pushPose();
        try {
            g.pose().translate(x, y, 0);
            g.pose().scale(scale, scale, 1);
            int count = Math.min(lines.size(), (int) (height / scale / dy));
            for (int i = 0; i < count; i++) g.drawString(font, lines.get(i), 0, i * dy, WHITE, false);
            return (int) Math.ceil(count * dy * scale);
        } finally {
            g.pose().popPose();
        }
    }

    private record Chart(SectorView.Slot slot, byte[] data, ResourceLocation texture) {}

    /** At most one texture per slot. Never re-upload an unchanged map for a new session snapshot. */
    private static Chart chart(int index, SectorView.Slot slot) {
        Chart previous = CHARTS[index];
        if (previous != null && previous.slot() == slot) return previous;
        byte[] data = slot.preview();
        if (previous != null && Arrays.equals(previous.data(), data)) {
            return CHARTS[index] = new Chart(slot, data, previous.texture());
        }
        release(index);
        var preview = MissionPreview.read(data);
        if (preview == null) return null;
        var id = ResourceLocation.fromNamespaceAndPath("hd2mission", "sector_map_" + index);
        var tex = new DynamicTexture(MissionPreview.SIZE, MissionPreview.SIZE, false);
        var pixels = tex.getPixels();
        for (int z = 0; z < MissionPreview.SIZE; z++) for (int x = 0; x < MissionPreview.SIZE; x++) {
            int c = preview.pixel(x, z);
            pixels.setPixelRGBA(x, z, c & 0xff00ff00 | (c & 255) << 16 | (c >> 16 & 255));
        }
        tex.upload();
        tex.setFilter(true, false);
        Minecraft.getInstance().getTextureManager().register(id, tex);
        return CHARTS[index] = new Chart(slot, data, id);
    }

    private static void release(int index) {
        Chart chart = CHARTS[index];
        if (chart != null) Minecraft.getInstance().getTextureManager().release(chart.texture());
        CHARTS[index] = null;
    }

    static void close() {
        for (int i = 0; i < CHARTS.length; i++) release(i);
    }
}
