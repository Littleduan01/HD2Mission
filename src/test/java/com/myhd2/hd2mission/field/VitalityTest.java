package com.myhd2.hd2mission.field;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class VitalityTest {
    private static final FieldKit.Rules RULES=new FieldKit.Rules(true,2,2,4,2,4,1,true);
    private static final FieldKit.Block FREE=FieldKit.Block.FREE;

    @Test void preDamageIsMultipliedOnceAndPostDamageIsTheLimbDebit(){
        var normal=new FieldKit(RULES);
        var enhanced=new FieldKit(RULES,"vitality");
        for(var kit:new FieldKit[]{normal,enhanced}){
            assertEquals(FieldKit.Reply.ACCEPTED,kit.request(1,1,10,FREE));
            assertEquals(kit==normal?100f:90f,kit.incoming(100f,11));
            assertEquals(FieldKit.Reply.CONSUMED,kit.tick(12,FREE,10).reply());
        }
        for(int tick=12;tick<16;tick++){
            assertEquals(65f,normal.incoming(100,tick));
            assertEquals(58.5f,enhanced.incoming(100,tick));
            for(float value:new float[]{.0625f,.9f,1f,6.75f,37f,89.5f,199.99f}){
                assertEquals(value*.585,enhanced.incoming(value,tick),2e-5);
                assertEquals(value*.65,normal.incoming(value,tick),2e-5);
            }
        }
        var body=new PlayerBodyState();
        var limb=PlayerBodyState.Part.LEFT_ARM;
        assertEquals(70,body.partHp(limb));
        assertFalse(body.applyDamage(limb,enhanced.incoming(100,15),200));
        assertEquals(11.5f,body.partHp(limb),1e-5);
        assertEquals(90,enhanced.incoming(100,16));
        assertEquals(100,normal.incoming(100,16));
        assertEquals(0,enhanced.incoming(0,15));
        assertEquals(-1,enhanced.incoming(-1,15));
        assertThrows(IllegalArgumentException.class,()->new FieldKit(RULES,"unknown"));
    }

    @Test void noExtraProtectionOnReentryOrReinforcementAndNoCarryToNextCrew(){
        var member=new FieldKit(RULES,"vitality");
        for(int i=1;i<=8;i++){
            int now=i*20;
            member.request(i,1,now,FREE);
            member.tick(now+2,FREE,10);
            assertEquals(58.5f,member.incoming(100,now+2));
            member.detach();
            assertEquals(90,member.incoming(100,now+3));
            member.died();
            UUID pod=new UUID(82,i);
            assertTrue(member.reinforced(pod));
            assertFalse(member.reinforced(pod));
            assertEquals(90,member.incoming(100,now+4));
            assertEquals(100,new FieldKit(RULES,null).incoming(100,now+4));
        }
    }
}
