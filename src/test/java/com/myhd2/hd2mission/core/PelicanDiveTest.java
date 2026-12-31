package com.myhd2.hd2mission.core;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class PelicanDiveTest {
    private static final PelicanDive.Point DESTROYER_PORT = new PelicanDive.Point(.5, 195, 10.5);
    private static final PelicanDive.Point HOVER_ANCHOR = new PelicanDive.Point(32.5, 109, 28.75);

    @Test void startsAtTheAssignedDestroyerAndSettlesAtTheLandingAnchor() {
        var dive = new PelicanDive(DESTROYER_PORT, HOVER_ANCHOR);
        var launch = dive.at(0);
        var stable = dive.at(dive.ticks());
        assertEquals(DESTROYER_PORT, launch.position());
        assertTrue(launch.pitch() <= -40);
        assertTrue(launch.yaw() > 0);
        assertEquals(HOVER_ANCHOR, stable.position());
        assertEquals(0, stable.pitch());
        assertEquals(0, stable.yaw());
        assertEquals(PelicanFlight.APPROACH_TICKS, stable.animationAge());
    }

    @Test void pathDescendsContinuouslyAndVisualPhaseFollowsTheServerTimeline() {
        var dive = new PelicanDive(DESTROYER_PORT, HOVER_ANCHOR);
        var previous = dive.at(0);
        assertTrue(dive.ticks() > PelicanFlight.APPROACH_TICKS);
        for (int tick = 1; tick <= dive.ticks(); tick++) {
            var next = dive.at(tick);
            assertTrue(next.position().y() <= previous.position().y());
            assertTrue(next.position().y() >= HOVER_ANCHOR.y());
            assertTrue(next.animationAge() >= previous.animationAge());
            assertTrue(previous.position().y() - next.position().y() < 4);
            previous = next;
        }
    }

    @Test void changingTheAssignedVesselChangesTheDiveAndImpossibleHeightsAreRejected() {
        var baseline = new PelicanDive(DESTROYER_PORT, HOVER_ANCHOR);
        var other = new PelicanDive(new PelicanDive.Point(120, 195, 10.5), HOVER_ANCHOR);
        assertNotEquals(baseline.at(0).yaw(), other.at(0).yaw());
        assertNotEquals(baseline.at(20).position(), other.at(20).position());
        assertThrows(IllegalArgumentException.class, () -> new PelicanDive(HOVER_ANCHOR, DESTROYER_PORT));
    }

    @Test void changingVesselsDuringTheCallUsesTheNewPortAndPreservesTheAdvertisedDuration() {
        var original = new PelicanDive(DESTROYER_PORT, HOVER_ANCHOR);
        var newPort = new PelicanDive.Point(135, 198, 5);
        var rerouted = original.launchFrom(newPort);
        assertEquals(newPort, rerouted.at(0).position());
        assertEquals(original.ticks(), rerouted.ticks());
        assertEquals(HOVER_ANCHOR, rerouted.at(rerouted.ticks()).position());
    }

    @Test void generatedTerrainApproachClearsRidgesThenBanksDownToThePad() {
        var original = PelicanDive.aboveTerrain(DESTROYER_PORT, HOVER_ANCHOR);
        var newPort = new PelicanDive.Point(-120, 187, 22);
        var rerouted = original.launchFrom(newPort);
        assertEquals(original.ticks(), rerouted.ticks());
        var midpoint = rerouted.at(15).position();
        assertEquals(newPort.y(), midpoint.y());
        assertNotEquals(HOVER_ANCHOR.x(), midpoint.x());
        var descent = rerouted.at(rerouted.ticks() * 9 / 10);
        assertTrue(Math.hypot(HOVER_ANCHOR.x()-descent.position().x(),
                HOVER_ANCHOR.z()-descent.position().z()) > 0.2);
        assertTrue(HOVER_ANCHOR.y() < descent.position().y() && descent.position().y() < newPort.y());
        assertTrue(descent.pitch() < 0 && descent.roll() < 0);
        var prev = rerouted.at(0);
        double turns = 0;
        for(int i=1; i<=rerouted.ticks(); i++) {
            var frame=rerouted.at(i);
            assertTrue(frame.position().y()<=prev.position().y());
            double change=Math.IEEEremainder(frame.yaw()-prev.yaw(),360);
            assertTrue(Math.abs(change)<10);
            turns+=change;
            prev=frame;
        }
        assertTrue(turns>500 && turns<910);
        assertEquals(0,prev.roll());
        assertEquals(0,prev.yaw());
        assertEquals(HOVER_ANCHOR, rerouted.at(rerouted.ticks()).position());
    }

    @Test void onlyTheDescendingStepsOfTheBankedArrivalOpenTheEarlyFireWindow() {
        var direct = new PelicanDive(DESTROYER_PORT, HOVER_ANCHOR);
        for (int age = 0; age <= direct.ticks(); age++) assertFalse(direct.inBankedDescent(age));
        var distant = new PelicanDive.Point(-560, 205, 22);
        for (var dive : List.of(PelicanDive.aboveTerrain(DESTROYER_PORT, HOVER_ANCHOR),
                PelicanDive.aboveTerrain(distant, HOVER_ANCHOR).launchFrom(DESTROYER_PORT))) {
            for (int age = 0; age <= dive.ticks() + 1; age++) {
                boolean dropping = dive.at(age).position().y() < dive.at(age - 1).position().y();
                assertEquals(dropping, dive.inBankedDescent(age), "age=" + age);
            }
        }
    }

    @Test void oneArrivalBurstCanStartInTheTurnFinishInHoverOrWaitForALateTarget() {
        var dive = PelicanDive.aboveTerrain(DESTROYER_PORT, HOVER_ANCHOR);
        int anchor = dive.ticks();
        for (int visibleFrom : List.of(anchor - 40, anchor - 5, anchor + 5)) {
            var burst = new PelicanBurst();
            var shots = new ArrayList<Integer>();
            for (int age = 1; age <= anchor + PelicanFlight.HOVER_TICKS; age++) {
                if (age <= anchor && !dive.inBankedDescent(age)) continue;
                if (burst.pollSearch(false, age) && age >= visibleFrom) burst.begin(age);
                if (burst.pollShot(age)) shots.add(age);
            }
            assertEquals(List.of(visibleFrom, visibleFrom + 3, visibleFrom + 6), shots);
            if (visibleFrom < anchor) assertTrue(dive.at(shots.getFirst()).roll() < 0);
        }
    }

    @Test void departureClimbsTowardEveryShipsBearingAndTheCameraReleases() {
        for (int i=0;i<360;i+=5) {
            double x=120*Math.sin(Math.toRadians(i)), z=-120*Math.cos(Math.toRadians(i));
            var route=PelicanFlight.Homeward.toward(x,112,z,52);
            var last=route.at(0);
            for (int tick=1;tick<=PelicanFlight.TAKEOFF_TICKS+PelicanFlight.EXIT_TICKS;tick++) {
                var next=route.at(tick);
                assertTrue(next.y()>=last.y());
                assertTrue(Math.abs(next.yaw()-last.yaw())<5);
                assertTrue(Math.hypot(next.x()-last.x(),next.z()-last.z())<2);
                last=next;
            }
            assertEquals(0,x*last.z()-z*last.x(),1e-7);
            assertTrue(x*last.x()+z*last.z()>0);
            assertTrue(last.y()>65);
        }
    }
}
