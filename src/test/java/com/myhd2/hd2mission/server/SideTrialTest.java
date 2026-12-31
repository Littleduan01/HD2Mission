package com.myhd2.hd2mission.server;

import com.myhd2.hd2mission.server.SideGame.Cue;
import com.myhd2.hd2mission.server.SideGame.Player;
import com.myhd2.hd2mission.server.SideGame.Point;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Deterministic, local two-player scripts, using the production input, timer and presence rules. */
final class SideTrialTest {
    private static final UUID A = new UUID(19, 1), B = new UUID(19, 2);
    private static final long[] SEEDS = {0, 1, 2, 3, 4, 5, -1, Long.MIN_VALUE, Long.MAX_VALUE};

    private static final class Trial implements SideGame.Round {
        final SideGame game;
        final Map<UUID, Player> players = new LinkedHashMap<>();
        final List<String> messages = new ArrayList<>();
        final List<Point> waves = new ArrayList<>();
        final List<Cue> cues = new ArrayList<>();
        long tick;
        Point marker;
        boolean clear = true, aimed = true, wounded, blocked;
        int treatments, scans, orders, consumed, crossings;
        UUID holder;

        Trial(SideGame game) { this.game = game; }
        @Override public long now() { return tick; }
        @Override public List<Player> players() { return List.copyOf(players.values()); }
        @Override public boolean clear(Player p, Point target) { return clear; }
        @Override public boolean aimed(Player p, Point target) { return aimed; }
        @Override public void tell(UUID id, String text) { messages.add(text); }
        @Override public void cue(Cue type, Point point) { cues.add(type); }
        @Override public void wave(int number, Point point) {
            assertEquals(waves.size(), number);
            assertTrue(number >= 0 && number < 4);
            waves.add(point);
        }
        @Override public void pin(Point point) { marker = point; }
        @Override public void orderSeal() { orders++; }
        @Override public UUID holder() { return holder; }
        @Override public boolean consume(UUID id) {
            if (!id.equals(holder)) return false;
            consumed++;
            holder = null;
            return true;
        }
        @Override public boolean healTeam() {
            if (!wounded) return false;
            wounded = false;
            treatments++;
            return true;
        }
        @Override public void trackThreat() {
            scans++;
            marker = new Point(scans, 2);
        }
        @Override public boolean sail(int previous, int target) {
            if (blocked) return false;
            assertEquals(1, Math.abs(target - previous));
            for (var p : players()) if (SideSurvey.Ferry.aboard(p, previous)) {
                put(p.id(), p.x(), p.y(), p.z() + target - previous, p.crouched(), p.heading(), p.capacity());
            }
            crossings++;
            return true;
        }
        void put(UUID id, double x, double y, double z, boolean crouch, int heading, int room) {
            players.put(id, new Player(id, x, y, z, crouch, true, false, heading, room));
        }
        void stand(UUID id, Point target, boolean crouch) {
            put(id, target.x(), target.y(), target.z(), crouch, 0, 3);
        }
        void advance(int ticks) {
            for (int i = 0; i < ticks; i++) {
                tick++;
                game.tick(this);
            }
        }
        boolean press(UUID id, int index, boolean crouch) {
            advance(6);
            stand(id, game.point(index), crouch);
            return game.press(this, id);
        }
        void use(UUID id, int index) { assertTrue(press(id, index, false), () -> "Control " + index + " " + game.hint()); }
        void depart(UUID id) { players.remove(id); advance(1); }
        void finish() {
            assertTrue(game.done(), game::hint);
            assertFalse(game.press(this, A));
            assertFalse(game.press(this, B));
            game.close();
            int before = game.revision(), effects = messages.size() + cues.size() + waves.size();
            advance(80);
            assertFalse(game.press(this, A));
            assertEquals(before, game.revision());
            assertEquals(effects, messages.size() + cues.size() + waves.size());
        }
    }

