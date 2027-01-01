package dev.ohneb.afkcinematics.core.travel;

import dev.ohneb.afkcinematics.core.Geometry;
import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Projection;
import dev.ohneb.afkcinematics.core.Scene;
import dev.ohneb.afkcinematics.core.Shot;
import dev.ohneb.afkcinematics.core.Vec;
import org.junit.jupiter.api.Test;

import static dev.ohneb.afkcinematics.core.GeometryFixtures.OPEN;
import static org.junit.jupiter.api.Assertions.*;

class TrackingContinuityTest {
    private static final Pose LEAD = new Pose(new Vec(2.75, 1, 5.9), 0, 0);
    private static final Vec AIM = new Vec(0, .2, .75);

    private static MovingGeometry rig(Geometry world, Scene.Kind kind) {
        var rig = new MovingGeometry(world, Vec.ZERO, 0);
        rig.framing(kind, true);
        rig.course(0);
        return rig;
    }

    @Test void travelAcceptsNanoTimeWrapAndRejectsBackwardsSamples() {
        var rig = new MovingGeometry(OPEN, Vec.ZERO, Long.MAX_VALUE - 10_000_000);
        rig.course(0);
        assertTrue(rig.follow(Vec.ZERO, Long.MIN_VALUE + 10_000_000, false, false));
        assertNotNull(rig.apply(LEAD, AIM, 1, false));
        assertFalse(rig.follow(Vec.ZERO, Long.MIN_VALUE + 9_000_000, false, false));
    }

    @Test void repeatedJumpsStayLevelEvenWhenNoRenderedFrameLands() {
        // Each hop lasts twelve ticks, with only the final tick on the ground.
        for (int fps : new int[]{10, 12, 15, 24, 60, 144}) {
            var rig = rig(OPEN, Scene.Kind.FOLLOW);
            Pose initial = rig.apply(LEAD, AIM, 1, false);
            int tick = 0;
            for (int frame = 1; frame < 5 * fps; frame++) {
                double time = (double)frame / fps;
                while (tick < (int)(time * 20)) {
                    if (++tick % 12 == 11) rig.groundedAt(0);
                }
                double height = 1.25 * Math.sin(Math.PI * (time * 20 % 12) / 12);
                Vec player = new Vec(0, height, time * 5.6);
                assertTrue(rig.follow(player, Math.round(time * 1e9), false, tick % 12 == 11));
                Pose next = rig.apply(LEAD, AIM, 1, false);
                assertEquals(initial.position().y(), next.position().y(), 1e-8, "Unexpected bob at " + fps + " FPS");
            }
        }
    }

    @Test void touchingDownOnANewLedgeRetainsItsHeightBetweenFrames() {
        var motion = new FollowMotion(Vec.ZERO);
        motion.follow(new Vec(0, 1.2, 0), .25, true, false);
        motion.groundedAt(1);
        Vec next = motion.follow(new Vec(0, 1.8, 0), .1, true, false);
        assertTrue(next.y() > 0 && next.y() < .5);
        for (int tick = 0; tick < 40; tick++) {
            motion.groundedAt(1);
            next = motion.follow(new Vec(0, 1, 0), .05, true, true);
        }
        assertEquals(1, next.y(), .001);
    }

    @Test void longFramesPreserveConstantTravelSpeedAndStillSweepTheGap() {
        for (var kind : new Scene.Kind[]{Scene.Kind.FOLLOW, Scene.Kind.FLIGHT}) {
            class World implements Geometry {
                double maxSweep;
                public boolean clear(Vec a, Vec b, double margin) {
                    if (margin == 0) maxSweep = Math.max(maxSweep, a.distance(b));
                    return true;
                }
                public boolean visible(Vec a, Vec b, double margin) { return true; }
            }
            var world = new World();
            var rig = rig(world, kind);
            double speed = kind == Scene.Kind.FOLLOW ? 5.6 : 30;
            double gap = kind == Scene.Kind.FOLLOW ? 1 : .45;
            Pose previous = null;
            for (int frame = 0; frame < 150; frame++) {
                double time = frame / 60.0 + (frame >= 120 ? gap : 0);
                assertTrue(rig.follow(new Vec(0, 0, time * speed), Math.round(time * 1e9), false, true));
                Pose pose = rig.apply(LEAD, AIM, 1, false);
                if (frame >= 120) {
                    double step = 1.0 / 60 + (frame == 120 ? gap : 0);
                    assertEquals(speed, pose.position().distance(previous.position()) / step, .05);
                }
                previous = pose;
            }
            assertTrue(world.maxSweep >= gap * speed);
            assertEquals(1, rig.cuts());
        }
    }

    @Test void aLostRiderAfterCaptureRecoversOnOneValidatedCut() {
        var rig = rig(OPEN, Scene.Kind.FOLLOW);
        Pose first = rig.apply(LEAD, AIM, 1, false);
        Vec moved = new Vec(0, 0, 5.6);
        assertTrue(rig.follow(moved, 1_000_000_000L, true, true));
        assertEquals(first, rig.apply(LEAD, AIM, 1, true));
        assertTrue(rig.follow(moved, 1_016_000_000L, false, true));
        Pose next = rig.apply(LEAD, AIM, 1, false);
        assertEquals(2, rig.cuts());
        assertEquals(first.yaw(), next.yaw(), 1e-7);
        assertEquals(first.pitch(), next.pitch(), 1e-7);
        assertTrue(next.position().distance(first.position().add(moved)) < .01);
        assertTrue(rig.follow(moved, 1_032_000_000L, false, true));
        assertEquals(next, rig.apply(LEAD, AIM, 1, false));
        assertEquals(2, rig.cuts());
    }

