package com.myhd2.hd2mission.network;

import com.myhd2.hd2mission.grenade.GrenadeType;
import com.myhd2.hd2mission.grenade.GrenadePouch;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class GrenadeCodecTest {
    @Test void bothVariantsAndEveryStockReplyRoundTrip(){
        var b=new FriendlyByteBuf(Unpooled.buffer());
        var id=UUID.randomUUID();
        try {
            for(var type:GrenadeType.values()){
                var request=new GrenadePayload(id,2,3,4,type);
                GrenadePayload.CODEC.encode(b,request);
                assertEquals(request,GrenadePayload.CODEC.decode(b));
                for(var reply:GrenadePouch.Result.values()){
                    var state=new GrenadePayload.State(id,2,3,4,2,reply,type);
                    GrenadePayload.State.CODEC.encode(b,state);
                    assertEquals(state,GrenadePayload.State.CODEC.decode(b));
                }
            }
            assertEquals(0,b.readableBytes());
            b.writeUUID(id);b.writeLong(2);b.writeInt(3);b.writeLong(4);b.writeVarInt(2);
            assertThrows(RuntimeException.class,()->GrenadePayload.CODEC.decode(b));
            assertThrows(IllegalArgumentException.class,
                    ()->new GrenadePayload.State(id,1,1,1,5,GrenadePouch.Result.EMPTY,GrenadeType.FRAG));
            assertThrows(IllegalArgumentException.class,
                    ()->new GrenadePayload.State(id,1,1,1,2,GrenadePouch.Result.EMPTY,null));
        } finally { b.release(); }
    }
}
