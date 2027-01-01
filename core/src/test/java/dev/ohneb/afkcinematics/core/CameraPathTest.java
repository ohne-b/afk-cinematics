package dev.ohneb.afkcinematics.core;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class CameraPathTest {
    private static final CameraPath WEAVE = new CameraPath(
        new Vec(-6, 1, -8), new Vec(-4, 6, -8), new Vec(4, -4, -8), new Vec(6, 1, -8));

    @Test void theMidpointOfAnSCurveCanHideBothExcursions() {
        assertEquals(WEAVE.start().lerp(WEAVE.end(), .5), WEAVE.at(.5));
        assertTrue(WEAVE.chordMargin() >= WEAVE.at(.2).y() - 1);
        for (double t : new double[]{.207, .797}) {
            Vec obstacle = WEAVE.at(t);
            Geometry world = new Geometry() {
                public boolean clear(Vec from, Vec to, double margin) {
                    Vec line = to.subtract(from);
                    double along = obstacle.subtract(from).dot(line) / line.dot(line);
                    Vec nearest = from.lerp(to, Math.clamp(along, 0, 1));
                    return nearest.distance(obstacle) > margin + .00001;
                }
                public boolean visible(Vec from, Vec to, double margin) { return true; }
            };
            var shot = new Shot(Shot.Type.DRIFT, WEAVE, Vec.ZERO, Vec.ZERO, 30);
            assertTrue(world.clear(shot.start(), shot.end()));
            assertFalse(world.valid(shot, shot.start()));
        }
    }

    @Test void subdivisionPreservesTimedMotionAndTheMovingSightline() {
        Vec target = new Vec(6, 2, 0);
        Shot full = new Shot(Shot.Type.REVEAL, WEAVE, Vec.ZERO, target, 40);
        for (double cut : new double[]{.3, 5, 23, 39.5, 40}) {
            Shot opening = full.cutAfter(cut);
            for (int step = 0; step <= 100; step++) {
                double time = cut * step / 100;
                assertEquals(0, full.sample(time).position().distance(opening.sample(time).position()), 1e-10);
                assertEquals(0, full.focus(time).distance(opening.focus(time)), 1e-10);
            }
        }
        assertEquals(WEAVE.start(), full.sample(-1).position());
        assertEquals(WEAVE.end(), full.sample(41).position());
    }

    @Test void bothControlsMustRespectThePlayerCenteredLimit() {
        Vec remote = new Vec(33, 0, 0);
        assertFalse(new CameraPath(Vec.ZERO, Vec.ZERO, remote, Vec.ZERO).inRange(Vec.ZERO));
        assertFalse(new CameraPath(Vec.ZERO, remote, Vec.ZERO, Vec.ZERO).inRange(Vec.ZERO));
        assertTrue(WEAVE.inRange(Vec.ZERO));
    }

    @Test void chordAndVisibilityBoundsEncloseRandomCurvesNearTheWorldBorder() {
        var random = new Random(231);
        for (int i = 0; i < 100; i++) {
            var path = new CameraPath(point(random), point(random), point(random), point(random));
            var split = path.split(random.nextDouble());
            for (var section : new CameraPath[]{path, split.left(), split.right()}) {
                Vec mid = section.at(.5);
                double margin = section.chordMargin(), reach = section.reachFrom(mid);
                for (int j = 0; j <= 100; j++) {
                    double t = j / 100.0;
                    Vec view = section.at(t);
                    assertTrue(view.distance(section.start().lerp(section.end(), t)) <= margin + 1e-8);
                    assertTrue(view.distance(mid) <= reach + 1e-8);
                }
            }
        }
    }

    private static Vec point(Random random) {
        return new Vec(29_998_000 + 32 * random.nextDouble(), 128 * random.nextDouble(),
            -29_998_000 + 32 * random.nextDouble());
    }
}
