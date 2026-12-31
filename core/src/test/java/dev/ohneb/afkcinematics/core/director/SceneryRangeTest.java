package dev.ohneb.afkcinematics.core.director;

import dev.ohneb.afkcinematics.core.CameraPath;
import dev.ohneb.afkcinematics.core.Geometry;
import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Scene;
import dev.ohneb.afkcinematics.core.Shot;
import dev.ohneb.afkcinematics.core.Vec;
import dev.ohneb.afkcinematics.core.config.CinematicConfig;
import dev.ohneb.afkcinematics.core.scenery.SurfaceProbe;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.List;
import java.util.Random;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class SceneryRangeTest {
    private static final Vec ANCHOR = new Vec(0, 64.17, 0);
    private static final Pose ENTRY = new Pose(ANCHOR, 0, 0);
    private static final long TICK = 50_000_000L;
    private static final long START = 45 * TICK;

    private static class Cliff implements Geometry {
        Vec player = ANCHOR;
        @Override public Vec playerSubject(Vec original) { return player; }
        @Override public boolean clear(Vec from, Vec to, double margin) { return true; }
        @Override public boolean visible(Vec from, Vec to, double margin) { return true; }

        @Override public Scene scenery(Vec anchor, Pose entry, double bearing, int index) {
            if (index != 17) return null;
            var probe = SurfaceProbe.at(anchor, bearing, index);
            Vec top = new Vec(probe.center().x(), 113, probe.center().z());
            return probe.frame(new SurfaceProbe.Column(top, SurfaceProbe.Cover.GROUND), List.of());
        }

        @Override public WildlifeTarget wildlifeTarget(Scene view, Vec eye) {
            return new WildlifeTarget(view.focus(), .9, 1);
        }
    }

    private final Cliff cliff = new Cliff();

    @Test void longSleepViewsStayWithinRangeOfTheSleeperAtTheHeadOfTheBed() {
        Vec bed = new Vec(.5, 64.8, 0);
        Vec sleeper = new Vec(.5, 64.8175, .5);
        var ridge = new Geometry() {
            @Override public Vec playerSubject(Vec original) { return sleeper; }
            @Override public boolean clear(Vec from, Vec to, double margin) {
                return Math.min(from.y(), to.y()) > 64.25 + margin;
            }
            @Override public boolean visible(Vec from, Vec to, double margin) {
                return from.distance(to) + 2 * margin <= 32;
            }
            @Override public Scene scenery(Vec anchor, Pose entry, double bearing, int index) {
                if (index != 17) return null;
                var probe = SurfaceProbe.at(anchor, bearing, index);
                Vec point = new Vec(Math.floor(probe.center().x()) + .5, 69, Math.floor(probe.center().z()) + .5);
                var top = new SurfaceProbe.Column(point, SurfaceProbe.Cover.GROUND);
                var slope = new SurfaceProbe.Column(point.add(new Vec(0, -4, 2)), SurfaceProbe.Cover.GROUND);
                return probe.frame(top, List.of(top, slope));
            }
        };
        var config = new CinematicConfig();
        config.shots = EnumSet.of(Shot.Type.STILL, Shot.Type.TRAVERSE);
        config.pace = CinematicConfig.Pace.LONG;
        // The two traverses cross opposite sides of the range, one beyond each origin.
        for (int seed : new int[]{1363, 1456}) {
            var session = new CinematicSession(bed, new Pose(sleeper, 0, 0), 0, config, ridge,
                new Random(seed), Scene.Kind.SLEEP);
            boolean scenery = false;
            for (long now = 0; now <= 55_000_000_000L; now += TICK) {
                session.tick(now);
                Pose view = session.frame(now);
                assertNotNull(view, "A traverse past the limit displaced the safe view");
                assertTrue(Scene.inRange(view.position(), sleeper));
                assertTrue(Scene.inRange(view.position(), bed));
                scenery |= session.scenery();
            }
            assertTrue(scenery);
        }
    }

    private CinematicSession prepare() {
        var config = new CinematicConfig();
        config.subject = CinematicConfig.Subject.SCENERY;
        config.shots = EnumSet.of(Shot.Type.DRIFT);
        config.wildlife = false;
        var session = new CinematicSession(ANCHOR, ENTRY, 0, config, cliff, new Random(2));
        for (long now = 0; now < START; now += TICK) session.tick(now);
        assertFalse(session.ended());
        assertEquals(0, session.take());
        return session;
    }

    @Test void descendingBeforeHandoffRejectsThePreparedAerial() {
        var session = prepare();
        cliff.player = ANCHOR.add(new Vec(0, -.7, 0));
        assertNull(session.frame(START));
        assertTrue(session.ended());
        assertEquals(0, session.take());
        assertEquals(ENTRY, session.current());
    }

    @Test void theVerticalLimitFollowsThePlayerDuringAerialMovesAndHolds() {
        for (boolean hold : new boolean[]{false, true}) {
            cliff.player = ANCHOR;
            var session = prepare();
            Pose previous = session.frame(START);
            assertEquals(127.5, previous.position().y(), 1e-8);
            if (hold) session.beginCapture(START);
            for (int tick = 1; tick <= 13; tick++) {
                cliff.player = ANCHOR.add(new Vec(0, -.05 * tick, 0));
                Pose next = session.frame(START + tick * TICK);
                assertTrue(Scene.inRange(next.position(), cliff.player));
                if (hold) assertEquals(previous, next);
                previous = next;
            }
            cliff.player = ANCHOR.add(new Vec(0, -.05 * 14, 0));
            assertFalse(Scene.inRange(previous.position(), cliff.player));
            assertNull(session.frame(START + 14 * TICK));
            assertTrue(session.ended());
            assertEquals(previous, session.current());
        }
    }

    @Test void handoffChecksTheEntireCurveAgainstTheLiveHorizontalLimit() {
        Vec start = ANCHOR.add(new Vec(30, 0, 0));
        Vec outer = ANCHOR.add(new Vec(32, 0, 0));
        Vec focus = ANCHOR.add(new Vec(16, 0, 0));
        var shot = new Shot(Shot.Type.DRIFT, new CameraPath(start, outer, outer, start), focus, focus, 10);
        var validation = new ShotValidation(cliff, ANCHOR, 0);
        var fox = new Scene.Animal(1, new UUID(0, 1), "minecraft:fox");
        for (var scene : List.of(new Scene(focus, start, Scene.Kind.WATER, 1),
            new Scene(focus, start, Scene.Kind.WILDLIFE, 1, fox))) {
            cliff.player = ANCHOR;
            assertNotNull(validation.destination(shot, scene, null, null));
            assertTrue(validation.clearFrame(scene, shot.type(), outer, outer, focus));
            cliff.player = ANCHOR.add(new Vec(-1, 0, 0));
            assertTrue(Scene.inRange(start, cliff.player));
            assertFalse(Scene.inRange(shot.sample(5).position(), cliff.player));
            assertNull(validation.destination(shot, scene, null, null));
            assertFalse(validation.clearFrame(scene, shot.type(), outer, outer, focus));
        }
    }
}
