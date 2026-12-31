package com.myhd2.hd2mission.server;

import com.myhd2.hd2mission.core.ExtractionResult;
import com.myhd2.hd2objectives.server.ObjectiveDirectors;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.fml.ModList;

/** Optional server-only bridge. The outer signature is safe when HD2Objectives is absent. */
final class ExtractionObjectives {
    enum Gate { READY, BRIDGE_MISSING, UNPLACED, PRIMARY_INCOMPLETE }

    record Check(Gate gate, ExtractionResult.Objectives objectives) {
        boolean allowed() { return gate == Gate.READY; }
    }

    static Check check(ServerLevel level, boolean allowNoPrimary) {
        if (!ModList.get().isLoaded("hd2objectives")) return new Check(Gate.BRIDGE_MISSING, null);
        return Installed.check(level, allowNoPrimary);
    }

    private static final class Installed {
        static Check check(ServerLevel level, boolean allowNoPrimary) {
            var director = ObjectiveDirectors.peek(level);
            if (director == null) return new Check(Gate.UNPLACED, null);
            var result = director.resultSnapshot(true);
            if (result.primaryTotal() == 0 && !allowNoPrimary) return new Check(Gate.UNPLACED, null);
            if (!result.arePrimaryObjectivesComplete()) return new Check(Gate.PRIMARY_INCOMPLETE, null);
            var summaries = result.summaries().stream().map(s -> new ExtractionResult.Objective(
                    s.instanceId(), s.definitionId(), s.category().name(), s.state().name(),
                    s.conclusion().name(), s.completedTick())).toList();
            return new Check(Gate.READY, new ExtractionResult.Objectives(result.missionId(),
                    result.missionTickAtSnapshot(), result.primaryCompleted(), result.primaryTotal(),
                    result.secondaryCompleted(), result.secondaryTotal(), result.anyFailed(), summaries));
        }
    }

    private ExtractionObjectives() {}
}
