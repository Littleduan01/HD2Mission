package com.myhd2.hd2mission.network;

import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class SideFogCodecTest {
    @Test void optionalFogIsDimensionScopedAndBounded() {
        var world = ResourceLocation.parse("minecraft:mission_12abcdef");
        var pos = new BlockPos.MutableBlockPos(-157, 88, 217);
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            for (int kind = SideFogPayload.CLEAR; kind <= SideFogPayload.STEAM; kind++) {
                var packet = new SideFogPayload(world, pos, kind);
                pos.setX(pos.getX() + 1);
                assertNotEquals(pos, packet.origin());
                buffer.clear();
                SideFogPayload.CODEC.encode(buffer, packet);
                assertTrue(buffer.readableBytes() < 48);
                assertEquals(packet, SideFogPayload.CODEC.decode(buffer));
                assertEquals(0, buffer.readableBytes());
                for (int truncated = 0; truncated < buffer.writerIndex(); truncated++) {
                    var shortBuffer = new FriendlyByteBuf(buffer.slice(0, truncated));
                    assertThrows(RuntimeException.class, () -> SideFogPayload.CODEC.decode(shortBuffer));
                }
                buffer.setByte(buffer.writerIndex() - 1, 255);
                buffer.readerIndex(0);
                assertThrows(IllegalArgumentException.class, () -> SideFogPayload.CODEC.decode(buffer));
            }
            assertThrows(IllegalArgumentException.class, () -> new SideFogPayload(world, pos, -1));
            buffer.clear();
            buffer.writeUtf("x".repeat(97)).writeBlockPos(pos).writeByte(1);
            assertThrows(RuntimeException.class, () -> SideFogPayload.CODEC.decode(buffer));
        } finally { buffer.release(); }
    }
}
