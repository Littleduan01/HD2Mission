package com.myhd2.hd2mission.client.starmap;

import com.myhd2.hd2mission.starmap.SectorView;
import com.myhd2.hd2mission.starmap.StarCatalog.Mission;

import java.util.UUID;

/** One visit to the close-up, independent of the authority's selected mission.
 * Only a connected press and release, or explicit keyboard activation, commits. */
final class SectorChoice {
    static final int NOTHING = -1, CHOOSE = 3, CANCEL = 4, SWITCH = 5;
    final SectorGlobe globe;
    private SectorView view;
    private int detail, focus = -1, pressed = -1;
    private double startX, startY;
    private boolean dragged, warning, accept;

    SectorChoice(Mission entry, SectorView summary, UUID selected, int slot) {
        globe = new SectorGlobe(entry);
        view = summary;
        if (view.requiredSlot() >= 0) detail = view.requiredSlot();
        else if (view.id().equals(selected) && valid(slot)) detail = slot;
        else while (detail < SectorGlobe.COUNT - 1 && complete(detail)) detail++;
    }

    int detail() { return detail; }
    int focus() { return focus; }
    boolean warning() { return warning; }
    boolean accept() { return accept; }
    SectorView view() { return view; }
    boolean loaded() { return view.slots().size() == SectorGlobe.COUNT; }
    boolean prepared() {
        if (!loaded()) return false;
        for (var s : view.slots()) if (!s.hasPreview()) return false;
        return true;
    }

    /** An async detail result can fill only the summary that requested it.
     * Never carry a switch confirmation across a change of version or warning. */
    boolean refresh(SectorView next) {
        if (next == null || !next.id().equals(view.id()) || next.revision() != view.revision()
                || !next.missionId().equals(view.missionId()) || !next.planetId().equals(view.planetId())
                || next.completedMask() != view.completedMask() || next.difficulty() != view.difficulty()
                || !next.warning().equals(view.warning()) || next.requiredSlot() != view.requiredSlot()
                || !next.rewards().equals(view.rewards())) return false;
        if (loaded()) {
            if (next.slots().isEmpty()) return false;
            for (int i=0;i<SectorGlobe.COUNT;i++) {
                var a = view.slots().get(i);
                var b = next.slots().get(i);
                if (!a.id().equals(b.id()) || !a.template().equals(b.template()) || a.minutes()!=b.minutes()
                        || a.hasPreview() && !a.equals(b)) return false;
            }
        }
        if (!next.slots().isEmpty()) {
            boolean first = !loaded();
            view = next;
            if (first && view.requiredSlot() >= 0) detail = view.requiredSlot();
        }
        return true;
    }

    private static boolean valid(int slot) { return slot >= 0 && slot < SectorGlobe.COUNT; }
    boolean complete(int slot) { return valid(slot) && (view.completedMask() & (1 << slot)) != 0; }
    String disabled() {
        if (!loaded()) return "等待舰队情报";
        if (complete(detail)) return "任务已完成";
        if (view.requiredSlot() >= 0 && detail != view.requiredSlot()) return "请选择队长的任务";
        if (!view.slots().get(detail).hasPreview()) return "正在绘制地形…";
        return "";
    }

    void hover(int hit) {
        if (warning || pressed != NOTHING) return;
        focus = valid(hit) ? hit : NOTHING;
        if (focus != NOTHING) detail = focus;
    }

    void cycle(int step) {
        if (warning) accept = !accept;
        else focus = detail = Math.floorMod(detail + step, SectorGlobe.COUNT);
        pressed = NOTHING;
    }

    void press(int hit, double x, double y) {
        pressed = hit;
        startX = x;
        startY = y;
        dragged = false;
    }

    void move(double x, double y) {
        if (Math.hypot(x-startX,y-startY) >= 3) dragged = true;
    }

    int release(int hit, double x, double y) {
        move(x,y);
        int action = !dragged && pressed == hit ? hit : NOTHING;
        pressed = NOTHING;
        return action;
    }

    void dismiss() {
        warning = accept = false;
        pressed = NOTHING;
    }

    /** Returns true only for the final, sendable action. Keyboard defaults to
     * cancel at the irreversible-interruption prompt, including key repeat. */
    boolean activate(int hit) {
        if (!loaded() || !globe.ready() || hit == NOTHING) return false;
        if (warning) {
            if (hit == CANCEL) dismiss();
            return hit == SWITCH && disabled().isEmpty();
        }
        if (valid(hit)) focus = detail = hit;
        else if (hit != CHOOSE) return false;
        if (!disabled().isEmpty()) return false;
        if (view.warning().isBlank()) return true;
        warning = true;
        accept = false;
        return false;
    }
}