    @Test void aHeldViewChecksTheRiderEvenWhenThePredictedAimFallsBehindAPillar() {
        var world = new Geometry() {
            double pillar = 66;
            public boolean clear(Vec from, Vec to, double margin) { return true; }
            public boolean visible(Vec from, Vec to, double margin) {
                if (from.x() >= -1.5 || to.x() < -1.5) return true;
                double z = from.lerp(to, (-1.5 - from.x()) / (to.x() - from.x())).z();
                return z < pillar || z > pillar + 1;
            }
        };
        var rig = rig(world, Scene.Kind.FLIGHT);
        rig.style(Shot.Type.BROADSIDE);
        Vec aim = new Vec(0, .2, 3.5);
        Pose local = Pose.lookingAt(new Vec(-20, 2, 0), aim);
        Pose view = null;
        for (int tick = 0; tick <= 40; tick++) {
            assertTrue(rig.follow(new Vec(0, 0, 1.6 * tick), tick * 50_000_000L, false, false));
            view = rig.apply(local, aim, 1, false);
            assertNotNull(view);
        }
        Vec rider = new Vec(0, 0, 64);
        assertTrue(world.visible(view.position(), rider));
        assertFalse(world.visible(view.position(), new Vec(0, .2, 66.975)));
        assertTrue(rig.follow(rider, 2_050_000_000L, true, false));
        assertEquals(view, rig.apply(local, aim, 1, true));
        world.pillar = 63;
        assertNull(rig.apply(local, aim, 1, true));
    }

    @Test void aPlantedCameraOnlyCutsAfterTheRiderLeavesTheHeldFrame() {
        for (double drift : new double[]{.25, 8}) {
            var rig = rig(OPEN, Scene.Kind.FOLLOW);
            rig.viewport(30, .6, true, .6, 1.3);
            rig.style(Shot.Type.PASS_BY);
            var view = Pose.lookingAt(new Vec(12, 2.5, -2), Vec.ZERO);
            Pose initial = rig.apply(view, Vec.ZERO, 1, false);
            var moved = new Vec(0, 0, drift);
            assertTrue(rig.follow(moved, 1_000_000_000L, true, true));
            assertEquals(initial, rig.apply(view, Vec.ZERO, 1, true));
            assertTrue(rig.follow(moved, 1_016_666_667L, false, true));
            Pose resumed = rig.apply(view, Vec.ZERO, 1, false);
            assertNotNull(resumed);
            if (drift < 1) {
                assertEquals(1, rig.cuts());
                assertEquals(initial.position(), resumed.position());
            } else {
                assertEquals(2, rig.cuts());
                assertEquals(initial.yaw(), resumed.yaw(), 1e-6);
                assertTrue(Projection.perspective(30, .6, true).fits(resumed, moved, .6, 1.3, .92));
            }
        }
    }

    @Test void captureRecoveryStillRequiresAClearDestination() {
        class World implements Geometry {
            boolean blocked;
            public boolean clear(Vec a, Vec b, double margin) { return !blocked; }
            public boolean visible(Vec a, Vec b, double margin) { return true; }
        }
        var world = new World();
        var rig = rig(world, Scene.Kind.FOLLOW);
        Pose first = rig.apply(LEAD, AIM, 1, false);
        Vec moved = new Vec(0, 0, 5);
        assertTrue(rig.follow(moved, 1_000_000_000L, true, true));
        assertEquals(first, rig.apply(LEAD, AIM, 1, true));
        world.blocked = true;
        assertTrue(rig.follow(moved, 1_016_000_000L, false, true));
        assertNull(rig.apply(LEAD, AIM, 1, false));
        assertEquals(1, rig.cuts());
    }

    @Test void aBriefHoldMidJumpKeepsTheOriginalGroundLevel() {
        var rig = rig(OPEN, Scene.Kind.FOLLOW);
        Pose first = rig.apply(LEAD, AIM, 1, false);
        var peak = new Vec(0, 1.2, 0);
        assertTrue(rig.follow(peak, 200_000_000L, true, false));
        assertEquals(first, rig.apply(LEAD, AIM, 1, true));
        assertTrue(rig.follow(peak, 300_000_000L, false, false));
        Pose resumed = rig.apply(LEAD, AIM, 1, false);
        assertEquals(0, first.position().distance(resumed.position()), 1e-8);
        assertEquals(1, rig.cuts());
    }

    @Test void dismountCutDropsThePreviousVehiclesMomentum() {
        var rig = rig(OPEN, Scene.Kind.RIDE);
        for (int frame = 0; frame <= 60; frame++) {
            double time = frame / 60.0;
            assertTrue(rig.follow(new Vec(0, 0, time * 12), Math.round(time * 1e9), false, true));
            rig.apply(LEAD, AIM, 1, false);
        }
        rig.framing(Scene.Kind.FOLLOW, true);
        Vec player = new Vec(0, -1.2, 12);
        assertTrue(rig.follow(player, 1_016_000_000L, false, true));
        Pose dismounted = rig.apply(LEAD, AIM, 2, false);
        assertTrue(rig.follow(player, 1_032_000_000L, false, true));
        Pose next = rig.apply(LEAD, AIM, 2, false);
        assertTrue(dismounted.position().distance(next.position()) < 1e-8);
        assertEquals(2, rig.cuts());
    }
}
