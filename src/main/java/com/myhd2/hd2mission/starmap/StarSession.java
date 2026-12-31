package com.myhd2.hd2mission.starmap;


import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.LinkedHashSet;
import java.util.UUID;
import com.myhd2.hd2protocol.OperationBinding;

/**
 * Server-thread state of one visit. Confirming changes only the immutable selection.
 * The temporary operator session and the last successful receipt have separate lifetimes.
 */
public final class StarSession {
    public static final int OPEN = 0, CONFIRM = 1, CLOSE = 2, SYNC = 3, CANCEL = 4, DETAIL = 5;
    public static final int AVAILABLE = 0, OPENED = 1, ACCEPTED = 2, REJECTED = 3,
            CLOSED = 4, SNAPSHOT = 5, CLEARED = 6;
    public static final UUID NONE = new UUID(0, 0);
    public static final int TIMEOUT = 20 * 300;

    public record Request(int action, UUID visitId, UUID sessionId, int version,
                          String planetId, String missionId, UUID requestId,
                          UUID sectorId, long sectorRevision, int slot, boolean switchConfirmed) {
        public Request(int action, UUID visitId, UUID sessionId, int version,
                       String planetId, String missionId, UUID requestId) {
            this(action,visitId,sessionId,version,planetId,missionId,requestId,NONE,0,-1,false);
        }
    }
    public record Reply(int kind, UUID sessionId, UUID requestId, String reason) {}
    public record Selection(String planetId, String missionId, long revision, long startedAt,
                            OperationBinding operation) {
        public Selection(String planetId, String missionId, long revision, long startedAt) {
            this(planetId,missionId,revision,startedAt,null);
        }
    }

    private final StarVisit visit;
    private final LinkedHashSet<UUID> recentOpens = new LinkedHashSet<>();
    private StarCatalog catalog;
    private UUID active = NONE;
    private long expires;
    private Request receipt;
    private Request cancelReceipt;
    private Selection selection = new Selection("", "", 0, 0);
    private long nextRefill;
    private int tokens;
    private final long[] logAfter = new long[CLEARED + 1];
    private long loggedRevision;
    private OperationDirectory directory = OperationDirectory.EMPTY;
    private String published;
    private SectorView squad;
    private SectorView detail;
    private String previewKey;
    private UUID detailRequest = NONE;
    private long previewExpires;

    public StarSession(StarVisit visit, StarCatalog catalog) {
        if (!visit.unlocked()) throw new IllegalArgumentException("Arrival in progress");
        this.visit = visit;
        this.catalog = catalog;
    }

    public StarVisit visit() { return visit; }
    public StarCatalog catalog() { return catalog; }
    public Selection selection() { return selection; }
    public boolean operating() { return !active.equals(NONE); }

    /** Mirrors the Destroyer Host's mission selection directly onto a guest sharing the same ship. */
    public void mirrorHost(Selection source) {
        if (source == null) return;
        this.selection = source;
        this.active = NONE;
        clearDetails();
        this.receipt = null;
        this.cancelReceipt = null;
    }

    /** Update only when the authenticated Proxy publication changed. Never downgrade to TEST. */
    public boolean publish(String raw) {
        if (Objects.equals(published,raw) || !catalog.usesSectors()) return false;
        published = raw == null || raw.length() > 4096 ? null : raw;
        try {
            directory = OperationDirectory.parse(published,catalog);
        } catch (IllegalArgumentException invalid) {
            directory = OperationDirectory.EMPTY;
        }
        clearDetails();
        receipt = null;
        cancelReceipt = null;
        if (squad != null) {
            var updated = directory.ready() ? directory.forPlayer(squad,squad.requiredSlot()) : null;
            // Never reinterpret a withdrawn party choice as a personal selection of the same coordinates.
            if (updated == null) leaveSquad();
            else squad = updated;
        }
        if (selection.operation != null && !validSelection()) clearSelection();
        return true;
    }

    public boolean directoryReady() { return directory.ready(); }
    public boolean matchesPublication(String raw) { return directory.ready() && published.equals(raw); }
    public UUID activeSession() { return active; }

