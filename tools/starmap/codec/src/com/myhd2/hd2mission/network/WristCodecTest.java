package com.myhd2.hd2mission.network;

import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class WristCodecTest {
    @Test void animationNeverCarriesTerrainOrMouseCoordinates(){
        var buf=new FriendlyByteBuf(Unpooled.buffer());
        try{
            for(boolean open:new boolean[]{true,false}){
                var packet=new WristPayload(UUID.randomUUID(),UUID.randomUUID(),42,open);
                WristPayload.CODEC.encode(buf,packet);
                assertEquals(37,buf.readableBytes());
                assertEquals(packet,WristPayload.CODEC.decode(buf));
                assertEquals(0,buf.readableBytes());
            }
        }finally{buf.release();}
    }
}
