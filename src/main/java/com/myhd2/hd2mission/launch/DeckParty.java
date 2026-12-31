package com.myhd2.hd2mission.launch;

import java.util.*;

/** Destroyer game thread only. A party lives until the first launch or a membership change. */
public final class DeckParty {
    public static final String VITALITY = "vitality";
    public enum Edit { ACCEPTED, TAKEN, EXPIRED, INVALID }
    /** A reservation belongs to one boarding token. It is not saved in the armory. */
    public record Draft(UUID token, int editId, List<String> slots, String boosterId) {
        public Draft { slots=List.copyOf(slots); }
    }
    private record Invite(UUID from, long until) {}
    private final Map<UUID, Invite> invitations = new HashMap<>();
    private final Map<UUID, Long> throttle = new HashMap<>();
    private final Map<UUID, List<UUID>> rosters = new HashMap<>();
    private final Map<UUID, LaunchManifest> ready = new HashMap<>();
    private final Map<UUID, Draft> drafts = new HashMap<>();

    public List<UUID> members(UUID player) { return rosters.getOrDefault(player, List.of(player)); }
    public UUID leader(UUID player) { return members(player).getFirst(); }
    public boolean follower(UUID player) { return !leader(player).equals(player); }
    public boolean waiting(UUID player) { return ready.containsKey(player); }
    public Draft draft(UUID player) { return drafts.get(player); }

    public void board(UUID owner, UUID token) {
        ready.remove(owner);
        drafts.put(owner,new Draft(token,0,LaunchManifest.BLANK,null));
    }
    public void unseat(UUID owner, UUID token) {
        var d=drafts.get(owner);
        if(d==null || !d.token.equals(token))return;
        drafts.remove(owner);
        ready.remove(owner);
    }
    public UUID vitalityOwner(UUID player) {
        for(UUID member:members(player)) {
            var d=drafts.get(member);
            if(d!=null && VITALITY.equals(d.boosterId))return member;
        }
        return null;
    }
    public Edit edit(UUID owner, UUID token, int editId, List<String> slots, String boosterId) {
        var current=drafts.get(owner);
        if(current==null || !current.token.equals(token) || editId<=current.editId || waiting(owner))return Edit.EXPIRED;
        if(boosterId!=null && !VITALITY.equals(boosterId)
                || !LaunchManifest.valid(slots,LaunchManifest.OPTIONS))return Edit.INVALID;
        UUID taken=vitalityOwner(owner);
        if(boosterId!=null && taken!=null && !owner.equals(taken)) {
            // Consume a losing request too. Replaying it after release must not win the slot.
            drafts.put(owner,new Draft(token,editId,current.slots,current.boosterId));
            return Edit.TAKEN;
        }
        drafts.put(owner,new Draft(token,editId,slots,boosterId));
        return Edit.ACCEPTED;
    }
    public void outfitChanged(UUID owner) {
        var d=drafts.get(owner);
        if(d!=null && !waiting(owner))drafts.put(owner,new Draft(d.token,d.editId,d.slots,null));
    }
    public boolean matches(LaunchManifest row) {
        var d=drafts.get(row.owner());
        return d!=null && d.token.equals(row.request()) && Objects.equals(d.boosterId,row.boosterId());
    }

    public boolean invite(UUID from, UUID to, long tick) {
        if (from.equals(to) || follower(from) || members(from).size() >= 4 || rosters.containsKey(to)
                || tick < throttle.getOrDefault(from, Long.MIN_VALUE)) return false;
        throttle.put(from, tick + 40);
        Invite current = invitations.get(to);
        if (current != null && tick < current.until && !current.from.equals(from)) return false;
        invitations.put(to, new Invite(from, tick + 1200));
        return true;
    }

    public UUID invitation(UUID to, long tick) {
        Invite invite = invitations.get(to);
        return invite == null || tick >= invite.until ? null : invite.from;
    }

    public boolean accept(UUID to, long tick) {
        UUID from = invitation(to, tick);
        if (from == null || rosters.containsKey(to) || follower(from) || members(from).size() >= 4) return false;
        invitations.remove(to);
        invitations.values().removeIf(i -> i.from.equals(to));
        var next = new ArrayList<>(members(from));
        next.add(to);
        var roster = List.copyOf(next);
        roster.forEach(id -> rosters.put(id, roster));
        return true;
    }

    public void expire(long tick) {
        invitations.values().removeIf(i -> tick >= i.until);
        throttle.values().removeIf(t -> tick >= t);
    }

