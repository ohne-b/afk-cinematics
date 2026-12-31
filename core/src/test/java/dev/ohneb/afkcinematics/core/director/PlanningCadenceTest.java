package dev.ohneb.afkcinematics.core.director;

import dev.ohneb.afkcinematics.core.Geometry;
import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Scene;
import dev.ohneb.afkcinematics.core.Shot;
import dev.ohneb.afkcinematics.core.Vec;
import dev.ohneb.afkcinematics.core.config.CinematicConfig;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class PlanningCadenceTest {
    private static final Scene RIDGE = new Scene(new Vec(0, 5, 6), new Vec(0, 7, -4), Scene.Kind.LANDSCAPE, 8);

    private static class Landscape implements Geometry {
        int probes;
        @Override public boolean clear(Vec from, Vec to, double margin) { return true; }
        @Override public boolean visible(Vec from, Vec to, double margin) { return true; }
        @Override public Scene scenery(Vec anchor, Pose original, double bearing, int probe) {
            probes++;
            return probe == Scene.PROBES - 1 ? RIDGE : null;
        }
    }

    private static CinematicSession session(Geometry world, CinematicConfig.Pace pace) {
        var config = new CinematicConfig();
        config.shots = EnumSet.of(Shot.Type.ARC);
        config.subject = CinematicConfig.Subject.SCENERY;
        config.pace = pace;
        return new CinematicSession(Vec.ZERO, new Pose(Vec.ZERO, 0, 0), 0, config, world, new Random(2));
    }

    @Test void portraitOnlyMixedEntrySkipsAllSceneryProbes() {
        var world = new Landscape();
        var config = new CinematicConfig();
        config.playerShare = 0;
        config.shots = EnumSet.of(Shot.Type.PORTRAIT);
        var session = new CinematicSession(Vec.ZERO, new Pose(Vec.ZERO, 0, 0), 0, config, world, new Random(2));
        session.tick(0);
        assertEquals(0, world.probes);
        assertNotNull(session.frame(0));
        assertEquals(Shot.Type.PORTRAIT, session.type());
    }

    @Test void incompatibleAfkSelectionStopsWithoutQueryingTerrain() {
        var world = new Landscape();
        var config = new CinematicConfig();
        config.shots = EnumSet.of(Shot.Type.ESCORT, Shot.Type.FLOAT);
        var session = new CinematicSession(Vec.ZERO, new Pose(Vec.ZERO, 0, 0), 0, config, world, new Random(2));
        session.tick(0);
        assertEquals(0, world.probes);
        assertTrue(session.ended());
    }

    @Test void sparseClientTicksDoNotLeaveTheCameraParkedAtTheEndOfItsPath() {
        for (long step : new long[]{100_000_000L, 250_000_000L, 500_000_000L, 900_000_000L}) {
            verifyCadence(step, CinematicConfig.Pace.SHORT);
            verifyCadence(step, CinematicConfig.Pace.QUICK);
        }
    }

    @Test void mixedSearchMakesTimeForAClearLandscapeWhenEveryPlayerAngleIsBlocked() {
        for (long step : new long[]{900_000_000L, 500_000_000L, 250_000_000L, 100_000_000L, 50_000_000L}) {
            verifyMixedFallback(step, 32, 32, false);
            verifyMixedFallback(step, 6, 32, false);
            verifyMixedFallback(step, 1, 32, false);
            // The camera fits at the surveyed opening, but cannot push forward.
            verifyMixedFallback(step, 1, -3, false);
            verifyMixedFallback(step, 1, -3, true);
        }
    }

    private static void verifyMixedFallback(long step, double halfWidth, double front, boolean movingOnly) {
        var world = new Landscape() {
            int attempts;
            @Override public boolean clear(Vec from, Vec to, double margin) {
                return Math.max(Math.abs(from.x()), Math.abs(to.x())) + margin < halfWidth
                    && Math.max(from.z(), to.z()) + margin < front;
            }
            @Override public Scene scenery(Vec anchor, Pose original, double bearing, int probe) {
                probes++;
                return probe == 0 ? RIDGE : null;
            }
            @Override public boolean valid(Shot shot, Vec entry, Vec... subjects) {
                attempts++;
                return shot.focusStart().y() > 2 && super.valid(shot, entry, subjects);
            }
        };
        var config = new CinematicConfig();
        config.pace = CinematicConfig.Pace.QUICK;
        if (movingOnly) config.shots.removeAll(EnumSet.of(Shot.Type.PAN, Shot.Type.STILL));
        var session = new CinematicSession(Vec.ZERO, new Pose(Vec.ZERO, 0, 0), 0, config, world, new Random(2));
        Pose last = null;
        int take = 0;
        for (long now = 0; now < 120_000_000_000L; now += step) {
            int before = world.attempts + world.probes;
            session.tick(now);
            assertTrue(world.attempts + world.probes - before <= 8);
            Pose pose = session.frame(now);
            assertFalse(session.ended());
            if (pose != null) assertTrue(config.shots.contains(session.type()));
            if (pose != null && session.take() == take && session.type() != Shot.Type.STILL)
                assertNotEquals(last, pose, "Frozen " + session.type() + " at " + now + " with tick " + step);
            last = pose;
            take = session.take();
        }
        assertTrue(take >= 10, "Too few Quick takes with tick " + step);
        assertTrue(world.attempts > take * 3, "Never tried the obstructed player");
    }

    @Test void reusingAMoveAtTheSameLandmarkRechecksTheEntirePath() {
        var config = new CinematicConfig();
        config.shots = EnumSet.of(Shot.Type.DOLLY, Shot.Type.ARC);
        var history = new ShotHistory();
        Vec eye = RIDGE.vantage();
        var previous = new Shot(Shot.Type.ARC, eye, eye.add(new Vec(3, 0, 0)), eye,
            RIDGE.focus(), RIDGE.focus(), 6);
        history.add(RIDGE, previous);
        var moves = new ShotSearch(RIDGE, 0, config, history.lastType(), new Random(2));
        moves.prioritize(history);
        assertSame(previous, moves.nextScenery(new Landscape(), 1));
        assertNull(moves.nextScenery(new Landscape() {
            @Override public boolean clear(Vec from, Vec to, double margin) {
                return Math.max(from.x(), to.x()) + margin < 1;
            }
        }, 1));
    }

    @Test void anOrdinaryClearViewIsKeptInReserveUntilTheDeadline() {
        var world = new Landscape() {
            @Override public double viewQuality(Pose view) { return 4; }
        };
        var history = new ShotHistory();
        Vec eye = RIDGE.vantage();
        history.add(RIDGE, new Shot(Shot.Type.STILL, eye, eye, eye, RIDGE.focus(), RIDGE.focus(), 6));
        var config = new CinematicConfig();
        config.shots = EnumSet.of(Shot.Type.ARC);
        config.subject = CinematicConfig.Subject.SCENERY;
        config.pace = CinematicConfig.Pace.QUICK;
        var planner = new ShotPlanner(Vec.ZERO, new Pose(Vec.ZERO, 0, 0), 0, config, history, new Random(2));
        for (int tick = 1; tick < 6; tick++) {
            planner.prepare(world, 1, 6 - tick);
            assertFalse(planner.ready(), "Keep looking for a stronger angle while time permits");
        }
        planner.prepare(world, 1, 0);
        assertTrue(planner.ready());
        assertTrue(world.probes < Scene.PROBES);
        assertSame(RIDGE, planner.takePrepared().scene());
    }

    @Test void aLatePlayerFallbackCannotStrandTheLastLandscapeProbe() {
        var world = new Landscape() {
            int rejected;
            @Override public boolean valid(Shot shot, Vec entry, Vec... subjects) {
                if (shot.focusStart().y() > 2) return true;
                rejected++;
                return false;
            }
        };
        var config = new CinematicConfig();
        config.playerShare = 0;
        var planner = new ShotPlanner(Vec.ZERO, new Pose(Vec.ZERO, 0, 0), 0, config, new ShotHistory(), new Random(2));
        for (int tick = 0; tick < 10 && !planner.ready(); tick++) planner.prepare(world, .9, 0);
        assertTrue(world.rejected > 0 && world.rejected <= 8);
        assertEquals(Scene.PROBES, world.probes);
        assertSame(RIDGE, planner.takePrepared().scene());
    }

    @Test void aBlockedEarlyAngleDoesNotDiscardTheLastTerrainProbes() {
        var clearing = new Scene(new Vec(15, 2, 0), new Vec(15, 3, -6), Scene.Kind.LANDSCAPE, 8);
        var world = new Landscape() {
            int blocked;
            @Override public Scene scenery(Vec anchor, Pose original, double bearing, int probe) {
                probes++;
                return probe == Scene.PROBES - 1 ? clearing : null;
            }
            @Override public boolean clear(Vec from, Vec to, double margin) {
                if (from.x() > 10) return true;
                blocked++;
                return false;
            }
        };
        var history = new ShotHistory();
        Vec eye = RIDGE.vantage();
        history.add(RIDGE, new Shot(Shot.Type.STILL, eye, eye, eye, RIDGE.focus(), RIDGE.focus(), 6));
        var config = new CinematicConfig();
        config.shots = EnumSet.of(Shot.Type.STILL);
        config.subject = CinematicConfig.Subject.SCENERY;
        config.pace = CinematicConfig.Pace.QUICK;
        var planner = new ShotPlanner(Vec.ZERO, new Pose(Vec.ZERO, 0, 0), 0, config, history, new Random(2));
        for (int tick = 0; tick < 10 && !planner.ready(); tick++) planner.prepare(world, .9, Math.max(0, 6 - tick * .9));
        assertTrue(world.blocked > 0);
        assertEquals(Scene.PROBES, world.probes);
        assertSame(clearing, planner.takePrepared().scene());
    }

    private static void verifyCadence(long step, CinematicConfig.Pace pace) {
        Landscape world = new Landscape();
        var session = session(world, pace);
        Pose last = null;
        int take = 0;
        for (long now = 0; now < 90_000_000_000L; now += step) {
            int probes = world.probes;
            session.tick(now);
            Pose pose = session.frame(now);
            assertTrue(world.probes - probes <= 8, "Terrain catch-up must stay bounded");
            assertFalse(session.ended());
            if (pose != null && take == session.take()) {
                assertTrue(last.position().distance(pose.position()) > 1e-5, "Frozen " + pace + " move at step " + step);
            }
            take = session.take();
            last = pose;
        }
        assertTrue(take >= 5, "Too few cuts at step " + step);
    }

    @Test void capturesAndSuspendedClientsDoNotAccumulatePlanningDebt() {
        var world = new Landscape();
        var session = session(world, CinematicConfig.Pace.RELAXED);
        session.tick(0);
        assertEquals(2, world.probes);
        session.beginCapture(0);
        session.tick(5_000_000_000L);
        session.endCapture(10_000_000_000L);
        assertEquals(2, world.probes);
        session.tick(10_050_000_000L);
        assertEquals(4, world.probes);
        session.tick(20_000_000_000L);
        assertEquals(6, world.probes);
    }
}
