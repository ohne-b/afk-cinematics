package dev.ohneb.afkcinematics.core.director;

import dev.ohneb.afkcinematics.core.CameraPath;
import dev.ohneb.afkcinematics.core.Geometry;
import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Scene;
import dev.ohneb.afkcinematics.core.Shot;
import dev.ohneb.afkcinematics.core.Vec;
import dev.ohneb.afkcinematics.core.config.CinematicConfig;
import org.junit.jupiter.api.Test;
import java.util.EnumSet;
import java.util.ArrayList;
import java.util.Random;
import static org.junit.jupiter.api.Assertions.*;

class SceneryTest {
    private static final Vec PLAYER = new Vec(0, 1, 0);
    private static final Pose ENTRY = new Pose(new Vec(0, 1.6, 0), 0, 0);
    private static final Scene SURFACE = new Scene(new Vec(8, 20, 0), new Vec(8, 22, -8), Scene.Kind.LANDSCAPE, 3);

    @Test void crampedPlayerFallsBackToSceneryWithoutTravellingThroughWalls() {
        var session = session(CinematicConfig.Subject.MIXED, cavern(new boolean[]{false}));
        Pose previous = ENTRY;
        int take = 0;
        int cuts = 0;
        for (int tick = 0; tick < 200; tick++) {
            long now = tick * 50_000_000L;
            session.tick(now);
            Pose pose = session.frame(now);
            assertFalse(session.ended());
            if (pose == null) continue;
            if (pose.position().distance(previous.position()) > 2) {
                assertEquals(take + 1, session.take());
                cuts++;
            }
            assertTrue(pose.position().distance(ENTRY.position()) < 0.01 || pose.position().y() > 10,
                "Camera crossed the cave ceiling instead of cutting");
            assertTrue(Scene.inRange(pose.position(), PLAYER));
            previous = pose;
            take = session.take();
        }
        assertEquals(1, cuts);
        assertTrue(session.scenery());
    }

    @Test void destinationIsRevalidatedBeforeItIsApplied() {
        boolean[] obstructed = {false};
        var session = session(CinematicConfig.Subject.SCENERY, cavern(obstructed));
        for (int tick = 0; tick < 45; tick++) session.tick(tick * 50_000_000L);
        assertFalse(session.showing());
        obstructed[0] = true;
        assertNull(session.frame(2_250_000_000L));
        assertTrue(session.ended());
        assertEquals(0, session.take());
        assertEquals(ENTRY, session.current());
    }

    @Test void elevatedStillAndPanoramaViewsKeepTheirPosition() {
        var elevated = new Scene(PLAYER, new Vec(8, 14.15, 0), Scene.Kind.LANDSCAPE, 1);
        Geometry open = new Geometry() {
            public boolean clear(Vec a, Vec b, double margin) { return true; }
            public boolean visible(Vec a, Vec b, double margin) { return true; }
        };
        Geometry ledge = new Geometry() {
            public boolean clear(Vec a, Vec b, double margin) { return a.y() >= 14 && b.y() >= 14; }
            public boolean visible(Vec a, Vec b, double margin) { return true; }
        };
        for (Shot.Type type : new Shot.Type[]{Shot.Type.STILL, Shot.Type.PAN}) {
            var config = new CinematicConfig();
            config.shots = EnumSet.of(type);
            Shot shot = new ShotSearch(elevated, 0, config, null, new Random(3)).next(open);
            assertNotNull(shot);
            assertEquals(CameraPath.line(shot.start(), shot.start()), shot.path(), type + " changed position at an elevated viewpoint");
            assertEquals(shot.start(), shot.end(), type + " drifted downward");
            assertNull(new ShotSearch(elevated, 0, config, null, new Random(3)).next(ledge),
                "Clamping must not place the camera inside a ledge");
        }
    }

    @Test void subjectModesDoNotSilentlyChooseTheOtherSubject() {
        Geometry playerOnly = new Geometry() {
            public boolean clear(Vec a, Vec b, double margin) { return true; }
            public boolean visible(Vec a, Vec b, double margin) { return true; }
            public Scene scenery(Vec anchor, Pose original, double bearing, int probe) {
                fail("Player mode queried scenery"); return null;
            }
        };
        var player = session(CinematicConfig.Subject.PLAYER, playerOnly);
        player.tick(0);
        assertNotNull(player.frame(0));
        assertFalse(player.scenery());
        var scenery = session(CinematicConfig.Subject.SCENERY, new Geometry() {
            public boolean clear(Vec a, Vec b, double margin) { return true; }
            public boolean visible(Vec a, Vec b, double margin) { return true; }
        });
        for (int tick = 0; tick < Scene.PROBES / 2 + 4; tick++) scenery.tick(tick * 50_000_000L);
        assertTrue(scenery.ended());
        assertFalse(scenery.showing());
    }

    @Test void mixedModeIncludesBothSubjectsAndStaysWithinThePlayerRange() {
        Geometry open = new Geometry() {
            public boolean clear(Vec a, Vec b, double margin) { return true; }
            public boolean visible(Vec a, Vec b, double margin) { return true; }
            public Scene scenery(Vec anchor, Pose original, double bearing, int probe) { return probe == 0 ? SURFACE : null; }
        };
        var session = session(CinematicConfig.Subject.MIXED, open);
        boolean sawScenery = false, returned = false;
        for (int tick = 0; tick < 2400; tick++) {
            long now = tick * 50_000_000L;
            session.tick(now);
            Pose pose = session.frame(now);
            if (pose == null) { assertFalse(session.ended()); continue; }
            assertTrue(Scene.inRange(pose.position(), PLAYER));
            if (session.scenery()) sawScenery = true;
            else if (sawScenery) returned = true;
        }
        assertTrue(sawScenery);
        assertTrue(returned);
    }

