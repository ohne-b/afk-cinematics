package dev.ohneb.afkcinematics.core.travel;

import dev.ohneb.afkcinematics.core.Geometry;
import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Projection;
import dev.ohneb.afkcinematics.core.Scene;
import dev.ohneb.afkcinematics.core.Shot;
import dev.ohneb.afkcinematics.core.Vec;
import dev.ohneb.afkcinematics.core.config.CinematicConfig;
import dev.ohneb.afkcinematics.core.director.CinematicSession;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class RearTurnTest {
    private static final Geometry OPEN = new Geometry() {
        public boolean clear(Vec from, Vec to, double margin) { return true; }
        public boolean visible(Vec from, Vec to, double margin) { return true; }
    };

    @Test void rearOnlyTurnsMakeRoomForTheWholeCorner() {
        for (int fps : new int[]{15, 30, 60, 144}) {
            for (int fov : new int[]{30, 70}) {
                for (int side : new int[]{-1, 1}) {
                    checkTurn(fps, fov, Shot.Type.BROADSIDE, side * 30, 30, 0);
                    checkTurn(fps, fov, Shot.Type.ESCORT, side * 90, 12, 1);
                    checkTurn(fps, fov, Shot.Type.LOW_ESCORT, side * 90, 12, 1);
                    checkTurn(fps, fov, Shot.Type.ESCORT, side * 180, 12, 2);
                    checkTurn(fps, fov, Shot.Type.TRAIL, side * 180, 1, 1);
                }
            }
        }
    }

    @Test void aBroadsideBankDoesNotKickBackwardOnEachNewBearing() {
        for (int fps : new int[]{10, 30, 120}) {
            for (int side : new int[]{-1, 1}) checkBank(fps, side);
        }
    }

    private void checkBank(int fps, int side) {
        var rig = new MovingGeometry(OPEN, Vec.ZERO, 0);
        rig.framing(Scene.Kind.FLIGHT, false);
        rig.viewport(30, .5, true, .6, 1.26);
        rig.course(0);
        rig.style(Shot.Type.BROADSIDE);
        Vec focus = new Vec(0, .2, 3.5);
        Pose local = Pose.lookingAt(new Vec(-20 * side, 2, 0), focus);
        Pose previous = rig.apply(local, focus, 1, false);
        assertTrue(Math.abs(previous.position().x()) > 19);
        Vec rider = Vec.ZERO, step = Vec.ZERO;
        // The player turns 90 degrees over two seconds. Bearings arrive at tick rate.
        for (int frame = 1; frame <= 6 * fps; frame++) {
            int tick = frame * 20 / fps;
            double bearing = side * Math.clamp((tick - 40) * 2.25, 0, 90);
            rig.course(bearing);
            rider = rider.add(new Vec(0, 0, 32.0 / fps).rotateY(bearing));
            assertTrue(rig.follow(rider, Math.round(frame * 1e9 / fps), false, false));
            Pose view = rig.apply(local, focus, 1, false);
            assertNotNull(view);
            assertTrue(view.position().subtract(rider).rotateY(-bearing).z() <= .050001);
            assertTrue(rig.projection().fits(view, rider, .6, 1.26, 1));
            assertTrue(Math.abs(Math.IEEEremainder(view.yaw() - previous.yaw(), 360)) * fps < 90);
            Vec next = view.position().subtract(previous.position());
            assertTrue(step.dot(next) >= 0);
            step = next;
            previous = view;
        }
        assertEquals(1, rig.cuts());
    }

    private void checkTurn(int fps, int fov, Shot.Type type, int angle, int ticks, int maxRecoveries) {
        String context = type + " turning " + angle + " degrees at " + fps + " FPS and " + fov + " FOV";
        var rig = new MovingGeometry(OPEN, Vec.ZERO, 0);
        rig.framing(Scene.Kind.RIDE, false);
        rig.course(0);
        var config = new CinematicConfig();
        config.frontTravel = false;
        config.shots = EnumSet.of(type);
        config.letterbox = true;
        config.useGameFov = false;
        config.customFov = fov;
        var entry = new Pose(new Vec(0, 0, -12), 0, 0);
        var session = new CinematicSession(Vec.ZERO, entry, 0, config, rig, new Random(3), Scene.Kind.RIDE);
        double aspect = fov == 30 ? .6 : 16.0 / 9;
        var lens = Projection.perspective(fov, aspect, true);
        session.viewport(fov, aspect, true, .9, 2.2);
        Vec rider = Vec.ZERO;
        int lastTick = -1;
        for (int frame = 0; frame <= 3 * fps; frame++) {
            int tick = frame * 20 / fps;
            long now = Math.round(frame * 1e9 / fps);
            double bearing = angle * Math.clamp((double)(tick - 20) / ticks, 0, 1);
            rig.course(bearing);
            rider = rider.add(new Vec(0, 0, 14.0 / fps).rotateY(bearing));
            assertTrue(rig.follow(rider, now, false, true));
            if (tick != lastTick) session.tick(now);
            lastTick = tick;
            if (session.showing() && rig.needsReframe(Scene.Kind.RIDE)) session.handoffSoon(now);
            Pose local = session.frame(now);
            rig.style(session.type());
            Pose view = rig.apply(local, session.focus(), session.take(), false);
            assertNotNull(view, context);
            assertTrue(view.position().subtract(rider).rotateY(-bearing).z() <= .050001, context);
            assertTrue(lens.fits(view, rider, .9, 2.2, 1), context);
        }
        // A reversal also gets a prepared successor. Count only emergency cuts.
        if (Math.abs(angle) == 180) assertEquals(2, session.take(), context);
        assertTrue(rig.cuts() - session.take() <= maxRecoveries, context + " made " + rig.cuts() + " cuts");
    }

    @Test void flightSteersAroundTheRiderWhenTheClearSideChanges() {
        for (int side : new int[]{-1, 1}) {
            var rig = new MovingGeometry(OPEN, Vec.ZERO, 0);
            rig.framing(Scene.Kind.FLIGHT, false);
            rig.course(0);
            var left = new Pose(new Vec(-14 * side, 3, -.25), 0, 0);
            var right = new Pose(new Vec(14 * side, 3, -.25), 0, 0);
            Pose previous = rig.apply(left, Vec.ZERO, 1, false);
            for (int frame = 1; frame <= 60; frame++) {
                double time = frame / 15.0;
                var rider = new Vec(0, 0, 35 * time);
                assertTrue(rig.follow(rider, Math.round(time * 1e9), false, false));
                Pose next = rig.apply(frame <= 15 ? left : right, Vec.ZERO, 1, false);
                assertNotNull(next);
                assertTrue(next.position().z() <= rider.z());
                assertTrue(Math.abs(Math.IEEEremainder(next.yaw() - previous.yaw(), 360)) < 20,
                    "Camera swung over the rider at frame " + frame);
                previous = next;
            }
            assertTrue(side * previous.position().x() > 5, "Camera never reached the new side");
            assertEquals(1, rig.cuts());
        }
    }

    @Test void recoveryCutsUseTheRoomBehindTheRiderBeforeCroppingTheView() {
        // A closing wall takes out the current side. An angled wall also blocks directly behind.
        for (double slope : new double[]{0, .35, 1, 3, 10}) {
            checkRecovery(slope, 1);
            checkRecovery(slope, -1);
        }
    }

    private void checkRecovery(double slope, int side) {
        var wall = new Geometry() {
            boolean closed;
            private double distance(Vec point) {
                return (side * point.x() + point.z() * slope) / Math.hypot(1, slope) + 1.5;
            }
            public boolean clear(Vec a, Vec b, double margin) { return visible(a, b, margin + .25); }
            public boolean visible(Vec a, Vec b, double margin) {
                return !closed || Math.min(distance(a), distance(b)) > margin;
            }
        };
        var rig = new MovingGeometry(wall, Vec.ZERO, 0);
        rig.framing(Scene.Kind.FLIGHT, false);
        rig.course(0);
        rig.viewport(30, .6, true, .6, 1.3);
        var lens = Projection.perspective(30, .6, true);
        var local = new Pose(new Vec(-12 * side, 3, -4), 0, 0);
        Pose initial = rig.apply(local, Vec.ZERO, 1, false);
        wall.closed = true;
        assertFalse(wall.clear(initial.position(), initial.position()));
        for (int frame = 1; frame <= 30; frame++) {
            assertTrue(rig.follow(Vec.ZERO, Math.round(frame * 1e9 / 15), false, false));
            Pose next = rig.apply(local, Vec.ZERO, 1, false);
            assertNotNull(next);
            assertTrue(wall.clear(next.position(), next.position()));
            assertTrue(wall.visible(next.position(), Vec.ZERO));
            assertTrue(next.position().z() <= 0);
            assertTrue(lens.fits(next, Vec.ZERO, .6, 1.3, 1), "Cropped recovery at slope " + slope);
        }
        assertEquals(2, rig.cuts());
    }

    @Test void blockedRearDestinationKeepsTheClearSideAlternative() {
        enum Obstacle { SOLID, SIGHTLINE, LOWER_BODY }
        for (Obstacle obstacle : Obstacle.values()) {
            var wall = new Geometry() {
                public boolean clear(Vec a, Vec b, double margin) {
                    return obstacle != Obstacle.SOLID || Math.max(a.x(), b.x()) + margin < 3;
                }
                public boolean visible(Vec a, Vec b, double margin) {
                    return obstacle == Obstacle.SOLID || obstacle == Obstacle.LOWER_BODY && b.y() >= 0
                        || Math.max(a.x(), b.x()) + margin < 3;
                }
            };
            var rig = new MovingGeometry(wall, Vec.ZERO, 0);
            rig.framing(Scene.Kind.RIDE, false);
            rig.course(0);
            var local = new Pose(new Vec(-10, 1.5, -2.5), 0, 0);
            Pose previous = rig.apply(local, Vec.ZERO, 1, false);
            rig.course(30);
            for (int frame = 1; frame <= 60; frame++) {
                int cuts = rig.cuts();
                assertTrue(rig.follow(Vec.ZERO, frame * 16_666_667L, false, true));
                Pose next = rig.apply(local, Vec.ZERO, 1, false);
                assertNotNull(next);
                assertTrue(next.position().rotateY(-30).z() <= .050001);
                assertTrue(wall.visible(next.position(), Vec.ZERO));
                assertTrue(wall.visible(next.position(), new Vec(0, -.65, 0)));
                assertTrue(wall.clear(next.position(), next.position()));
                if (cuts == rig.cuts()) assertTrue(wall.clear(previous.position(), next.position()));
                previous = next;
            }
            assertEquals(2, rig.cuts());
        }
    }
}
