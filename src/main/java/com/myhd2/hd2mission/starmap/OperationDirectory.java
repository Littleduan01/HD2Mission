package com.myhd2.hd2mission.starmap;


import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import com.myhd2.hd2protocol.OperationBinding;

/** Frozen Proxy directory read from this visit's private player PDC, never from a client packet. */
final class OperationDirectory {
    static final OperationDirectory EMPTY = new OperationDirectory(List.of());
    private final List<SectorView> entries;
    private final SectorView current;

    private OperationDirectory(List<SectorView> entries) {
        this.entries = List.copyOf(entries);
        this.current = entries.stream().filter(SectorView::active).findFirst().orElse(null);
    }

    boolean ready() { return !entries.isEmpty(); }
    SectorView current() { return current; }
    List<SectorView> entries() { return entries; }

    SectorView get(UUID id) {
        for (SectorView sector : entries) if (sector.id().equals(id)) return sector;
        return null;
    }

    /** Shared missions keep the captain's three layouts; only the member's own claimed tiers and consent apply. */
    SectorView forPlayer(SectorView target, int requiredSlot) {
        SectorView mine = get(target.id());
        // A team mate may have refreshed while the leader still has the pre-settlement snapshot.
        // Never project their new claimed tiers onto that stale mask or clear progress by downgrading.
        if (mine != null && (mine.revision() != target.revision() || mine.completedMask() != target.completedMask()
                || !mine.missionId().equals(target.missionId()) || mine.difficulty() != target.difficulty()
                || !mine.rewards().equals(target.rewards()) || !mine.slots().equals(target.slots()))) return null;
        boolean same = current != null && current.id().equals(target.id());
        String warning = current == null || same ? "" : "开始新战区后，将无法返回" + current.name()
                + "（已完成 " + Integer.bitCount(current.completedMask()) + "/3）。已获得的奖励保留。";
        return new SectorView(target.name(), target.id(), target.revision(), target.completedMask(),
                target.rewards(), target.slots(), warning, target.planetId(), target.missionId(), same,
                target.difficulty(), mine == null ? 0 : mine.claimedMask(), requiredSlot);
    }

    OperationBinding binding(SectorView target, int slot) {
        if (!ready() || target == null || !target.available(slot) || target.slots().size() != 3) return null;
        boolean switching = current != null && !current.id().equals(target.id());
        SectorView.Slot layout = target.slots().get(slot);
        return new OperationBinding(target.id(),target.revision(),slot,layout.id(),layout.template(),1,
                target.difficulty(),switching ? current.id() : null,switching ? current.revision() : 0);
    }

    static OperationDirectory parse(String text, StarCatalog catalog) {
        if (text == null || text.length() > 4096 || !text.startsWith("1~"))
            throw new IllegalArgumentException("operation directory version");
        var rows = text.split("~", 8);
        if (rows.length != 7) throw new IllegalArgumentException("operation directory count");
        var all = new ArrayList<SectorView>();
        var points = new HashSet<String>();
        var ids = new HashSet<UUID>();
        boolean active = false;
        for (int i = 1; i < rows.length; ++i) {
            String[] f = rows[i].split("[|]", 17);
            if (f.length != 16 || !points.add(f[0])) throw new IllegalArgumentException("operation directory row");
            String planet = f[0].startsWith("cinder_") ? "cinder" : "flare";
            StarCatalog.Planet p = catalog.planet(planet);
            StarCatalog.Mission m = p == null ? null : p.mission(f[0]);
            if (m == null || !"SECTOR".equals(m.content()) || !catalog.selectable(planet,m.id()))
                throw new IllegalArgumentException("unknown sector");
            UUID id = id(f[1], ids);
            long revision = Long.parseLong(f[2]);
            if (revision <= 0 || !Long.toString(revision).equals(f[2])) throw new IllegalArgumentException("revision");
            boolean current = "1".equals(f[5]);
            if (current ? active : !"0".equals(f[5])) throw new IllegalArgumentException("active sector");
            active |= current;
            if (!"10".equals(f[6])) throw new IllegalArgumentException("unknown difficulty");
            List<Integer> rewards = List.of(number(f[7]), number(f[8]), number(f[9]));
            if (!OperationBinding.validTrio(f[13],f[14],f[15])) throw new IllegalArgumentException("sector templates");
            var slots = new ArrayList<SectorView.Slot>(3);
            for (int j = 0; j < 3; ++j) {
                slots.add(new SectorView.Slot(id(f[10 + j], ids),f[13 + j],OperationBinding.minutes(f[13 + j])));
            }
            all.add(new SectorView(m.title(),id,revision,number(f[3]),rewards,slots,"",planet,m.id(),
                    current,10,number(f[4])));
        }
        return new OperationDirectory(all);
    }

    private static int number(String raw) {
        int result = Integer.parseInt(raw);
        if (!Integer.toString(result).equals(raw)) throw new IllegalArgumentException("operation number");
        return result;
    }

    private static UUID id(String raw, HashSet<UUID> ids) {
        UUID id = UUID.fromString(raw);
        if (!id.toString().equals(raw) || !ids.add(id)) throw new IllegalArgumentException("operation UUID");
        return id;
    }
}
