package com.myhd2.hd2mission.client.launch;

import com.myhd2.hd2mission.launch.LaunchManifest;
import org.junit.jupiter.api.Test;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Required mission utilities have separate live slots. Optional undiscovered tasks are not advertised. */
final class OperationGrantsTest {
    @Test void commandsAreContextualAndDoNotSpendPersonalSlots() {
        for (int i = 1; i <= 10; i++) {
            String id = i == 10 ? "M10" : "M0" + i;
            var grants = CrewCards.grants(id);
            assertEquals("增援",grants.getFirst().name());
            assertEquals("补给",grants.get(1).name());
            assertEquals(switch(id) { case "M01" -> 4; case "M06","M08" -> 3; default -> 2; },grants.size());
            var extras = grants.stream().skip(2).map(g -> g.icon().getPath()).toList();
            assertEquals(switch(id) {
                case "M01" -> List.of("textures/gui/mission/m01.png","textures/gui/stratagem/data_upload.png");
                case "M06" -> List.of("textures/gui/stratagem/data_upload.png");
                case "M08" -> List.of("textures/gui/mission/m08.png");
                default -> List.of();
            },extras);
            assertTrue(grants.stream().noneMatch(g -> g.name().contains("支洞") || g.name().contains("封堵")));
        }
        assertEquals(4,LaunchManifest.BLANK.size());
        for (String mission : List.of("reinforce","resupply","data_upload","echo_recorder","field_stabilizer","cave_seal"))
            assertFalse(LaunchManifest.OPTIONS.contains("hd2weapons:" + mission));
    }
}
