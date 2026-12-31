package com.myhd2.hd2mission.starmap;

import java.util.UUID;
import java.util.regex.Pattern;

/** The only contract shared with the Paper plugin. An invalid or absent marker grants nothing. */
public record StarVisit(String world, UUID owner, UUID id, boolean unlocked) {
    private static final Pattern WORLD = Pattern.compile("hd2deck_r31_[1-9][0-9]{0,2}");

    public boolean isHost(UUID player) {
        return player != null && owner.equals(player);
    }

    public static StarVisit read(String world, String pdc, UUID player) {
        return read(world, pdc, player, null);
    }

    /**
     * Reads a shared Destroyer marker. {@code owner} is the ship's current Host UUID;
     * guests are admitted when listed in {@code membersCsv} (published by HD2Deck).
     */
    public static StarVisit read(String world, String pdc, UUID player, String membersCsv) {
        if (pdc == null || pdc.length() > 128 || player == null || !WORLD.matcher(world).matches()) return null;
        String[] fields = pdc.split("[|]", -1);
        if (fields.length != 5 || !fields[0].equals("r31")
                || !fields[4].equals(world) || !(fields[3].equals("0") || fields[3].equals("1"))) return null;
        try {
            UUID host = UUID.fromString(fields[1]);
            UUID visit = UUID.fromString(fields[2]);
            if (!fields[1].equals(host.toString()) || host.equals(StarSession.NONE)) return null;
            if (!fields[2].equals(visit.toString()) || visit.equals(StarSession.NONE)) return null;
            boolean allowed = host.equals(player) || containsMember(membersCsv, player.toString());
            if (!allowed) return null;
            return new StarVisit(world, host, visit, fields[3].equals("1"));
        } catch (IllegalArgumentException badVisit) {
            return null;
        }
    }

    private static boolean containsMember(String csv, String target) {
        if (csv == null || csv.isEmpty() || csv.length() > 256) return false;
        for (String token : csv.split(",")) {
            if (target.equals(token)) return true;
        }
        return false;
    }
}
