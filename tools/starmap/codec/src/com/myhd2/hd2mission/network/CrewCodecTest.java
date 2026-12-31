package com.myhd2.hd2mission.network;

import com.myhd2.hd2mission.armory.Outfit;
import com.myhd2.hd2mission.launch.DeckParty;
import com.myhd2.hd2mission.launch.LaunchManifest;
import com.myhd2.hd2mission.network.LaunchPayload.Crew;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class CrewCodecTest {
    private static UUID id(int n){return new UUID(19,n+1);}
    private static final List<String> FOUR=List.copyOf(LaunchManifest.OPTIONS.subList(14,18));

    @Test void readinessAndEditCarryOneBoosterAndPreserveHighBitsOfStratagemMask() {
        var buf=new FriendlyByteBuf(Unpooled.buffer());
        try {
            int all=(1<<LaunchManifest.OPTIONS.size())-1;
            for(int mask:new int[]{0,1,255,256,1<<17,all}){
                var state=new LaunchPayload.State(LaunchPayload.State.BOARD,id(1),id(2),3,mask,"",List.of());
                LaunchPayload.State.CODEC.encode(buf,state);
                assertEquals(mask,LaunchPayload.State.CODEC.decode(buf).mask());
                assertEquals(0,buf.readableBytes());
            }
            assertThrows(IllegalArgumentException.class,()->new LaunchPayload.State(
                    LaunchPayload.State.BOARD,id(1),id(2),3,all+1,"",List.of()));
            for(int action:new int[]{LaunchPayload.EDIT,LaunchPayload.READY}){
                var msg=new LaunchPayload(action,id(1),2,3,id(2),FOUR,-128,64,"pack:main",
                        "pack:side","impact",DeckParty.VITALITY,action==LaunchPayload.EDIT?55:0);
                buf.clear();
                LaunchPayload.CODEC.encode(buf,msg);
                assertEquals(msg,LaunchPayload.CODEC.decode(buf));
                assertEquals(0,buf.readableBytes());
                buf.clear();
                LaunchPayload.CODEC.encode(buf,msg);
                buf.setByte(buf.writerIndex()-2,2);
                assertThrows(IllegalArgumentException.class,()->LaunchPayload.CODEC.decode(buf));
            }
            assertThrows(IllegalArgumentException.class,()->new LaunchPayload(LaunchPayload.EDIT,
                    id(1),2,3,id(2),FOUR,0,0,"","","",null,0));
            assertThrows(IllegalArgumentException.class,()->new LaunchPayload(LaunchPayload.RESELECT,
                    id(1),2,3,id(2),FOUR,0,0,"","","",DeckParty.VITALITY,0));
        } finally {buf.release();}
    }

    @Test void crewRejectsOverfillForgedSlotsAndConflictingOwners() {
        var buf=new FriendlyByteBuf(Unpooled.buffer());
        try {
            var gear=new Outfit("scout","basic","green","p:"+"a".repeat(62),"p:"+"b".repeat(62),"impact");
            var pilots=IntStream.range(0,4).mapToObj(i->new Crew.Pilot(id(i),"ABCDEF1234567890",300+i,
                    gear,true,i>0,FOUR,i==3?DeckParty.VITALITY:null)).toList();
            var crew=new Crew(id(10),id(11),37,"","M01",pilots);
            Crew.CODEC.encode(buf,crew);
            System.out.println("Four crew rows with two 64 byte weapon ids and four slots each = "+buf.readableBytes()+" B");
            assertTrue(buf.readableBytes()<1024);
            var decoded=Crew.CODEC.decode(buf);
            assertEquals(crew,decoded);
            assertEquals(pilots.get(3),decoded.owner());
            assertEquals(3,decoded.index(id(3)));
            assertEquals(-1,decoded.index(id(6)));
            assertEquals(0,buf.readableBytes());
            buf.clear();
            buf.writeUUID(id(1)).writeUUID(id(2)).writeVarInt(0).writeUtf("").writeUtf("").writeByte(5);
            assertThrows(IllegalArgumentException.class,()->Crew.CODEC.decode(buf));
            buf.clear();
            Crew.CODEC.encode(buf,crew);
            buf.setByte(buf.writerIndex()-2,255);
            assertThrows(IllegalArgumentException.class,()->Crew.CODEC.decode(buf));
            assertThrows(IllegalArgumentException.class,()->new Crew(id(1),id(2),0,"","",
                    List.of(pilots.get(3),new Crew.Pilot(id(8),"X",0,gear,true,false,FOUR,DeckParty.VITALITY))));
            assertThrows(IllegalArgumentException.class,()->new Crew(id(1),id(2),0,"","",
                    List.of(pilots.get(0),pilots.get(0))));
            assertThrows(IllegalArgumentException.class,()->new Crew.Pilot(id(8),"X",0,gear,
                    false,false,FOUR,null));
        } finally {buf.release();}
    }
}