    @Test void allEighteenRejectRemoteStaleAndObstructedInputAndStopWhenAbandoned() {
        for (int i = 3; i <= 20; i++) {
            var g = SideGame.create(i < 10 ? "S0" + i : "S" + i, 19);
            var r = new Trial(g);
            assertFalse(r.game.press(r, A));
            r.stand(A, new Point(20, 21), false);
            assertFalse(g.press(r, A));
            r.clear = false;
            assertFalse(r.press(A, 0, false));
            assertFalse(g.done());
            g.close();
            r.clear = true;
            int revision = g.revision();
            assertFalse(r.press(B, 0, true));
            r.advance(300);
            assertEquals(revision, g.revision());
            assertFalse(g.done());
            assertTrue(r.waves.size() <= 4);
        }
        assertThrows(IllegalArgumentException.class, () -> SideGame.create("S02", 1));
    }

    @Test void sporesNeedTheCorrectCardinalForThreeSeconds() {
        for (long seed : SEEDS) {
            var g = new SideExpedition.Fan(seed);
            var r = new Trial(g);
            int goal = Math.floorMod(seed, 4);
            r.put(A, 0, 0, 1.5, false, (goal + 1) % 4, 1);
            assertTrue(g.press(r, A));
            r.advance(70);
            assertFalse(g.done());
            assertTrue(r.cues.contains(Cue.ERROR));
            r.put(B, 0, 0, 1.5, false, goal, 1);
            assertTrue(g.press(r, B));
            r.advance(32);
            assertTrue(g.press(r, A));
            assertEquals(0, g.vented);
            assertTrue(g.press(r, B));
            r.advance(59);
            assertFalse(g.done());
            r.advance(1);
            r.finish();
        }
    }

    @Test void circuitNeedsContinuousPowerRatherThanThreeDistinctInteractions() {
        for (long seed : SEEDS) {
            var g = new SideExpedition.Circuit(seed);
            var r = new Trial(g);
            for (int i = 2; i >= 0; i--) {
                int desired = 1 + Math.floorMod(seed + i, 2);
                if (desired == 2) assertTrue(r.press(B, i, true));
                else r.use(A, i);
                if (i != 0) assertEquals(0, g.connected());
            }
            assertEquals(3, g.connected());
            r.finish();
        }
    }

    @Test void badgeRequiresTheLogThenTheCorrectPhysicalCardWithReturnAndLogout() {
        for (long seed : SEEDS) {
            var g = new SideExpedition.Badge(seed);
            var r = new Trial(g);
            int correct = Math.floorMod(seed, 6) + 1;
            int wrong = 1 + correct % 6;
            assertFalse(r.press(A, correct, false));
            r.use(A, 0);
            r.use(A, wrong);
            assertFalse(r.press(A, 7, false));
            assertFalse(r.press(B, correct, false));
            r.use(A, wrong);
            r.use(B, correct);
            r.depart(B);
            assertNull(g.carrier);
            assertFalse(r.press(A, 7, false));
            r.use(A, correct);
            r.use(A, 7);
            assertNull(g.carrier);
            r.finish();
        }
    }

    @Test void balloonNeedsStableSignalAndForecastMatchesTheNextActualLocalSquall() {
        for (long seed : SEEDS) {
            var g = new SideExpedition.Balloon(seed);
            var r = new Trial(g);
            for (int n = 0; n < g.min + 2; n++) r.use(A, 0);
            r.advance(85);
            assertFalse(g.good());
            assertFalse(g.done());
            assertTrue(r.press(B, 0, true));
            r.advance(37);
            r.players.clear();
            r.advance(40);
            assertEquals(37, g.stable);
            r.stand(A, SideGame.PANEL, false);
            r.advance(43);
            assertTrue(g.done());
            int duration = g.next(r.now());
            assertEquals(g.squall(r.now()), g.squall(r.now() + duration - 1));
            assertNotEquals(g.squall(r.now()), g.squall(r.now() + duration));
            assertTrue(r.messages.stream().anyMatch(s -> s.contains("气象预报")));
            r.finish();
        }
    }

    @Test void roverNeedsBothTracksAndNearbyGuidesBeforeItMarksTheRealRamp() {
        var g = new SideExpedition.Rover();
        var r = new Trial(g);
        r.use(A, 1);
        assertFalse(r.press(A, 1, false));
        r.use(B, 0);
        r.players.clear();
        r.advance(50);
        assertEquals(-8, g.x);
        r.stand(A, new Point(-8, -2), false);
        r.advance(80);
        assertFalse(g.done());
        assertEquals(-4, g.x);
        for (int i = 0; i < 12; i++) {
            r.stand(B, new Point(g.x, -2), false);
            r.advance(8);
        }
        assertEquals(new Point(9, 3, -10), r.marker);
        int x = g.x;
        r.advance(20);
        assertNotEquals(x, g.x);
        r.finish();
    }

