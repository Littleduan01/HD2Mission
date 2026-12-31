package com.myhd2.hd2mission.launch;

import java.util.List;

/** Only a complete pair may cross the mission boundary. Choices come from the current server. */
public record Equipment(String primary, String secondary) {
    public static final int MAX_CHOICES = 128;
    public static final int MAX_ID = 64;
    public static final int MAX_LABEL = 80;

    public record Choice(String id, String label, boolean primary) {}

    public static boolean validId(String id) {
        return id != null && id.length() <= MAX_ID && id.matches("[a-z0-9_.-]+:[a-z0-9_./-]+");
    }

    public Equipment {
        if (!validId(primary) || !validId(secondary) || primary.equals(secondary))
            throw new IllegalArgumentException("invalid equipment");
    }

    public static Equipment resolve(List<Choice> options, String primary, String secondary) {
        boolean first = false, second = false;
        for (Choice item : options) {
            if (item.primary() && item.id().equals(primary)) first = true;
            if (!item.primary() && item.id().equals(secondary)) second = true;
        }
        return first && second && !primary.equals(secondary) ? new Equipment(primary, secondary) : null;
    }
}
