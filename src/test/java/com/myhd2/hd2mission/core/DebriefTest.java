package com.myhd2.hd2mission.core;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

final class DebriefTest {
    @Test void partialExtractionIncludesTheWholeSquadAndHonestAccuracy() {
        var cards=new ArrayList<Debrief.Card>();
        for (int i=0;i<4;i++) cards.add(new Debrief.Card(UUID.randomUUID(),"队员"+i,
                i!=3,i==1,i==2,120+i,72,5,3,2,i*10,i*6));
        var result=new Debrief(cards);
        assertEquals(result,Debrief.decode(result.encode()));
        assertEquals("—",cards.getFirst().accuracy());
        assertEquals("60.0%",cards.getLast().accuracy());
        assertFalse(result.cards().getLast().extracted());
    }

    @Test void badCountersDuplicatesOrBrokenPacketsAreNotDisplayed() {
        UUID id=UUID.randomUUID();
        var card=new Debrief.Card(id,"Alpha",true,false,false,100,3,2,1,1,10,4);
        assertThrows(IllegalArgumentException.class,()->new Debrief(List.of(card,card)));
        assertThrows(IllegalArgumentException.class,()->new Debrief.Card(id,"Alpha",true,false,false,100,3,2,1,1,10,11));
        String encoded=new Debrief(List.of(card)).encode();
        assertNull(Debrief.decode(encoded.substring(0,encoded.length()-3)));
        assertNull(Debrief.decode(encoded+"AAAA"));
        assertNull(Debrief.decode("a".repeat(Debrief.MAX_CHARS+1)));
        assertNull(Debrief.decode(""));
    }
}