    @Test void passageResetsOnlyItsRunnerOnNoiseSkippingOrDisconnectAndHasAWaveBudget() {
        var g = new SideExpedition.Passage();
        var r = new Trial(g);
        assertFalse(r.press(A, 0, false));
        assertTrue(r.press(A, 0, true));
        r.depart(A);
        assertNull(g.runner);
        for (int i = 0; i < 4; i++) {
            assertTrue(r.press(A, 0, true));
            r.stand(A, i == 0 ? SideExpedition.Passage.ENTRY : SideExpedition.Passage.EXIT, i != 0);
            r.advance(1);
            assertEquals(0, g.gate);
            assertNull(g.runner);
        }
        assertEquals(2, r.waves.size());
        assertTrue(r.press(B, 0, true));
        assertFalse(r.press(A, 0, true));
        for (int i = 1; i <= 28; i++) {
            r.put(B, 4, 0, 6 - i * .5, true, 0, 1);
            r.advance(1);
        }
        assertEquals(5, g.gate);
        assertEquals(0, g.alarmUntil);
        r.finish();
    }

    @Test void beaconComparesAllPulseTracesAndRestoresMistakenShutdown() {
        for (long seed : SEEDS) {
            var g = new SideStations.Beacons(seed);
            var r = new Trial(g);
            r.use(A, 1);
            assertFalse(r.press(A, g.falseIndex, true));
            r.use(B, 0);
            r.use(B, 2);
            assertEquals(g.point(g.falseIndex), r.marker);
            assertEquals(g.period(g.source()), g.period(g.falseIndex));
            assertTrue(g.flashing(g.falseIndex, 8));
            assertFalse(g.flashing(g.source(), 8));
            assertTrue(r.press(B, g.source(), true));
            assertFalse(r.press(A, g.falseIndex, true));
            r.use(B, g.source());
            assertTrue(r.press(A, g.falseIndex, true));
            assertEquals(g.point(g.source()), r.marker);
            assertFalse(g.flashing(g.falseIndex, 0));
            assertTrue(g.flashing(g.source(), 0));
            r.finish();
        }
    }

    @Test void lampIsNotAccessibleFromGroundOrFromUnderTheDeck() {
        var g = new SideStations.Lighthouse();
        var r = new Trial(g);
        r.stand(A, new Point(1, -6), false);
        assertFalse(g.press(r, A));
        r.stand(B, new Point(0, 5, -6), false);
        assertFalse(g.press(r, B));
        r.use(A, 0);
        assertEquals(new Point(0, 7, -7), r.marker);
        r.finish();
    }

    @Test void balanceRequiresAllMassReturnsDroppedCargoAndLowersEverySegment() {
        var g = new SideStations.Bridge();
        var r = new Trial(g);
        r.use(A, 0);
        assertFalse(r.press(B, 0, false));
        r.depart(A);
        r.use(B, 0);
        r.put(B, 0, -3, -6, false, 0, 1);
        r.advance(1);
        assertEquals(-1, g.held(B));
        r.use(A, 0);
        r.use(A, 3);
        r.use(B, 1);
        r.use(B, 3);
        r.use(A, 2);
        r.use(A, 3);
        assertFalse(g.done());
        assertEquals(6, g.load(0));
        r.use(B, 3);
        r.use(B, 4);
        r.advance(23);
        assertEquals(5, g.deck);
        assertFalse(g.done());
        r.advance(1);
        assertEquals(6, g.deck);
        r.finish();
    }

    @Test void treatmentCannotMoveOnFromWrongPodOrPayTwice() {
        for (long seed : SEEDS) {
            var g = new SideStations.Clinic(seed);
            var r = new Trial(g);
            int wrong = (g.need() + 1) % 3;
            r.use(A, wrong);
            assertFalse(r.press(A, g.need(), false));
            assertTrue(r.press(B, wrong, true));
            for (int i = 0; i < 3; i++) r.use(i == 1 ? A : B, g.need());
            r.stand(A, SideGame.PANEL, false);
            r.advance(20);
            assertEquals(0, r.treatments);
            r.wounded = true;
            r.advance(20);
            assertEquals(1, r.treatments);
            r.wounded = true;
            r.advance(50);
            assertEquals(1, r.treatments);
            r.finish();
        }
    }

