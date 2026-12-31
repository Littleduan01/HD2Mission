package com.myhd2.hd2mission.launch;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import static com.myhd2.hd2mission.launch.DeckParty.Edit.*;
import static com.myhd2.hd2mission.launch.DeckParty.VITALITY;
import static org.junit.jupiter.api.Assertions.*;
import com.myhd2.hd2protocol.OperationBinding;

class DeckPartyBoosterTest {
    private static final List<String> FOUR=List.copyOf(LaunchManifest.OPTIONS.subList(14,18));
    private static final String DIGEST="0123456789abcdef".repeat(4);
    private static UUID id(int i){return new UUID(19,i+1);}
    private static UUID token(int i){return id(i+20);}
    private static OperationBinding operation(int i){
        return new OperationBinding(id(101),3,1,id(111),"M01",1,10,id(i+40),5,DIGEST);
    }
    private static LaunchManifest row(int i,String booster,OperationBinding binding){
        return new LaunchManifest(token(i),id(i),id(10+i),"cinder","cinder_rift",i,FOUR,
                new LaunchManifest.Drop(5+i,31),new Equipment("pack:first","pack:second"),"impact",booster,binding);
    }
    private static DeckParty crew(int count) {
        var group=new DeckParty();
        for(int i=1;i<count;i++){
            assertTrue(group.invite(id(0),id(i),i*41));
            assertTrue(group.accept(id(i),i*41+1));
        }
        for(int i=0;i<count;i++)group.board(id(i),token(i));
        return group;
    }

    @Test void allFourMayClaimFirstAndEveryOtherPilotReceivesTheSameFrozenEffect(){
        for(int first=0;first<4;first++){
            var group=crew(4);
            for(int n=0;n<4;n++){
                int i=(first+n)%4;
                assertEquals(n==0?ACCEPTED:TAKEN,group.edit(id(i),token(i),1,FOUR,VITALITY));
            }
            assertEquals(id(first),group.vitalityOwner(id(0)));
            int chosen=first;
            var rows=IntStream.range(0,4).mapToObj(i->row(i,i==chosen?VITALITY:null,operation(i))).toList();
            var leader=rows.getFirst();
            assertTrue(group.assemble(leader).isEmpty());
            for(int i=3;i>0;i--) {
                assertTrue(group.submit(rows.get(i)));
                assertFalse(group.submit(rows.get(i)));
                assertEquals(EXPIRED,group.edit(id(i),token(i),2,FOUR,null));
            }
            var frozen=group.assemble(leader);
            assertEquals(rows,frozen);
            String wire=DeckParty.bundle(frozen);
            group.disband(id(0));
            for(int i=0;i<4;i++){
                assertNull(group.draft(id(i)));
                assertNull(group.vitalityOwner(id(i)));
                assertFalse(group.waiting(id(i)));
                var mine=LaunchManifest.read(wire,token(0),id(i));
                assertNotNull(mine);
                assertEquals(operation(i),mine.operation());
                assertEquals(FOUR,mine.slots());
                assertEquals(leader.drop(),mine.drop());
                assertEquals(i==first?VITALITY:null,mine.boosterId());
                assertEquals(VITALITY,LaunchManifest.teamBooster(wire,token(0),id(i)));
            }
            assertNull(LaunchManifest.teamBooster(wire,id(234),id(first)));
            assertNull(LaunchManifest.teamBooster(wire,token(0),id(234)));
        }
    }
    @Test void raceLoserCannotReplayAfterReleaseAndChangingOutfitOrLeavingFreesTheSlot(){
        var group=crew(2);
        assertEquals(ACCEPTED,group.edit(id(0),token(0),1,FOUR,VITALITY));
        assertEquals(TAKEN,group.edit(id(1),token(1),1,FOUR,VITALITY));
        assertFalse(group.matches(row(1,VITALITY,null)));
        group.outfitChanged(id(0));
        assertNull(group.vitalityOwner(id(0)));
        assertEquals(EXPIRED,group.edit(id(1),token(1),1,FOUR,VITALITY));
        assertEquals(ACCEPTED,group.edit(id(1),token(1),2,FOUR,VITALITY));
        assertEquals(ACCEPTED,group.edit(id(1),token(1),3,FOUR,null));
        assertEquals(EXPIRED,group.edit(id(1),token(1),2,FOUR,VITALITY));
        assertEquals(INVALID,group.edit(id(1),token(1),4,FOUR,"infinite"));
        assertEquals(INVALID,group.edit(id(1),token(1),5,List.of("-","-","-","-","-"),null));
        assertEquals(ACCEPTED,group.edit(id(1),token(1),6,FOUR,VITALITY));
        group.unseat(id(1),token(1));
        assertNull(group.vitalityOwner(id(0)));
        group.board(id(1),token(99));
        assertEquals(EXPIRED,group.edit(id(1),token(1),7,FOUR,VITALITY));
        assertEquals(ACCEPTED,group.edit(id(1),token(99),1,FOUR,VITALITY));
        group.unseat(id(1),token(1));
        assertEquals(id(1),group.vitalityOwner(id(0)));
        group.reset(id(0));
        assertNull(group.vitalityOwner(id(0)));
    }
    @Test void neverMixMapsOrDuplicateTheBoostInTheDispatchBundle(){
        var a=row(0,VITALITY,operation(0));
        assertThrows(IllegalArgumentException.class,()->DeckParty.bundle(List.of(a,row(1,VITALITY,operation(1)))));
        assertThrows(IllegalArgumentException.class,()->DeckParty.bundle(List.of(a,row(1,null,null))));
        var wrong=operation(1).withDigest("f".repeat(64));
        assertThrows(IllegalArgumentException.class,()->DeckParty.bundle(List.of(a,row(1,null,wrong))));
        var team=crew(2);
        assertTrue(team.submit(row(1,null,wrong)));
        assertTrue(team.assemble(row(0,null,operation(0))).isEmpty());
    }
    @Test void oldTestAndSoloBoosterAndUndoWindowRemainSeparate(){
        var team=crew(1);
        var old=row(0,null,null);
        String wire=DeckParty.bundle(team.assemble(old));
        assertEquals(old.encode(),wire);
        assertNull(LaunchManifest.teamBooster(wire,old.request(),old.owner()));
        assertEquals(ACCEPTED,team.edit(id(0),token(0),1,FOUR,VITALITY));
        var boosted=row(0,VITALITY,null);
        String active=DeckParty.bundle(team.assemble(boosted));
        assertEquals(VITALITY,LaunchManifest.teamBooster(active,old.request(),old.owner()));
        var window=new ReadyWindow();
        window.press(10,FOUR,old.equipment(),old.grenade(),VITALITY);
        assertEquals(500,window.undoRemaining(10));
        assertEquals(1,window.undoRemaining(509));
        window.undo(509);
        assertNull(window.take(510));
        window.press(600,FOUR,old.equipment(),old.grenade(),VITALITY);
        window.undo(1100);
        assertEquals(VITALITY,window.take(1100).boosterId());
        assertNull(window.take(1200));
        team.clear();
        assertNull(team.draft(id(0)));
    }
}