    /** A valid v1 destination or the current authenticated v2 slot, including per-member switch consent. */
    public boolean validSelection() {
        if (!catalog.selectable(selection.planetId,selection.missionId)) return false;
        var mission = catalog.planet(selection.planetId).mission(selection.missionId);
        var binding = selection.operation;
        if ("TEST".equals(mission.content())) return binding == null;
        if (binding == null) return false;
        var sector = target(binding.sectorId());
        return sector != null && sector.missionId().equals(selection.missionId)
                && sector.planetId().equals(selection.planetId)
                && binding.equals(directory.binding(sector,binding.slot()));
    }

    public List<SectorView> sectors() {
        if (!directory.ready()) return List.of();
        var available = squad == null ? directory.entries() : List.of(squad);
        var result = new ArrayList<SectorView>(available.size());
        for (var entry : available) {
            if (detail != null && detail.id().equals(entry.id())) result.add(detail);
            else result.add(directory.forPlayer(entry,entry.requiredSlot()).withSlots(List.of()));
        }
        return List.copyOf(result);
    }

    private SectorView target(UUID id) {
        if (squad != null) return squad.id().equals(id) ? squad : null;
        var entry = directory.get(id);
        return entry == null ? null : directory.forPlayer(entry,-1);
    }

    private void clearSelection() {
        selection = new Selection("", "", selection.revision + 1, 0);
        receipt = null;
        cancelReceipt = null;
    }

    private void clearDetails() {
        detail = null;
        previewKey = null;
        detailRequest = NONE;
        previewExpires = 0;
    }

    /** Private bridge key. The terrain job runs in HD2Game on a bounded worker, never on this thread. */
    public String previewKey() { return previewKey; }

    public Reply publishPreview(String raw, long now) {
        if (previewKey == null || !operating() || detail == null) return null;
        if (now >= previewExpires) {
            var reply = new Reply(REJECTED,active,detailRequest,"地形预览超时，请重新选择战区");
            clearDetails();
            return reply;
        }
        if (raw == null || raw.length() > 3000 || !raw.startsWith(previewKey + "~")) return null;
        try {
            var values = raw.split("~", 5);
            if (values.length != 4) throw new IllegalArgumentException("map count");
            var slots = new ArrayList<SectorView.Slot>(3);
            for (int i = 0; i < 3; ++i) {
                var slot = detail.slots().get(i);
                if (values[i+1].isEmpty() || values[i+1].length() > 832) throw new IllegalArgumentException("map length");
                slots.add(new SectorView.Slot(slot.id(),slot.template(),slot.minutes(),
                        Base64.getDecoder().decode(values[i+1])));
            }
            detail = detail.withSlots(slots);
            previewKey = null;
            return new Reply(SNAPSHOT,active,detailRequest,"");
        } catch (IllegalArgumentException invalid) {
            var reply = new Reply(REJECTED,active,detailRequest,"任务地形无法生成，请重新选择战区");
            clearDetails();
            return reply;
        }
    }

    /** Return only the captain's actual frozen choice. View data cannot manufacture a slot. */
    public SectorView selectedSector() {
        var binding = selection.operation;
        return binding != null && validSelection() ? target(binding.sectorId()) : null;
    }

    public boolean inSquad() { return squad != null; }

    public boolean needsConfirmation() {
        return squad != null && !squad.warning().isEmpty() && !validSelection();
    }

    public boolean follows(OperationBinding leader) {
        return squad != null && leader != null && leader.slot() == squad.requiredSlot()
                && leader.revision() == squad.revision() && leader.sectorId().equals(squad.id())
                && leader.layoutId().equals(squad.slots().get(squad.requiredSlot()).id());
    }

    /** Clear an abandoned party's borrowed slot as soon as the roster changes. */
    public boolean leaveSquad() {
        if (squad == null) return false;
        squad = null;
        clearDetails();
        clearSelection();
        return true;
    }