    @Test void sealOrdersOnceRecoversFromMistakesAndStopsOnlyTheChosenVent() {
        for (long seed : SEEDS) {
            var g = new SideStations.Vents(seed);
            var r = new Trial(g);
            int wrong = (g.active + 1) % 3;
            assertFalse(r.press(A, wrong, false));
            r.use(A, g.active);
            assertFalse(r.press(B, g.active, false));
            assertEquals(1, r.orders);
            assertFalse(g.done());
            r.holder = B;
            r.use(B, wrong);
            assertFalse(r.press(B, g.active, false));
            r.use(B, wrong);
            r.use(B, wrong);
            r.holder = null;
            r.depart(B);
            assertEquals(-1, g.wrong);
            r.holder = A;
            r.use(A, g.active);
            assertEquals(1, r.consumed);
            int spawned = r.waves.size();
            assertTrue(spawned > 0 && spawned <= 4);
            assertTrue(r.waves.stream().allMatch(p -> p.x() == g.point(g.active).x() && p.z() == -10));
            r.advance(1800);
            assertEquals(spawned, r.waves.size());
            r.finish();
        }
    }

    @Test void mixedPackCapacityConservesStockEvenAfterHandoff() {
        var g = new SideStations.Haul();
        var r = new Trial(g);
        r.put(A, -8, 0, -5, false, 0, 1);
        assertTrue(g.press(r, A));
        assertFalse(g.press(r, A));
        assertEquals(1, g.held());
        r.use(B, 1);
        assertEquals(4, g.held());
        r.depart(B);
        assertEquals(3, g.stock[1]);
        assertEquals(1, g.held());
        r.use(A, 4);
        assertFalse(r.press(A, 4, false));
        r.use(A, 1);
        r.use(B, 2);
        r.use(A, 4);
        r.use(B, 4);
        assertEquals(7, g.deposited);
        r.use(B, 3);
        assertEquals(1, g.held());
        r.use(B, 4);
        assertEquals(8, g.deposited);
        assertEquals(4, SideStations.Haul.total(g.stock));
        r.finish();
    }

    @Test void fissureRequiresTwoDifferentClearGroundedViews() {
        var g = new SideSurvey.Fissure();
        var r = new Trial(g);
        r.aimed = false;
        assertFalse(r.press(A, 1, false));
        r.aimed = true;
        r.use(A, 1);
        assertFalse(r.press(B, 1, false));
        assertFalse(g.done());
        assertNull(r.marker);
        r.use(B, 0);
        assertEquals(new Point(0, -11), r.marker);
        r.finish();
    }

    @Test void overcooledValveWarmsBackUpAndNeedsConcurrentStability() {
        var g = new SideSurvey.Coolant();
        var r = new Trial(g);
        for (int i = 0; i < 4; i++) r.use(A, 0);
        assertTrue(g.temperature[0] < 38);
        for (int i = 0; i < 3; i++) assertTrue(r.press(B, 0, true));
        for (int i = 0; i < 3; i++) { r.use(A, 1); r.use(B, 2); }
        assertEquals(3, g.count());
        r.advance(39);
        assertFalse(g.done());
        r.advance(1);
        r.finish();
    }

    @Test void inspectionBacktracksWithoutLosingEarlierRecords() {
        var g = new SideSurvey.Trail(61);
        var r = new Trial(g);
        assertFalse(r.press(B, 4, false));
        r.use(A, 0);
        r.use(B, 5);
        assertTrue(g.lost);
        assertEquals(1, g.next);
        for (int i = 1; i < 5; i++) r.use(i % 2 == 0 ? A : B, i);
        assertFalse(g.lost);
        assertEquals(g.cache, r.marker);
        r.finish();
    }

    @Test void probeRejectsLateArrivalThenExpiresTheMovingThreatPin() {
        var g = new SideSurvey.Probe();
        var r = new Trial(g);
        assertFalse(r.press(A, 0, false));
        r.stand(B, g.point(1), false);
        r.advance(114);
        assertEquals(120, r.tick);
        assertTrue(g.press(r, B));
        r.advance(100);
        assertTrue(r.scans > 0);
        assertNotNull(r.marker);
        r.advance(300);
        assertTrue(g.expired);
        assertNull(r.marker);
        int scans = r.scans;
        r.advance(100);
        assertEquals(scans, r.scans);
        r.finish();
    }