    public void disband(UUID player) {
        var roster = members(player);
        invitations.entrySet().removeIf(e -> roster.contains(e.getKey()) || roster.contains(e.getValue().from));
        for (UUID id : roster) {
            rosters.remove(id);
            ready.remove(id);
            drafts.remove(id);
        }
    }

    public void reset(UUID player) {
        for(UUID id:members(player)) {
            ready.remove(id);
            drafts.remove(id);
        }
    }
    public void clear() { invitations.clear(); throttle.clear(); rosters.clear(); ready.clear(); drafts.clear(); }
    public void syncRoster(List<UUID> ordered) {
        if (ordered == null || ordered.isEmpty() || ordered.size() > 4) return;
        List<UUID> copy = List.copyOf(ordered);
        for (UUID id : copy) rosters.put(id, copy);
    }

    public void unready(UUID owner) {
        ready.remove(owner);
    }

    public void unreadyAll(UUID anyMember) {
        for (UUID id : members(anyMember)) ready.remove(id);
    }

    /** Any-order ready submission: both Host and Guests can press B in any order. */
    public boolean submitAny(LaunchManifest seat) {
        if (seat == null || seat.equipment() == null || !matches(seat)) return false;
        ready.put(seat.owner(), seat);
        var d = drafts.get(seat.owner());
        if (d != null) drafts.put(seat.owner(), new Draft(seat.request(), d.editId, seat.slots(), seat.boosterId()));
        return true;
    }

    /** Assembles all ready crew members in Host-first order once every member is ready. */
    public List<LaunchManifest> assembleAny(UUID hostId, List<UUID> expectedMembers) {
        if (hostId == null || expectedMembers == null || expectedMembers.isEmpty()) return List.of();
        LaunchManifest captain = ready.get(hostId);
        if (captain == null || captain.equipment() == null || !matches(captain)) return List.of();
        var result = new ArrayList<LaunchManifest>(expectedMembers.size());
        result.add(captain);
        for (UUID id : expectedMembers) {
            if (id.equals(hostId)) continue;
            var seat = ready.get(id);
            if (seat == null || !matches(seat) || !sameDestination(captain, seat)) return List.of();
            result.add(seat);
        }
        return List.copyOf(result);
    }

    public boolean submit(LaunchManifest seat) {
        if(!follower(seat.owner()) || seat.equipment()==null || !matches(seat)
                || ready.putIfAbsent(seat.owner(),seat)!=null)return false;
        drafts.put(seat.owner(),new Draft(seat.request(),drafts.get(seat.owner()).editId,seat.slots(),seat.boosterId()));
        return true;
    }

    /** A seat token and visit are rechecked against current server state before publication. */
    public List<LaunchManifest> assemble(LaunchManifest captain) {
        if (follower(captain.owner()) || captain.equipment() == null || !matches(captain)) return List.of();
        var result = new ArrayList<LaunchManifest>();
        result.add(captain);
        for (UUID id : members(captain.owner())) {
            if (id.equals(captain.owner())) continue;
            var seat = ready.get(id);
            if (seat == null || !matches(seat) || !sameDestination(captain,seat))
                return List.of();
            result.add(seat);
        }
        return List.copyOf(result);
    }

    private static boolean sameDestination(LaunchManifest captain, LaunchManifest row) {
        return captain.planet().equals(row.planet()) && captain.point().equals(row.point())
                && (captain.operation()==null ? row.operation()==null
                : row.operation()!=null && captain.operation().sameMission(row.operation()));
    }

    public static String bundle(List<LaunchManifest> seats) {
        if(seats.isEmpty() || seats.size()>4)throw new IllegalArgumentException("invalid crew size");
        var captain = seats.getFirst();
        var wire = new StringJoiner("~");
        var owners = new HashSet<UUID>();
        var boosters = new HashSet<String>();
        for (var seat : seats) {
            if(!owners.add(seat.owner()) || !sameDestination(captain,seat)
                    || seat.boosterId()!=null && !boosters.add(seat.boosterId()))
                throw new IllegalArgumentException("inconsistent crew");
            wire.add(new LaunchManifest(captain.request(), seat.owner(), seat.visit(), captain.planet(),
                    captain.point(), seat.bay(), seat.slots(), captain.drop(), seat.equipment(), seat.grenade(),
                    seat.boosterId(),seat.operation()).encode());
        }
        return wire.toString();
    }
}
