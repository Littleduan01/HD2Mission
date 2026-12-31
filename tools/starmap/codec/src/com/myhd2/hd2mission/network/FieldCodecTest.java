package com.myhd2.hd2mission.network;

import com.myhd2.hd2mission.core.EvacCountdownState;
import com.myhd2.hd2mission.field.ClimbState;
import com.myhd2.hd2mission.field.FieldKit.*;
import com.myhd2.hd2mission.field.TacticalMap;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class FieldCodecTest {
    private final UUID owner=UUID.randomUUID(),mission=UUID.randomUUID(),attempt=UUID.randomUUID();
    private FieldPayload.State snapshot(long epoch,int life,long revision) {
        return new FieldPayload.State(owner,ResourceLocation.parse("minecraft:mission_12345678"),
                mission,attempt,epoch,life,revision,17,Reply.CONSUMED,Block.FREE,Stage.HEAL,
                9,8,40,6,60,3,4,89,2,1,com.myhd2.hd2mission.field.Dive.Phase.AIR,
                0b10101,2,ClimbState.Phase.VAULT,false);
    }
    @Test void wireRetainsIdentityAndMasksPrivateValues() {
        var b=new FriendlyByteBuf(Unpooled.buffer());
        try {
            var input=new FieldPayload(mission,attempt,10,3,17,false);
            FieldPayload.CODEC.encode(b,input);
            assertEquals(input,FieldPayload.CODEC.decode(b));
            var self=snapshot(10,3,7);
            FieldPayload.State.CODEC.encode(b,self);
            assertEquals(self,FieldPayload.State.CODEC.decode(b));
            var other=self.observer();
            FieldPayload.State.CODEC.encode(b,other);
            assertEquals(other,FieldPayload.State.CODEC.decode(b));
            assertEquals(self.dive(),other.dive());
            assertEquals(self.brokenMask(),other.brokenMask());
            assertEquals(self.bloodLevel(),other.bloodLevel());
            assertEquals(self.climb(),other.climb());
            var climb=new ClimbPayload(attempt,10,3,21);
            ClimbPayload.CODEC.encode(b,climb);
            assertEquals(climb,ClimbPayload.CODEC.decode(b));
            var flinch=new HitFlinchPayload(4.5F,-2.25F,0.75F);
            HitFlinchPayload.CODEC.encode(b,flinch);
            assertEquals(flinch,HitFlinchPayload.CODEC.decode(b));
            var blood=new BloodSyncPayload(owner,3);
            BloodSyncPayload.CODEC.encode(b,blood);
            assertEquals(blood,BloodSyncPayload.CODEC.decode(b));
            var countdown=new EvacCountdownPayload(self.world(),
                    new EvacCountdownState(EvacCountdownState.Mode.ABSENCE_WARNING,320,400,1800,false),
                    new net.minecraft.world.phys.Vec3(12.5,65.25,-48.75));
            EvacCountdownPayload.CODEC.encode(b,countdown);
            assertEquals(countdown,EvacCountdownPayload.CODEC.decode(b));
            var hiddenCountdown=EvacCountdownPayload.hidden(self.world());
            EvacCountdownPayload.CODEC.encode(b,hiddenCountdown);
            assertEquals(hiddenCountdown,EvacCountdownPayload.CODEC.decode(b));
            var dive=new DivePayload(attempt,10,3,18,-1,1,false);
            DivePayload.CODEC.encode(b,dive);
            assertEquals(dive,DivePayload.CODEC.decode(b));
            var rise=new DivePayload(attempt,10,3,19,0,0,true);
            DivePayload.CODEC.encode(b,rise);
            assertEquals(rise,DivePayload.CODEC.decode(b));
            for(var cue:com.myhd2.hd2mission.core.Score.Cue.values()){
                var audio=new ScorePayload(self.world(),10,12,com.myhd2.hd2mission.core.Score.Scene.EVAC,
                        cue,new net.minecraft.world.phys.Vec3(-200.5,71,130.25),true);
                ScorePayload.CODEC.encode(b,audio);
                assertEquals(audio,ScorePayload.CODEC.decode(b));
            }
            assertEquals(0,b.readableBytes());
            assertEquals(0,other.count());
            assertEquals(0,other.stamina());
            assertEquals(0,other.cooldown());
            assertEquals(self.stage(),other.stage());
            assertEquals(self.elapsed(),other.elapsed());
        } finally {b.release();}
    }
    @Test void tacticalRoundTripAndBoundedDecode(){
        var b=new FriendlyByteBuf(Unpooled.buffer());
        try {
            var pin=new TacticalPayload(attempt,mission,3,19,-256,255,false);
            TacticalPayload.CODEC.encode(b,pin);
            assertEquals(pin,TacticalPayload.CODEC.decode(b));
            var site=com.myhd2.hd2mission.field.TacticalMap.reveal(-210,200,true,false,false,88,3,5,false);
            var peer=new com.myhd2.hd2mission.field.TacticalMap.Peer(owner,"队友",new TacticalMap.Badge(4,TacticalMap.Tint.VIOLET),3,4,75,false,
                    new com.myhd2.hd2mission.launch.LaunchManifest.Drop(-256,255));
            var view=new com.myhd2.hd2mission.field.TacticalMap.View(0,90,java.util.List.of(site),java.util.List.of(peer));
            var s=new TacticalPayload.Snapshot(attempt,mission,12,view);
            TacticalPayload.Snapshot.CODEC.encode(b,s);
            assertEquals(s,TacticalPayload.Snapshot.CODEC.decode(b));
            assertEquals(0,b.readableBytes());
            b.writeUUID(attempt); b.writeUUID(mission); b.writeLong(12); b.writeInt(4); b.writeByte(0); b.writeByte(255);
            assertThrows(IllegalArgumentException.class,()->TacticalPayload.Snapshot.CODEC.decode(b));
        } finally {b.release();}
    }
    @Test void oldSessionAndOldLifeNeverReplaceNewerView(){
        var s=snapshot(3,2,7);
        assertFalse(s.newerThan(s));
        assertFalse(snapshot(2,9,20).newerThan(s));
        assertFalse(snapshot(3,1,9).newerThan(s));
        assertFalse(snapshot(3,2,6).newerThan(s));
        assertTrue(snapshot(3,3,9).newerThan(s));
        assertTrue(snapshot(4,1,1).newerThan(s));
    }
}
