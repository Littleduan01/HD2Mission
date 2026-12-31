package com.myhd2.hd2mission.server;

import com.google.gson.JsonParser;
import com.myhd2.hd2mission.core.ExtractionResult;
import com.myhd2.hd2mission.core.MissionLifeSnapshot;
import com.myhd2.hd2mission.core.MissionLifeState;
import com.myhd2.hd2mission.core.PlayerLifeState;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class ExtractionWorldDataTest {
    private final UUID mission = UUID.randomUUID();
    private final UUID attempt = UUID.randomUUID();

    @Test void preservesPartialExtractionAndTruncatesOnlyObjectiveSummaries() {
        UUID aboard = UUID.randomUUID();
        UUID behind = UUID.randomUUID();
        var entries = IntStream.range(0, 17).mapToObj(n -> new ExtractionResult.Objective(
                UUID.randomUUID(), "terminal_" + n, "PRIMARY", "COMPLETE", "", 10)).toList();
        var objectives = new ExtractionResult.Objectives(mission, 10, 17, 17, 0, 0, false, entries);
        var result = new ExtractionResult("world", attempt, 11, Set.of(aboard), Set.of(behind), objectives, null);
        var json = JsonParser.parseString(ExtractionWorldData.encode(mission, "EXTRACTED", attempt, 11, result, null))
                .getAsJsonObject();
        assertEquals(aboard.toString(), json.getAsJsonArray("extracted").get(0).getAsString());
        assertEquals(behind.toString(), json.getAsJsonArray("leftBehind").get(0).getAsString());
        assertEquals(attempt.toString(), json.get("attemptId").getAsString());
        assertEquals(11, json.get("completionTick").getAsLong());
        assertEquals("17/17", json.getAsJsonObject("objectives").get("primary").getAsString());
        assertEquals(16, json.getAsJsonObject("objectives").getAsJsonArray("summaries").size());
        assertTrue(json.getAsJsonObject("objectives").get("truncated").getAsBoolean());
    }

    @Test void wipeWithoutExtractionSiteIncludesDeadSquad() {
        UUID diver = UUID.randomUUID();
        var life = new MissionLifeSnapshot("world", 0, 0, 1, 0, true, MissionLifeState.WIPE_CONFIRMED,
                List.of(new MissionLifeSnapshot.Player(diver, PlayerLifeState.DEAD_WAITING, 0)));
        var json = JsonParser.parseString(ExtractionWorldData.encode(mission, "SQUAD_WIPED", attempt, 20, null, life))
                .getAsJsonObject();
        assertTrue(json.getAsJsonObject("life").get("wiped").getAsBoolean());
        assertEquals(diver.toString(), json.getAsJsonArray("leftBehind").get(0).getAsString());
        assertTrue(json.getAsJsonArray("extracted").isEmpty());
    }

    @Test void rejectsOversizeParticipantsWithoutDroppingRewardRecipients() {
        var roster = IntStream.range(0, 17).mapToObj(n -> new UUID(0, n)).toList();
        var result = new ExtractionResult("world", attempt, 20, Set.copyOf(roster), Set.of(), null, null);
        assertThrows(IllegalArgumentException.class,
                () -> ExtractionWorldData.encode(mission, "EXTRACTED", attempt, 20, result, null));
    }

    @Test void capsUtf8ByteCount() {
        var item = new ExtractionResult.Objective(UUID.randomUUID(), "菌".repeat(3000), "PRIMARY", "COMPLETE", "", 10);
        var objectives = new ExtractionResult.Objectives(mission, 10, 1, 1, 0, 0, false, List.of(item));
        var result = new ExtractionResult("world", attempt, 20, Set.of(), Set.of(), objectives, null);
        assertThrows(IllegalArgumentException.class,
                () -> ExtractionWorldData.encode(mission, "EXTRACTED", attempt, 20, result, null));
    }
}
