package com.myhd2.hd2mission.core;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Local completion data for the subsequent result bridge. */
public record ExtractionResult(String missionKey, UUID attemptId, long completionTick,
                               Set<UUID> extracted, Set<UUID> leftBehind,
                               Objectives objectives, MissionLifeSnapshot life) {
    public ExtractionResult {
        extracted = Set.copyOf(extracted);
        leftBehind = Set.copyOf(leftBehind);
    }

    public record Objectives(UUID sourceMissionId, int tick, int primaryComplete, int primaryTotal,
                             int secondaryComplete, int secondaryTotal, boolean anyFailed,
                             List<Objective> summaries) {
        public Objectives { summaries = List.copyOf(summaries); }
    }

    public record Objective(UUID instanceId, String definitionId, String category, String state,
                            String conclusion, int completedTick) {}
}