    @Test void aCutNeedsNoGuiAcknowledgementAndAppliesOnlyOnce() {
        var session = session(CinematicConfig.Subject.SCENERY, cavern(new boolean[]{false}));
        for (int tick = 0; tick < 45; tick++) session.tick(tick * 50_000_000L);
        assertEquals(0, session.take());
        long now = 2_250_000_000L;
        Pose destination = session.frame(now);
        assertNotNull(destination);
        assertTrue(destination.position().y() > 10);
        assertEquals(1, session.take());
        for (int frame = 0; frame < 30; frame++) {
            assertEquals(destination, session.frame(now));
            assertEquals(1, session.take());
        }
        assertFalse(session.ended());
    }

    @Test void invalidDistantCandidatesHaveAFiniteSearchBudget() {
        int[] probes = {0};
        var session = session(CinematicConfig.Subject.SCENERY, new Geometry() {
            public boolean clear(Vec a, Vec b, double margin) { return true; }
            public boolean visible(Vec a, Vec b, double margin) { return true; }
            public Scene scenery(Vec anchor, Pose original, double bearing, int probe) {
                probes[0]++;
                return new Scene(new Vec(200, 200, 0), new Vec(200, 202, -8), Scene.Kind.LANDSCAPE, 100);
            }
        });
        for (int tick = 0; tick < Scene.PROBES / 2 + 4; tick++) session.tick(tick * 50_000_000L);
        assertTrue(session.ended());
        assertEquals(Scene.PROBES, probes[0]);
    }

    @Test void mixedModeRemembersTheLastSceneryAcrossPlayerShots() {
        Scene second = new Scene(new Vec(-8, 20, 0), new Vec(-8, 22, -8), Scene.Kind.LANDSCAPE, 2);
        Geometry open = new Geometry() {
            public boolean clear(Vec a, Vec b, double margin) { return true; }
            public boolean visible(Vec a, Vec b, double margin) { return true; }
            public Scene scenery(Vec anchor, Pose original, double bearing, int probe) {
                return probe == 0 ? SURFACE : probe == 1 ? second : null;
            }
        };
        var session = session(CinematicConfig.Subject.MIXED, open);
        var views = new ArrayList<Double>();
        for (int tick = 0; tick < 2400; tick++) {
            long now = tick * 50_000_000L;
            session.tick(now);
            Pose pose = session.frame(now);
            if (pose == null) { assertFalse(session.ended()); continue; }
            if (session.scenery() && (views.isEmpty()
                || Math.abs(views.getLast() - pose.position().x()) > 3)) views.add(pose.position().x());
        }
        assertTrue(views.size() >= 2);
        assertTrue(views.get(0) > 0 && views.get(1) < 0, "Player shots erased scenery variety");
    }

    @Test void mixedModeBalancesActualTakesAndKeepsUnavailableSubjectFallbacks() {
        var config = new CinematicConfig();
        config.shots = EnumSet.of(Shot.Type.STILL);
        Geometry open = new Geometry() {
            public boolean clear(Vec a, Vec b, double margin) { return true; }
            public boolean visible(Vec a, Vec b, double margin) { return true; }
            public Scene scenery(Vec anchor, Pose original, double bearing, int probe) { return probe == 0 ? SURFACE : null; }
        };
        var history = new ShotHistory();
        var random = new Random(4);
        int players = 0;
        for (int i = 0; i < 12; i++) {
            var next = find(new ShotPlanner(PLAYER, ENTRY, 0, config, history, random), open);
            if (!next.scene().scenery()) players++;
            history.add(next.scene(), next.shot());
        }
        assertTrue(players >= 2 && players <= 4, "Mixed ignored its 25% player preference");
        config.playerShare = 100;
        Geometry sceneryOnly = new Geometry() {
            public boolean clear(Vec a, Vec b, double margin) { return true; }
            public boolean visible(Vec a, Vec b, double margin) { return true; }
            public boolean valid(Shot shot, Vec entry, Vec... subjects) { return shot.focusStart().equals(SURFACE.focus()); }
            public Scene scenery(Vec anchor, Pose original, double bearing, int probe) { return probe == 0 ? SURFACE : null; }
        };
        assertTrue(find(new ShotPlanner(PLAYER, ENTRY, 0, config, new ShotHistory(), random), sceneryOnly).scene().scenery());
    }

    private ShotPlanner.Plan find(ShotPlanner planner, Geometry geometry) {
        for (int step = 0; step < 100 && !planner.exhausted(); step++) {
            var plan = planner.next(geometry);
            if (plan != null) return plan;
        }
        throw new AssertionError("No take found in open terrain");
    }

    private CinematicSession session(CinematicConfig.Subject subject, Geometry geometry) {
        var config = new CinematicConfig();
        config.subject = subject;
        config.pace = CinematicConfig.Pace.SHORT;
        config.shots = EnumSet.of(Shot.Type.ARC, Shot.Type.PAN, Shot.Type.STILL);
        return new CinematicSession(PLAYER, ENTRY, 0, config, geometry, new Random(4));
    }

    private Geometry cavern(boolean[] obstructed) {
        return new Geometry() {
            public boolean clear(Vec a, Vec b, double margin) {
                return a.distance(ENTRY.position()) < 0.01 && b.distance(ENTRY.position()) < 0.01
                    || !obstructed[0] && a.y() > 10 && b.y() > 10;
            }
            public boolean visible(Vec a, Vec b, double margin) { return a.y() > 10; }
            public Scene scenery(Vec anchor, Pose original, double bearing, int probe) { return probe == 0 ? SURFACE : null; }
        };
    }
}
