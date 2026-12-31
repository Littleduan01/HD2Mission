package com.myhd2.hd2mission.network;

import com.myhd2.hd2mission.starmap.OrbitState;
import com.myhd2.hd2mission.starmap.SectorView;
import com.myhd2.hd2mission.starmap.StarCatalog;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

final class OperationCodecTest {
    private static final UUID VISIT = UUID.randomUUID(), SESSION = UUID.randomUUID(), SECTOR = UUID.randomUUID();

    @Test void onlyBoundedSectorIntentCrossesTheWire() {
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            for (int slot = -1; slot < 3; ++slot) {
                int action = slot < 0 ? StarMapInputPayload.DETAIL : StarMapInputPayload.CONFIRM;
                var message = new StarMapInputPayload(action,VISIT,SESSION,2,"cinder","cinder_rift",
                        UUID.randomUUID(), SECTOR,Long.MAX_VALUE,slot,slot == 2);
                StarMapInputPayload.CODEC.encode(buf,message);
                assertEquals(99,buf.readableBytes());
                assertEquals(message,StarMapInputPayload.CODEC.decode(buf));
                assertEquals(0,buf.readableBytes());
                for (int offset : List.of(72,97,98)) {
                    buf.clear();
                    StarMapInputPayload.CODEC.encode(buf,message);
                    buf.setByte(offset,7);
                    assertThrows(IllegalArgumentException.class,() -> StarMapInputPayload.CODEC.decode(buf));
                }
                buf.clear();
                StarMapInputPayload.CODEC.encode(buf,message);
                buf.writerIndex(buf.writerIndex() - 1);
                assertThrows(RuntimeException.class,() -> StarMapInputPayload.CODEC.decode(buf));
                buf.clear();
            }
            var forged = new StarMapInputPayload(StarMapInputPayload.CONFIRM,VISIT,SESSION,2,"cinder","cinder_rift",
                    UUID.randomUUID(),SECTOR,1,3,false);
            assertThrows(IllegalArgumentException.class,() -> StarMapInputPayload.CODEC.encode(buf,forged));
        } finally {
            buf.release();
        }
    }

    @Test void selectedTemplateSurvivesDetailCloseAndCannotOverrideAnOpenSlot() throws IOException {
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        try (var stream = getClass().getResourceAsStream("/data/hd2mission/starmap/catalog.json")) {
            assertNotNull(stream);
            var catalog = StarCatalog.parse(new String(stream.readAllBytes(),StandardCharsets.UTF_8));
            var slots = List.of(new SectorView.Slot(UUID.randomUUID(),"M04",180),
                    new SectorView.Slot(UUID.randomUUID(),"M08",180),
                    new SectorView.Slot(UUID.randomUUID(),"M10",180));
            for (boolean open : List.of(false,true)) {
                var sector = new SectorView("灰烬岭",SECTOR,1,0,List.of(9,12,15),open ? slots : List.of(),
                        "","cinder","cinder_rift",false,10,0,-1);
                for (int slot = 0; slot < 3; ++slot) {
                    String template = slots.get(slot).template();
                    var msg = new StarMapStatePayload(StarMapStatePayload.SNAPSHOT,"hd2deck_r31_1",VISIT,SESSION,
                            UUID.randomUUID(),7,catalog,"cinder","cinder_rift",7,1L,"",1,OrbitState.DEFAULT_EARTH,
                            List.of(sector),SECTOR,slot,template);
                    StarMapStatePayload.CODEC.encode(buf,msg);
                    assertEquals(msg,StarMapStatePayload.CODEC.decode(buf));
                    assertEquals(0,buf.readableBytes());
                    buf.clear();
                    StarMapStatePayload.CODEC.encode(buf,msg);
                    buf.setByte(buf.writerIndex()-3,'S');
                    assertThrows(IllegalArgumentException.class,() -> StarMapStatePayload.CODEC.decode(buf));
                    buf.clear();
                }
                if (open) assertThrows(IllegalArgumentException.class,() -> new StarMapStatePayload(
                        StarMapStatePayload.SNAPSHOT,"hd2deck_r31_1",VISIT,SESSION,UUID.randomUUID(),7,catalog,
                        "cinder","cinder_rift",7,1L,"",1,OrbitState.DEFAULT_EARTH,List.of(sector),SECTOR,0,"M09"));
            }
        } finally { buf.release(); }
    }

    @Test void oneSectorDetailAndAllSummariesStayUnderEightKiB() throws IOException {
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        try (var stream = getClass().getResourceAsStream("/data/hd2mission/starmap/catalog.json")) {
            assertNotNull(stream);
            var catalog = StarCatalog.parse(new String(stream.readAllBytes(), StandardCharsets.UTF_8));
            var sectors = new ArrayList<SectorView>();
            var preview = ByteBuffer.allocate(622).position(576).put((byte)9);
            for (int i = 0; i < 9; ++i) preview.putShort((short)(-256+i)).putShort((short)255).put((byte)(i%3));
            var details = new ArrayList<SectorView.Slot>();
            for (int i = 0; i < 3; ++i)
                details.add(new SectorView.Slot(UUID.randomUUID(),"M01",180,preview.array()));
            for (var planet : catalog.planets()) for (var mission : planet.missions()) {
                boolean selected = "cinder_rift".equals(mission.id());
                sectors.add(new SectorView(mission.title(),selected ? SECTOR : UUID.randomUUID(),
                        Long.MAX_VALUE,5,List.of(9,12,15),selected ? details : List.of(),selected ? "" : "切".repeat(96),
                        planet.id(),mission.id(),selected,10,2,-1));
            }
            assertEquals(6,sectors.size());
            var msg = new StarMapStatePayload(StarMapStatePayload.SNAPSHOT,"hd2deck_r31_1",VISIT,SESSION,
                    UUID.randomUUID(),31,catalog,"cinder","cinder_rift",7,1L,"",1_700_000_010_500L,
                    OrbitState.DEFAULT_EARTH,sectors,SECTOR,1);
            StarMapStatePayload.CODEC.encode(buf,msg);
            System.out.println(" v2 six sectors / 3 max previews / 5 full warnings: " + buf.readableBytes() + " bytes");
            assertTrue(buf.readableBytes() < 8192);
            assertEquals(msg,StarMapStatePayload.CODEC.decode(buf));
            assertEquals(0,buf.readableBytes());
            buf.clear();
            StarMapStatePayload.CODEC.encode(buf,msg);
            buf.setByte(buf.writerIndex()-1,2); // completed slot cannot become a fresh selection
            assertThrows(IllegalArgumentException.class,() -> StarMapStatePayload.CODEC.decode(buf));
            sectors.set(1,sectors.getFirst());
            assertThrows(IllegalArgumentException.class,() -> new StarMapStatePayload(StarMapStatePayload.SNAPSHOT,
                    "hd2deck_r31_1",VISIT,SESSION,UUID.randomUUID(),31,catalog,"","",0,0L,"",0,
                    OrbitState.DEFAULT_EARTH,sectors,StarMapStatePayload.NONE,-1));
        } finally {
            buf.release();
        }
    }
}