    /** Mirrors the frozen captain's choice but never copies the captain's consent. */
    public Reply follow(SectorView source, Selection captain, long now) {
        if (source == null || captain == null || captain.operation == null || !directory.ready()) return null;
        var binding = captain.operation;
        if (source.slots().size() != 3 || !source.id().equals(binding.sectorId()) || !source.available(binding.slot())
                || !source.planetId().equals(captain.planetId) || !source.missionId().equals(captain.missionId)
                || !source.slots().get(binding.slot()).id().equals(binding.layoutId())
                || source.revision() != binding.revision()) return null;
        SectorView shared = directory.forPlayer(source,binding.slot());
        if (shared == null) return leaveSquad() ? available() : null;
        if (follows(binding) && (validSelection() || needsConfirmation())) return null;
        active = NONE;
        clearDetails();
        clearSelection();
        squad = shared;
        if (squad.warning().isEmpty()) {
            selection = new Selection(captain.planetId,captain.missionId,selection.revision,now,
                    directory.binding(squad,binding.slot()));
        }
        return available();
    }

    /** Check before reading the bridge or doing any ray tests. Tick clock is server-owned. */
    public boolean allow(long now) {
        if (now >= nextRefill) {
            nextRefill = now + 20;
            tokens = 8;
        }
        if (tokens == 0) return false;
        tokens--;
        return true;
    }

    /** At most one line per transition type per second. Never report a replay as a new choice. */
    public boolean logTransition(Reply reply, long now) {
        int kind = reply.kind;
        if (kind == REJECTED || kind == SNAPSHOT) return false;
        if (kind == ACCEPTED) {
            if (loggedRevision == selection.revision) return false;
            loggedRevision = selection.revision;
        }
        if (now < logAfter[kind]) return false;
        logAfter[kind] = now + 20;
        return true;
    }

    /** Only called by the server for a consenting follower in a private deck. */
    public Reply follow(Selection target, long now) {
        if (target == null || target.operation != null) return null;
        if (squad != null) {
            active = NONE;
            leaveSquad();
            if (target.planetId.isEmpty()) return available();
        }
        if (operating() || selection.planetId.equals(target.planetId)
                && selection.missionId.equals(target.missionId)) return null;
        if (!target.planetId.isEmpty() && !catalog.selectable(target.planetId, target.missionId)) return null;
        receipt = null;
        cancelReceipt = null;
        selection = new Selection(target.planetId, target.missionId, selection.revision + 1, now);
        return available();
    }

    public Reply available() { return new Reply(AVAILABLE, NONE, NONE, ""); }
    public Reply cleared() { return new Reply(CLEARED, active, NONE, ""); }

    public Reply interrupt(String reason) {
        if (!operating()) return null;
        UUID old = active;
        active = NONE;
        clearDetails();
        return new Reply(CLOSED, old, NONE, reason);
    }

    public Reply maintain(long now, boolean inRange) {
        if (!operating()) return null;
        if (now >= expires) return interrupt("操作已超时，请重新打开星图");
        return inRange ? null : interrupt("已离开控制台");
    }

    /** The new catalog can invalidate a session, but still-valid confirmed choices survive. */
    public Reply reload(StarCatalog next) {
        catalog = next;
        clearDetails();
        squad = null;
        directory = OperationDirectory.EMPTY;
        published = null;
        receipt = null;
        cancelReceipt = null;
        if (!selection.planetId.isEmpty() && !validSelection()) {
            selection = new Selection("", "", selection.revision + 1, 0);
        }
        Reply closed = interrupt("星图目录已更新，请重新打开");
        return closed == null ? available() : closed;
    }

