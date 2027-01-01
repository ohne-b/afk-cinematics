package dev.ohneb.afkcinematics.core.travel;

import dev.ohneb.afkcinematics.core.Geometry;
import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Scene;
import dev.ohneb.afkcinematics.core.Shot;
import dev.ohneb.afkcinematics.core.Vec;
import dev.ohneb.afkcinematics.core.config.CinematicConfig;
import dev.ohneb.afkcinematics.core.director.CinematicSession;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.Random;

import static dev.ohneb.afkcinematics.core.Vec.ZERO;
import static org.junit.jupiter.api.Assertions.*;

class TravelRecoveryTest {
    @Test void optionalSightlinePaddingDoesNotRejectARiderBesideABlockCorner() {
        Geometry corner = new Geometry() {
            private boolean line(Vec a, Vec b, double margin) {
                int steps = Math.max(1, (int)Math.ceil(a.distance(b) * 100));
                for (int i = 0; i <= steps; i++) {
                    Vec p = a.lerp(b, (double)i / steps);
                    if (p.x() >= 1 - margin && p.x() <= 2 + margin && p.y() >= 1 - margin && p.y() <= 2 + margin
                        && p.z() >= 1 - margin && p.z() <= 2 + margin) return false;
                }
                return true;
            }
            public boolean clear(Vec a, Vec b, double margin) { return line(a, b, .25 + margin); }
            public boolean visible(Vec a, Vec b, double margin) { return line(a, b, margin); }
        };
        Vec rider = new Vec(.75, 1.5, .75), camera = new Vec(.5, 1.5, -2);
        assertTrue(corner.clear(camera, camera));
        assertTrue(corner.visible(camera, rider));
        assertFalse(corner.visible(camera, rider, .3));
        var moving = new MovingGeometry(corner, rider, 0);
        moving.course(0);
        Pose view = moving.apply(Pose.lookingAt(camera.subtract(rider), ZERO), ZERO, 1, false);
        assertNotNull(view, "Optional clearance around the rider must not end an otherwise clear travel view");
        assertTrue(corner.clear(view.position(), view.position()));
        assertTrue(corner.visible(view.position(), rider));
    }

    @Test void travellingCameraRoundsNarrowCornersWithoutEndingOrCrossingWalls() {
        Geometry corridor = new Geometry() {
            private boolean inside(Vec p, double margin) {
                return Math.abs(p.x()) + margin < .5 && p.z() + margin < .5
                    || Math.abs(p.z()) + margin < .5 && p.x() - margin > -.5;
            }
            private boolean line(Vec a, Vec b, double margin) {
                int steps = Math.max(1, (int)Math.ceil(a.distance(b) * 100));
                for (int i = 0; i <= steps; i++) if (!inside(a.lerp(b, (double)i / steps), margin)) return false;
                return true;
            }
            public boolean clear(Vec a, Vec b, double margin) { return line(a, b, .25 + margin); }
            public boolean visible(Vec a, Vec b, double margin) { return line(a, b, margin); }
        };
        var moving = new MovingGeometry(corridor, new Vec(0, 0, -7), 0);
        moving.course(0);
        Pose local = new Pose(new Vec(0, 0, -5), 0, 0);
        Pose previous = null;
        int previousCuts = 0;
        boolean close = false;
        for (int frame = 0; frame < 110; frame++) {
            Vec rider = frame < 35 ? new Vec(0, 0, -7 + frame * .2) : new Vec((frame - 35) * .2, 0, 0);
            if (frame >= 35) moving.course(-90);
            assertTrue(moving.follow(rider, frame * 50_000_000L, false, false));
            Pose next = moving.apply(local, ZERO, 1, false);
            assertNotNull(next, "Corner ended the view at frame " + frame);
            assertTrue(corridor.clear(next.position(), next.position()));
            assertTrue(corridor.visible(next.position(), rider));
            if (previous != null && !corridor.clear(previous.position(), next.position())) {
                assertEquals(previousCuts + 1, moving.cuts(), "Disconnected move was not marked as a cut");
            }
            close |= next.position().distance(rider) < 2;
            previous = next;
            previousCuts = moving.cuts();
        }
        assertTrue(close, "The wide trail never shortened for the corner");
        assertTrue(moving.cuts() >= 1);
    }

