package com.myhd2.hd2mission.launch;

import com.myhd2.hd2protocol.LaunchAllowlist;
import com.myhd2.hd2protocol.OperationBinding;

import com.myhd2.hd2mission.grenade.GrenadeType;

import java.util.*;

/** Server-created envelope. Its UUID is also the proxy's unique mission key. */
public record LaunchManifest(UUID request, UUID owner, UUID visit, String planet, String point, int bay,
                             List<String> slots, Drop drop, Equipment equipment, String grenade,
                             String boosterId, OperationBinding operation) {
    public LaunchManifest(UUID request, UUID owner, UUID visit, String planet, String point, int bay,
                          List<String> slots, Drop drop, Equipment equipment, String grenade) {
        this(request, owner, visit, planet, point, bay, slots, drop, equipment, grenade, null, null);
    }

    /** Rows without a grenade field predate the carried item and stay frag. */
    public static final String DEFAULT_GRENADE = GrenadeType.FRAG.token();

    public LaunchManifest(UUID request, UUID owner, UUID visit, String planet, String point, int bay,
                          List<String> slots, Drop drop, Equipment equipment) {
        this(request,owner,visit,planet,point,bay,slots,drop,equipment,DEFAULT_GRENADE);
    }

    public LaunchManifest(UUID request, UUID owner, UUID visit, String planet, String point, int bay,
                          List<String> slots, Drop drop) {
        this(request,owner,visit,planet,point,bay,slots,drop,null,DEFAULT_GRENADE);
    }

    public record Drop(int x, int z) {
        public static boolean inside(int x, int z) { return x>=-256 && x<256 && z>=-256 && z<256; }
        public Drop {
            if (!inside(x,z)) throw new IllegalArgumentException("drop outside map");
        }
    }
    /** Never use a leader's v1 fallback for a v2 visitor. The layout and first row must have the same creator. */
    public static LaunchManifest operationMember(String raw, UUID mission, UUID creator, UUID player,
                                                  UUID layoutId, String template, int version, String digest) {
        if (creator == null || raw == null || !raw.startsWith(mission + "|" + creator + "|")) return null;
        var row = read(raw,mission,player);
        if (row == null || row.operation == null) return null;
        var op = row.operation;
        return op.layoutId().equals(layoutId) && op.template().equals(template) && op.templateVersion() == version
                && op.layoutDigest().equals(digest) ? row : null;
    }

    /** If layout publication lags a hybrid dimension event, v2 admission waits for the next tick. */
    public static boolean needsOperationLayout(String raw) {
        if (raw == null || raw.isEmpty()) return false;
        if (raw.length() > OperationBinding.MAX_MANIFEST) return true;
        return raw.split("~",2)[0].split("[|]",16).length > 13;
    }

    /** Only the Worker-published creator may supply a squad anchor. Equipment remains per-owner. */
    public static LaunchManifest squad(String raw, UUID mission, String identity) {
        String prefix=mission+"/";
        if (identity==null || identity.length()!=73 || !identity.startsWith(prefix)) return null;
        try {
            UUID leader=UUID.fromString(identity.substring(prefix.length()));
            if (!identity.equals(prefix+leader) || raw == null || !raw.startsWith(mission+"|"+leader+"|")) return null;
            var seat = read(raw,mission,leader);
            return seat != null && seat.operation == null ? seat : null;
        } catch (IllegalArgumentException malformed) { return null; }
    }

    /** Legacy stored manifest, before selectable insertion. */
    public LaunchManifest(UUID request, UUID owner, UUID visit, String planet, String point, int bay, List<String> slots) {
        this(request,owner,visit,planet,point,bay,slots,null,null,DEFAULT_GRENADE);
    }
    public static boolean destination(String planet,String point) {
        return planet != null && point != null && LaunchAllowlist.TEST.contains(planet + "/" + point);
    }
    public static final String EMPTY = "-";
    public static final List<String> OPTIONS = LaunchAllowlist.OPTIONS;
    public static final List<String> BLANK = List.of(EMPTY, EMPTY, EMPTY, EMPTY);
    public LaunchManifest {
        slots = List.copyOf(slots);
        if (equipment != null && drop == null) throw new IllegalArgumentException("missing drop");
        if (bay < 0 || bay >= 4 || !valid(slots, OPTIONS) || !destination(planet,point)) throw new IllegalArgumentException("invalid launch");
        if ((boosterId != null || operation != null) && equipment == null)
            throw new IllegalArgumentException("operation needs equipment");
        if (boosterId != null && !"vitality".equals(boosterId)) throw new IllegalArgumentException("invalid booster");
        if (operation != null && operation.layoutDigest() == null) throw new IllegalArgumentException("missing survey digest");
        if (operation != null && request.equals(operation.layoutId()))
            throw new IllegalArgumentException("cannot reuse layout as launch");
        if (GrenadeType.parse(grenade) == null) throw new IllegalArgumentException("invalid grenade");
        for (UUID id : List.of(request, owner, visit))
            if (id.equals(new UUID(0,0))) throw new IllegalArgumentException("empty identity");
    }

    public static boolean valid(List<String> slots, Collection<String> allowed) {
        if (slots.size() != 4) return false;
        Set<String> used = new HashSet<>();
        for (String id : slots) {
            if (!EMPTY.equals(id) && (!OPTIONS.contains(id) || !allowed.contains(id) || !used.add(id))) return false;
        }
        return true;
    }

    public String encode() { return wire(true); }

    /** The grenade only travels with a kit; rows without equipment keep their historical shape. */
    private String wire(boolean withGrenade) {
        return request+"|"+owner+"|"+visit+"|"+planet+"|"+point+"|"+bay+"|"+String.join(",",slots)
                +(drop==null?"":"|"+drop.x+"|"+drop.z)
                +(equipment==null?"":"|"+equipment.primary()+"|"+equipment.secondary()
                        +(withGrenade?"|"+grenade:""))
                +(operation!=null?"|2|"+(boosterId==null?"-":boosterId)+"|"+operation.encode()
                        :boosterId!=null?"|"+boosterId:"");
    }


    /** Obtain the frozen team effect only after validating every row and this player's membership. */
    public static String teamBooster(String raw, UUID mission, UUID player) {
        if (read(raw, mission, player) == null) return null;
        for (String row : raw.split("~", 5)) {
            String[] f = row.split("[|]", 16);
            if ((f.length == 13 && "vitality".equals(f[12])) || (f.length == 15 && "vitality".equals(f[13])))
                return "vitality";
        }
        return null;
    }

    public static LaunchManifest read(String raw, UUID mission, UUID player) {
        if (raw == null || raw.length() > OperationBinding.MAX_MANIFEST || mission == null || player == null) return null;
        if (!raw.contains("~")) return single(raw, mission, player);
        String[] rows = raw.split("~",5);
        if (rows.length > 4) return null;
        LaunchManifest leader = null, mine = null;
        var members = new HashSet<UUID>();
        boolean boosted = false;
        for (String row : rows) {
            if (row.length() > OperationBinding.MAX_ROW) return null;
            String[] fields = row.split("[|]", 16);
            if (fields.length != 11 && fields.length != 12 && fields.length != 13 && fields.length != 15) return null;
            UUID owner;
            try { owner = UUID.fromString(fields[1]); }
            catch (IllegalArgumentException bad) { return null; }
            LaunchManifest seat = single(row, mission, owner);
            if (seat == null || !members.add(owner)) return null;
            if (seat.boosterId != null && boosted) return null;
            boosted |= seat.boosterId != null;
            if (leader == null) leader = seat;
            if (leader.operation == null ? seat.operation != null : !leader.operation.sameMission(seat.operation))
                return null;
            if (!seat.planet.equals(leader.planet) || !seat.point.equals(leader.point)
                    || !seat.drop.equals(leader.drop)) return null;
            if (owner.equals(player)) mine = seat;
        }
        return mine;
    }

    /** Spread personal pods cleanly around the selected centre (~10-12 blocks apart), steered inward at the rim. */
    public Drop insertion(String raw) {
        if (drop == null || raw == null || !raw.contains("~")) return drop;
        int i = slotIndex(raw, owner);
        if (i < 1 || i > 3) return drop;
        int[][] offsets = {{0, 0}, {10, 4}, {-10, 6}, {0, -11}};
        int ox = offsets[i][0], oz = offsets[i][1];
        if (drop.x + ox < -250 || drop.x + ox > 249) ox = -ox;
        if (drop.z + oz < -250 || drop.z + oz > 249) oz = -oz;
        return new Drop(Math.clamp(drop.x + ox, -252, 251), Math.clamp(drop.z + oz, -252, 251));
    }

    /** 0-based crew row index in a squad manifest (0 = Host, 1..3 = squadmates), or 0 for solo. */
    public static int slotIndex(String raw, UUID player) {
        if (raw == null || player == null || !raw.contains("~")) return 0;
        String target = player.toString();
        String[] rows = raw.split("~", 5);
        for (int i = 0; i < rows.length; i++) {
            String[] f = rows[i].split("[|]", 3);
            if (f.length >= 2 && target.equals(f[1])) return i;
        }
        return 0;
    }

    private static LaunchManifest single(String raw, UUID mission, UUID player) {
        if (raw == null || raw.length() > OperationBinding.MAX_ROW) return null;
        String[] f = raw.split("[|]", 16);
        if (f.length != 15 && raw.length() > 512) return null;
        if (f.length == 15 && !"2".equals(f[12])) return null;
        if ((f.length != 7 && f.length != 9 && f.length != 11 && f.length != 12 && f.length != 13 && f.length != 15)
                || !f[0].equals(mission.toString()) || !f[1].equals(player.toString())) return null;
        try {
            var v = new LaunchManifest(mission, player, UUID.fromString(f[2]), f[3], f[4],
                    Integer.parseInt(f[5]), List.of(f[6].split(",", -1)),
                    f.length>=9 ? new Drop(Integer.parseInt(f[7]),Integer.parseInt(f[8])) : null,
                    f.length>=11 ? new Equipment(f[9],f[10]) : null,
                    f.length>=12 ? f[11] : DEFAULT_GRENADE,
                    f.length==15 ? ("-".equals(f[13]) ? null : f[13]) : f.length==13 ? f[12] : null,
                    f.length==15 ? OperationBinding.parse(f[14]) : null);
            return raw.equals(v.wire(true)) || raw.equals(v.wire(false)) ? v : null;
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }
}