    public Reply handle(Request r, long now, boolean validPosition) {
        if (r.requestId.equals(NONE)) return null;
        if (r.action == SYNC && (visit.id().equals(r.visitId) || r.visitId.equals(NONE))) {
            return new Reply(SNAPSHOT, active, r.requestId, "");
        }
        if (!visit.id().equals(r.visitId)) return null;
        if (r.action == CLOSE) {
            if (!operating() || !active.equals(r.sessionId)) return null;
            active = NONE;
            clearDetails();
            return new Reply(CLOSED, r.sessionId, r.requestId, "");
        }
        if (r.action != OPEN && r.action != CONFIRM && r.action != CANCEL && r.action != DETAIL) return null;
        if (r.version != catalog.version()) return reject(r, "星图目录已更改");
        if (r.action == OPEN) {
            if (!r.sessionId.equals(NONE) || !r.planetId.isEmpty() || !r.missionId.isEmpty()) return null;
            if (recentOpens.contains(r.requestId)) return null;
            if (operating() && now < expires) return reject(r, "控制台正在使用");
            if (!validPosition) return reject(r, "请靠近并瞄准星图控制台");
            if (recentOpens.size() == 32) recentOpens.removeFirst();
            recentOpens.add(r.requestId);
            clearDetails();
            active = UUID.randomUUID();
            expires = now + TIMEOUT;
            return new Reply(OPENED, active, r.requestId, "");
        }
        if (r.action == CANCEL) {
            if (!r.planetId.isEmpty() || !r.missionId.isEmpty()) return null;
            if (selection.planetId.isEmpty() && selection.missionId.isEmpty() && r.equals(cancelReceipt)) {
                return new Reply(ACCEPTED, r.sessionId, r.requestId, "");
            }
            if (!operating() || !active.equals(r.sessionId)) return reject(r, "操作已失效，请重新打开星图");
            if (now >= expires) return interrupt("操作已超时，请重新打开星图");
            if (!validPosition) return reject(r, "请回到星图控制台");
            if (selection.planetId.isEmpty() && selection.missionId.isEmpty()) {
                return reject(r, "当前没有待取消的任务");
            }
            selection = new Selection("", "", selection.revision + 1, 0);
            clearDetails();
            receipt = null;
            cancelReceipt = r;
            expires = now + TIMEOUT;
            return new Reply(ACCEPTED, r.sessionId, r.requestId, "");
        }
        // Only replay the actual, unmodified accepted request. A later session is never closed by it.
        if (!operating() && r.equals(receipt)) return new Reply(ACCEPTED, r.sessionId, r.requestId, "");
        if (!operating() || !active.equals(r.sessionId)) return reject(r, "操作已失效，请重新打开星图");
        if (now >= expires) return interrupt("操作已超时，请重新打开星图");
        if (!validPosition) return reject(r, "请回到星图控制台");
        if (receipt != null && receipt.requestId.equals(r.requestId)) return reject(r, "请重新确认");
        if (!catalog.selectable(r.planetId, r.missionId)) return reject(r, "此星球没有该开放任务");
        OperationBinding binding = null;
        if ("SECTOR".equals(catalog.planet(r.planetId).mission(r.missionId).content())) {
            var sector = target(r.sectorId);
            if (sector == null || !sector.missionId().equals(r.missionId) || !sector.planetId().equals(r.planetId)
                    || sector.revision() != r.sectorRevision) return reject(r, "战区已更新，请重新选择");
            if (r.action == DETAIL) {
                if (r.slot != -1 || r.switchConfirmed) return reject(r,"战区请求无效");
                if (detail == null || !detail.id().equals(sector.id())) {
                    detail = sector;
                    previewKey = sector.id() + "|" + sector.revision();
                    previewExpires = now + 20 * 15;
                }
                detailRequest = r.requestId;
                return new Reply(SNAPSHOT,active,r.requestId,"");
            }
            if (detail == null || !detail.id().equals(sector.id()) || detail.revision() != sector.revision())
                return reject(r,"请先打开当前战区");
            if (previewKey != null) return reject(r,"地形预览中，请稍后确认");
            if (!sector.available(r.slot)) return reject(r,"任务已完成或不属于当前小队");
            if (r.switchConfirmed != !sector.warning().isEmpty()) return reject(r,"请重新确认战区切换");
            binding = directory.binding(sector,r.slot);
            if (binding == null) return reject(r,"战区目录正在恢复");
        } else if (r.action == DETAIL || !NONE.equals(r.sectorId) || r.sectorRevision != 0 || r.slot != -1
                || r.switchConfirmed || squad != null) return reject(r,"任务类型不匹配");
        selection = new Selection(r.planetId, r.missionId, selection.revision + 1, now, binding);
        clearDetails();
        receipt = r;
        cancelReceipt = null;
        active = NONE;
        return new Reply(ACCEPTED, r.sessionId, r.requestId, "");
    }

    private static Reply reject(Request r, String reason) {
        return new Reply(REJECTED, r.sessionId, r.requestId, reason);
    }
}