    @Test void allRadioPatternsRequireReproductionAndTheRightTiming() {
        for (int seed = 0; seed < 16; seed++) {
            var g = new SideSurvey.Radio(seed);
            var r = new Trial(g);
            r.use(B, 0);
            r.depart(B);
            assertNull(g.listener);
            r.use(A, 0);
            r.advance(140);
            assertFalse(r.press(B, 0, false));
            assertTrue(r.press(A, 0, !g.sustained(0)));
            assertNull(g.listener);
            r.use(A, 0);
            r.advance(140);
            assertTrue(r.press(A, 0, g.sustained(0)));
            r.advance(35);
            assertNull(g.listener);
            assertFalse(g.done());
            r.use(B, 0);
            r.advance(140);
            for (int i = 0; i < 4; i++) {
                r.stand(B, SideGame.PANEL, (seed & 1 << i) != 0);
                assertTrue(g.press(r, B));
                r.advance(g.duration(i));
            }
            assertTrue(r.messages.contains(SideSurvey.Radio.MESSAGE));
            assertEquals(SideSurvey.Radio.SUPPLY, r.marker);
            r.finish();
        }
    }

    @Test void publicFerryReturnsWhenEmptyButKeepsServingAnOnboardTeammate() {
        var g = new SideSurvey.Ferry();
        var r = new Trial(g);
        r.use(A, 0);
        r.use(A, 2);
        r.advance(100);
        assertTrue(g.done());
        r.depart(A);
        r.advance(30);
        r.stand(A, g.point(2), false);
        r.advance(13);
        assertEquals(-7, g.z);
        r.depart(A);
        r.advance(40);
        assertEquals(SideSurvey.Ferry.SOUTH, g.z);
        assertEquals(SideSurvey.Ferry.Phase.OPEN, g.phase);
        r.stand(A, g.point(2), false);
        r.stand(B, g.point(2), false);
        r.advance(13);
        assertEquals(-7, g.z);
        r.depart(A);
        r.advance(35);
        assertEquals(SideSurvey.Ferry.NORTH, g.z);
        assertTrue(SideSurvey.Ferry.aboard(r.player(B), g.z));
        r.depart(B);
        r.stand(B, g.point(0), false);
        r.advance(80);
        assertEquals(SideSurvey.Ferry.SOUTH, g.z);
        assertTrue(r.player(B).near(g.point(0), 1));
        r.finish();
    }

    @Test void eitherDockRoundTripBlockedRetryDisconnectAndPublicCrossing() {
        for (int origin : new int[]{0, 1}) {
            var g = new SideSurvey.Ferry();
            var r = new Trial(g);
            assertFalse(r.press(A, 2, false));
            r.use(A, origin);
            r.advance(40);
            assertEquals(SideSurvey.Ferry.Phase.BOARD, g.phase);
            r.use(A, 2);
            r.blocked = true;
            r.advance(29);
            assertEquals(g.origin, g.z);
            r.blocked = false;
            r.advance(9);
            assertNotEquals(g.origin, g.z);
            r.depart(A);
            r.advance(80);
            assertEquals(SideSurvey.Ferry.Phase.CHOOSE, g.phase);
            assertEquals(g.origin, g.z);
            assertFalse(g.done());
            r.use(B, origin);
            r.use(B, 2);
            r.stand(A, g.point(2), false);
            int before = r.crossings;
            r.advance(100);
            assertEquals(6, r.crossings - before);
            assertEquals(g.origin, g.z);
            assertTrue(SideSurvey.Ferry.aboard(r.player(A), g.z));
            assertTrue(SideSurvey.Ferry.aboard(r.player(B), g.z));
            r.stand(A, g.point(origin), false);
            r.stand(B, g.point(origin), false);
            r.advance(30);
            r.stand(A, g.point(2), false);
            r.advance(60);
            assertNotEquals(g.origin, g.z);
            assertTrue(SideSurvey.Ferry.aboard(r.player(A), g.z));
            r.finish();
        }
    }
}
