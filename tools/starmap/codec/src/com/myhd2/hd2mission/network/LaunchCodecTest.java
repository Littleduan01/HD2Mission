package com.myhd2.hd2mission.network;

import com.myhd2.hd2mission.launch.Equipment;
import com.myhd2.hd2mission.launch.LaunchManifest;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class LaunchCodecTest {
    @Test void catalogAndReadyRoundTrip() {
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        var visit = UUID.randomUUID();
        var token = UUID.randomUUID();
        try {
            var state = new LaunchPayload.State(LaunchPayload.State.BOARD,visit,token,2,7,"",
                    List.of(new Equipment.Choice("pack:first","主手",true),
                            new Equipment.Choice("pack:second","副手",false)));
            LaunchPayload.State.CODEC.encode(buffer,state);
            assertEquals(state,LaunchPayload.State.CODEC.decode(buffer));
            assertEquals(0,buffer.readableBytes());
            var ready = new LaunchPayload(LaunchPayload.READY,visit,1L,2,token,LaunchManifest.BLANK,
                    -256,255,"pack:first","pack:second","impact");
            LaunchPayload.CODEC.encode(buffer,ready);
            assertEquals(ready,LaunchPayload.CODEC.decode(buffer));
            assertEquals(0,buffer.readableBytes());
            buffer.clear();
            buffer.writeZero(35);
            buffer.writeUtf("").writeVarInt(Equipment.MAX_CHOICES+1);
            assertThrows(IllegalArgumentException.class,() -> LaunchPayload.State.CODEC.decode(buffer));
        } finally {
            buffer.release();
        }
    }

    @Test void workerCatalogAndRecoveryAreBoundedAndRoundTrip() {
        var buffer=new FriendlyByteBuf(Unpooled.buffer());
        try {
            var catalog=new LaunchPayload.Catalog("minecraft:mission_abcdef12",List.of(
                    new LaunchPayload.Catalog.Entry("pack:first","主手",0),
                    new LaunchPayload.Catalog.Entry("pack:support","支援",2)));
            LaunchPayload.Catalog.CODEC.encode(buffer,catalog);
            assertEquals(catalog,LaunchPayload.Catalog.CODEC.decode(buffer));
            var retry=new LaunchPayload(LaunchPayload.RESELECT,UUID.randomUUID(),0,0,UUID.randomUUID(),
                    LaunchManifest.BLANK,0,0,"pack:first","pack:secondary","");
            LaunchPayload.CODEC.encode(buffer,retry);
            assertEquals(retry,LaunchPayload.CODEC.decode(buffer));
            buffer.writeUtf("world").writeVarInt(Equipment.MAX_CHOICES+1);
            assertThrows(IllegalArgumentException.class,()->LaunchPayload.Catalog.CODEC.decode(buffer));
            buffer.clear();
            buffer.writeUtf("world").writeVarInt(1);
            buffer.writeUtf("pack:b").writeUtf("bad").writeByte(4);
            assertThrows(IllegalArgumentException.class,()->LaunchPayload.Catalog.CODEC.decode(buffer));
        } finally {buffer.release();}
    }
}
