package com.myhd2.hd2mission.field;

import com.myhd2.hd2mission.field.FieldKit.Rules;
import org.junit.jupiter.api.Test;
import java.util.UUID;
import static com.myhd2.hd2mission.field.FieldKit.Block.*;
import static com.myhd2.hd2mission.field.FieldKit.Reply.*;
import static com.myhd2.hd2mission.field.FieldKit.Stage.*;
import static org.junit.jupiter.api.Assertions.*;

class FieldKitTest {
    static final Rules TEST=new Rules(true,1,2,4,2,20,1,true);

    @Test void lastStimSpamReplayAndHealingAreAtomic() {
        var kit=new FieldKit(TEST);
        assertEquals(ACCEPTED,kit.request(1,1,100,FREE));
        assertEquals(ACCEPTED,kit.request(1,1,101,FREE));
        assertEquals(BUSY,kit.request(1,2,101,FREE));
        assertEquals(1,kit.count());
        var pulse=kit.tick(102,FREE,6);
        assertEquals(CONSUMED,pulse.reply());
        assertEquals(0,kit.count());
        assertEquals(1.5f,pulse.heal());
        assertEquals(0f,kit.tick(102,FREE,6).heal());
        assertEquals(ACCEPTED,kit.request(1,1,102,FREE));
        float gap=1.25f;
        for(int tick=103;tick<106;tick++) gap-=kit.tick(tick,FREE,gap).heal();
        assertEquals(0f,gap);
        kit.tick(106,FREE,0);
        assertEquals(FINISH,kit.stage());
        assertEquals(FINISHED,kit.tick(108,FREE,0).reply());
        assertEquals(EMPTY,kit.request(1,3,109,FREE));
        assertEquals(1,kit.replenish(90));
        assertEquals(0,kit.replenish(90));
        assertEquals(COOLING,kit.request(1,4,109,FREE));
        assertEquals(ACCEPTED,kit.request(1,5,122,FREE));
        assertEquals(BUSY,kit.request(1,6,122,FREE));
    }

    @Test void deathBeforeOrAfterPulseReinforcesOnceAndRejectsOldLife() {
        var kit=new FieldKit(TEST);
        UUID pod=UUID.randomUUID();
        assertFalse(kit.reinforced(pod));
        kit.request(1,1,1,FREE);
        kit.died();
        assertEquals(0,kit.tick(3,LOCKED,8).heal());
        assertEquals(1,kit.count());
        assertEquals(UNAVAILABLE,kit.request(1,2,4,FREE));
        assertTrue(kit.reinforced(pod));
        assertEquals(2,kit.life());
        assertEquals(EXPIRED,kit.request(1,3,5,FREE));
        kit.request(2,1,7,FREE);
        assertEquals(1.75f,kit.tick(9,FREE,7).heal());
        kit.died();
        assertEquals(0,kit.tick(9,LOCKED,8).heal());
        assertEquals(0,kit.count());
        assertFalse(kit.reinforced(pod));
        assertTrue(kit.reinforced(UUID.randomUUID()));
        assertEquals(1,kit.count());
        assertEquals(3,kit.life());
    }

    @Test void interruptDuringWindupAndCancelAfterConsumption() {
        for(var reason:new FieldKit.Block[]{DIVING,STRATAGEM,INTERACTION,LOCKED}){
            var kit=new FieldKit(TEST);
            kit.request(1,1,1,FREE);
            assertEquals(INTERRUPTED,kit.tick(3,reason,9).reply());
            assertEquals(1,kit.count());
            assertEquals(0,kit.cooldown(3));
            assertEquals(ACCEPTED,kit.request(1,2,4,FREE));
            assertEquals(CONSUMED,kit.tick(6,FREE,9).reply());
            assertTrue(kit.cancel());
            assertEquals(0,kit.count());
            assertEquals(0,kit.tick(7,FREE,9).heal());
        }
    }

    @Test void sameAttemptReconnectPreservesResourcesAndOtherPlayerIsIndependent() {
        var a=new FieldKit(TEST);
        var b=new FieldKit(TEST);
        a.request(1,1,1,FREE);
        a.tick(3,FREE,9);
        a.endurance().step(true,false);
        a.detach();
        assertEquals(1,a.life());
        assertEquals(99,a.endurance().percent());
        assertEquals(100,b.endurance().percent());
        assertEquals(0,a.count());
        assertEquals(1,b.count());
        assertEquals(17,a.cooldown(6));
        assertEquals(IDLE,a.stage());
        assertEquals(1,a.replenish(1));
        assertEquals(COOLING,a.request(1,1,6,FREE));
        assertEquals(ACCEPTED,b.request(1,1,6,FREE));
    }

    @Test void fullHealthStillConsumesAndLateDamageIsHealed(){
        var kit=new FieldKit(TEST);
        assertEquals(ACCEPTED,kit.request(1,1,10,FREE));
        assertEquals(10f,kit.incoming(10,11));
        for(int t=12;t<16;t++){
            kit.endurance().spendDive();
            var pulse=kit.tick(t,FREE,t==15?14f:0f);
            assertEquals(t==12?CONSUMED:NONE,pulse.reply());
            assertEquals(t==15?14f:0f,pulse.heal());
            assertEquals(6.5f,kit.incoming(10,t),1e-4f);
            assertEquals(100,kit.endurance().percent());
            assertEquals(0,kit.count());
        }
        assertEquals(10f,kit.incoming(10,16));
        kit.detach();
        assertFalse(kit.protectedAt(15));
    }

    @Test void disabledAndHistoryEvictionCannotReplayStaleIntent() {
        var off=new FieldKit(new Rules(false,4,2,5,6,10,3,true));
        assertEquals(DISABLED,off.request(1,1,1,FREE));
        assertEquals(0,off.missing());
        var kit=new FieldKit(TEST);
        for(int i=1;i<=100;i++) assertEquals(BUSY,kit.request(1,i,i,DIVING));
        assertEquals(EXPIRED,kit.request(1,1,101,FREE));
        assertEquals(BUSY,kit.request(1,100,102,FREE));
        assertEquals(IDLE,kit.stage());
    }
}