    @Test void obstructionRecoveryCutsToAClearDestinationAndThenWidens() {
        boolean[] wall = {false};
        Geometry world = new Geometry() {
            public boolean clear(Vec a, Vec b, double margin) {
                return !wall[0] || Math.max(a.z(), b.z()) + .25 + margin < -4
                    || Math.min(a.z(), b.z()) - .25 - margin > -4;
            }
            public boolean visible(Vec a, Vec b, double margin) {
                return !wall[0] || Math.max(a.z(), b.z()) + margin < -4
                    || Math.min(a.z(), b.z()) - margin > -4;
            }
        };
        var moving = new MovingGeometry(world, ZERO, 0);
        moving.course(0);
        Pose local = new Pose(new Vec(0, 1, -10), 0, 0);
        Pose original = moving.apply(local, ZERO, 1, false);
        wall[0] = true;
        moving.follow(ZERO, 50_000_000, false, false);
        Pose close = moving.apply(local, ZERO, 1, false);
        assertNotNull(close);
        assertTrue(close.position().z() > -4);
        assertTrue(world.clear(close.position(), close.position()));
        assertTrue(world.visible(close.position(), ZERO));
        assertEquals(2, moving.cuts());
        assertTrue(close.position().distance(moving.apply(local, ZERO, 1, false).position()) < .01);
        wall[0] = false;
        Pose previous = close;
        for (int frame = 2; frame < 100; frame++) {
            moving.follow(ZERO, frame * 50_000_000L, false, false);
            Pose next = moving.apply(local, ZERO, 1, false);
            assertNotNull(next);
            assertTrue(next.position().distance(previous.position()) <= .101, "Widening snapped back to the original distance");
            previous = next;
        }
        assertEquals(2, moving.cuts());
        assertEquals(original.position().x(), previous.position().x(), 1e-6);
        assertEquals(original.position().z(), previous.position().z(), 1e-6);
        assertFalse(moving.follow(new Vec(40, 0, 0), 5_000_000_000L, false, false), "Recovery excused a teleport");
    }

    @Test void travelSessionKeepsFilmingWhenOnlyItsPlannedWideViewsAreBlocked() {
        double[] width = {30};
        Geometry world = new Geometry() {
            private boolean sameSide(Vec a, Vec b, double margin) {
                return Math.max(a.x(), b.x()) + margin < -width[0]
                    || Math.min(a.x(), b.x()) - margin > width[0]
                    || Math.abs(a.x()) + margin < width[0] && Math.abs(b.x()) + margin < width[0];
            }
            public boolean clear(Vec a, Vec b, double margin) {
                return sameSide(a, b, .25 + margin);
            }
            public boolean visible(Vec a, Vec b, double margin) {
                return sameSide(a, b, margin);
            }
        };
        var moving = new MovingGeometry(world, ZERO, 0);
        moving.course(0);
        var config = new CinematicConfig();
        config.shots = EnumSet.of(Shot.Type.ESCORT);
        var session = new CinematicSession(ZERO, new Pose(new Vec(0, .4, 0), 0, 0), 0,
            config, moving, new Random(3), Scene.Kind.MINECART);
        for (int frame = 0; frame < 300; frame++) {
            long now = frame * 50_000_000L;
            moving.follow(ZERO, now, false, false);
            if (frame == 60) { width[0] = 1.5; session.nextShot(); }
            session.tick(now);
            Pose local = session.frame(now);
            assertNotNull(local, "Session rejected the unadjusted travel pose at " + frame);
            assertNotNull(moving.apply(local, session.focus(), session.take(), false), "Applied travel view failed at " + frame);
            assertFalse(session.ended());
        }
    }

    @Test void movingViewsSweepFromTheLastWorldPositionEvenUnderCover() {
        Geometry wall = new Geometry() {
            public boolean clear(Vec a, Vec b, double margin) { return Math.min(a.x(), b.x()) >= 0 || Math.max(a.x(), b.x()) < 0; }
            public boolean visible(Vec a, Vec b, double margin) { return true; }
        };
        var moving = new MovingGeometry(wall, ZERO, 0);
        Pose left = new Pose(new Vec(-1, 2, -3), 0, 0);
        assertNotNull(moving.apply(left, ZERO, 1, false));
        assertTrue(moving.follow(new Vec(3, 0, 0), 100_000_000, false, false));
        assertNull(moving.apply(left, ZERO, 1, false), "A black frame cannot excuse travel through a wall");
        assertNotNull(moving.apply(left, ZERO, 2, false), "An explicit covered cut may change sides");
        assertFalse(moving.follow(new Vec(50, 0, 0), 200_000_000, false, false), "Covered cuts cannot excuse a teleport");
    }
}
