package com.myhd2.hd2mission.field;

import com.myhd2.hd2mission.armory.Endurance;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static com.myhd2.hd2mission.field.Dive.Phase.*;
import static com.myhd2.hd2mission.field.Dive.Result.*;

class DiveTest {
    private final Dive dive=new Dive();
    private final Endurance reserve=new Endurance();
    private Dive.Result input(int t,boolean room){
        return dive.request(t,true,room,reserve,Dive.direction(0,0,0));
    }
    @Test void sprintStandsOnceOnlyWithHeadroom(){
        assertEquals(BLOCKED,dive.sprintRise(true,true));
        assertEquals(START,input(0,true));
        dive.step(2,false,true,false);
        assertEquals(BLOCKED,dive.sprintRise(false,true));
        dive.step(8,true,true,false);
        dive.step(13,true,false,false);
        assertEquals(LOW,dive.sprintRise(true,false));
        assertEquals(PRONE,dive.phase());
        assertEquals(STAND,dive.sprintRise(true,true));
        assertEquals(UP,dive.phase());
        assertEquals(BLOCKED,dive.sprintRise(true,true));
        assertEquals(75,reserve.percent());
    }
    @Test void directions(){
        for(int f=-1;f<=1;f++)for(int l=-1;l<=1;l++){
            var d=Dive.direction(0,f,l);
            assertEquals(1,Math.hypot(d.x(),d.z()),1e-8);
            assertEquals(l/Math.max(1,Math.hypot(f,l)),d.x(),1e-8);
            assertEquals(f==0 && l==0?1:f/Math.hypot(f,l),d.z(),1e-8);
        }
        assertEquals(-1,Dive.direction(90,0,0).x(),1e-8);
    }
    @Test void singleLandingAndMovingCeiling(){
        assertEquals(START,input(0,true));
        assertFalse(dive.step(1,true,true,false));
        assertFalse(dive.step(2,false,true,false));
        assertEquals(AIR,dive.phase());
        assertEquals(BLOCKED,input(3,true));
        assertTrue(dive.step(7,true,true,false));
        assertEquals(SLIDE,dive.phase());
        assertFalse(dive.step(8,true,true,false));
        dive.step(12,true,false,false);
        assertEquals(LOW,input(13,false));
        assertEquals(PRONE,dive.phase());
        assertEquals(STAND,input(14,true));
        dive.step(17,true,false,false);
        assertEquals(PRONE,dive.phase());
        assertEquals(STAND,input(18,true));
        dive.step(22,true,true,false);
        assertEquals(UP,dive.phase());
        assertEquals(75,reserve.percent());
    }
    @Test void exhaustionAndNoStack(){
        for(int i=0;i<4;i++){
            assertEquals(START,input(i*30,true));
            dive.step(i*30+1,false,true,true);
            assertEquals(BLOCKED,input(i*30+2,true));
        }
        assertTrue(reserve.tired());
        for(int i=0;i<12;i++)reserve.step(false,false);
        assertEquals(TIRED,input(130,true));
        reserve.step(false,false);
        assertEquals(START,input(140,true));
    }
    @Test void cliffNeverStartsFalseSlide(){
        assertEquals(BLOCKED,dive.request(0,false,true,reserve,Dive.direction(0,1,0)));
        assertEquals(START,input(1,true));
        for(int i=2;i<100;i++)assertFalse(dive.step(i,false,true,false));
        assertEquals(UP,dive.phase());
    }
    @Test void cancellationAtContact(){
        assertEquals(START,input(0,true));
        dive.step(3,false,true,false);
        assertFalse(dive.step(5,true,true,true));
        assertEquals(UP,dive.phase());
        assertNull(dive.heading());
    }
}
