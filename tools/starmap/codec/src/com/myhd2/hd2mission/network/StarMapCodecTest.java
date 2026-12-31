package com.myhd2.hd2mission.network;

import com.myhd2.hd2mission.starmap.OrbitState;
import com.myhd2.hd2mission.starmap.StarCatalog;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Uses the real game buffer and the registered codecs, with no client or server startup. */
final class StarMapCodecTest {
    private static final UUID VISIT = UUID.randomUUID(), SESSION = UUID.randomUUID();

    @Test void intentRoundTripsAndLengths() {
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            for (int i = StarMapInputPayload.OPEN; i <= StarMapInputPayload.CANCEL; i++) {
                boolean confirm = i == StarMapInputPayload.CONFIRM;
                var message = new StarMapInputPayload(i, VISIT, i == StarMapInputPayload.OPEN
                        ? StarMapInputPayload.NONE : SESSION, 1, confirm ? "cinder" : "",
                        confirm ? "cinder_rift" : "", UUID.randomUUID());
                StarMapInputPayload.CODEC.encode(buffer, message);
                System.out.println("intent " + i + " bytes=" + buffer.readableBytes());
                assertEquals(confirm ? 72 : 55, buffer.readableBytes());
                assertEquals(message, StarMapInputPayload.CODEC.decode(buffer));
                assertEquals(0, buffer.readableBytes());
            }
        } finally {
            buffer.release();
        }
    }

    @Test void rejectOversizedTruncatedAndExcessiveCount() {
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            String oversized = "x".repeat(StarCatalog.MAX_ID + 1);
            var bad = new StarMapInputPayload(StarMapInputPayload.CONFIRM, VISIT, SESSION, 1, oversized, "", VISIT);
            assertThrows(RuntimeException.class, () -> StarMapInputPayload.CODEC.encode(buffer, bad));
            buffer.clear();
            buffer.writeZero(1 + 16 + 16 + 4);
            buffer.writeUtf(oversized).writeUtf("").writeUUID(VISIT);
            assertThrows(RuntimeException.class, () -> StarMapInputPayload.CODEC.decode(buffer));
            buffer.clear();
            buffer.writeZero(25);
            assertThrows(RuntimeException.class, () -> StarMapInputPayload.CODEC.decode(buffer));
            buffer.clear();
            buffer.writeByte(StarMapStatePayload.AVAILABLE);
            buffer.writeUtf("hd2deck_r31_1").writeZero(48 + 8 + 4).writeByte(255);
            assertThrows(IllegalArgumentException.class, () -> StarMapStatePayload.CODEC.decode(buffer));
        } finally {
            buffer.release();
        }
    }

    @Test void fullSnapshotRoundTripsAndLengths() throws IOException {
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try (var input = getClass().getResourceAsStream("/data/hd2mission/starmap/catalog.json")) {
            assertNotNull(input);
            var catalog = StarCatalog.parse(new String(input.readAllBytes(), StandardCharsets.UTF_8));
            for (int i = StarMapStatePayload.AVAILABLE; i <= StarMapStatePayload.CLEARED; i++) {
                boolean chosen = i == StarMapStatePayload.ACCEPTED;
                var message = new StarMapStatePayload(i, "hd2deck_r31_1", VISIT, SESSION, UUID.randomUUID(),
                        11, catalog, chosen ? "flare" : "", chosen ? "flare_ridge" : "",
                        chosen ? 4 : 0, chosen ? 3000 : 0, "");
                StarMapStatePayload.CODEC.encode(buffer, message);
                System.out.println("snapshot " + i + " bytes=" + buffer.readableBytes());
                assertTrue(buffer.readableBytes() < 8_192);
                assertEquals(message, StarMapStatePayload.CODEC.decode(buffer));
                assertEquals(0, buffer.readableBytes());
            }
            var cfg = com.myhd2.hd2mission.starmap.OrbitNav.Config.DEFAULT;
            var atRift = new OrbitState("cinder", 9, 0, 0, OrbitState.IDLE, OrbitState.DEFAULT_EARTH.voyageId(),
                    "cinder", 9, 0, 0, 0, 0, "cinder_rift", 1);
            for (var orbit : java.util.List.of(
                    OrbitState.DEFAULT_EARTH,
                    OrbitState.DEFAULT_EARTH.startVoyage(catalog, "cinder", "cinder_rift", 1, 1_700_000_000_000L, cfg),
                    atRift.startVoyage(catalog, "cinder", "cinder_shelf", 2, 1_700_000_010_000L, cfg))) {
                var msg = new StarMapStatePayload(StarMapStatePayload.ACCEPTED, "hd2deck_r31_1", VISIT, SESSION,
                        UUID.randomUUID(), 12, catalog, orbit.planetId(), "cinder_shelf", 2, 3100, "",
                        1_700_000_010_500L, orbit);
                StarMapStatePayload.CODEC.encode(buffer, msg);
                assertTrue(buffer.readableBytes() < 8_192);
                assertEquals(msg, StarMapStatePayload.CODEC.decode(buffer));
                assertEquals(0, buffer.readableBytes());
            }
        } finally {
            buffer.release();
        }
    }
}
