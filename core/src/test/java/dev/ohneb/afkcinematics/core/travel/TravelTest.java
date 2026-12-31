package dev.ohneb.afkcinematics.core.travel;

import dev.ohneb.afkcinematics.core.Geometry;
import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Scene;
import dev.ohneb.afkcinematics.core.Vec;
import dev.ohneb.afkcinematics.core.config.CinematicConfig;
import dev.ohneb.afkcinematics.core.director.CinematicSession;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static dev.ohneb.afkcinematics.core.Vec.ZERO;
import static org.junit.jupiter.api.Assertions.*;

class TravelTest {
    private static final Geometry OPEN = new Geometry() {
        public boolean clear(Vec a, Vec b, double margin) { return true; }
        public boolean visible(Vec a, Vec b, double margin) { return true; }
    };

    @Test void walkingJumpsStayInsideTheFrameWhileLandingsAndFallsAreFollowed() {
        var moving = new MovingGeometry(OPEN, ZERO, 0);
        moving.framing(Scene.Kind.FOLLOW, true);
        moving.course(0);
        Pose local = new Pose(new Vec(2, 1, -6), 0, 0);
        Pose initial = moving.apply(local, new Vec(0, 0, 1), 1, false);
        for (int frame = 1; frame <= 240; frame++) {
            double phase = (frame % 40) / 40.0;
            double jump = phase < .9 ? 1.25 * Math.sin(phase / .9 * Math.PI) : 0;
            assertTrue(moving.follow(new Vec(0, jump, frame / 15.0), frame * 16_666_667L, false, jump == 0));
            Pose next = moving.apply(local, new Vec(0, 0, 1), 1, false);
            assertNotNull(next);
            assertEquals(initial.position().y(), next.position().y(), .01, "Short jumps must not lift the whole camera rig");
            assertEquals(initial.pitch(), next.pitch(), .01, "Camera and aim must share the filtered height");
        }
        Pose previous = moving.apply(local, new Vec(0, 0, 1), 1, false);
        for (int frame = 241; frame <= 420; frame++) {
            double ground = Math.min(3, (frame - 241) / 30);
            moving.follow(new Vec(0, ground, frame / 15.0), frame * 16_666_667L, false, true);
            Pose next = moving.apply(local, new Vec(0, 0, 1), 1, false);
            assertNotNull(next);
            assertTrue(Math.abs(next.position().y() - previous.position().y()) < .13, "A new landing must ease into the next height");
            previous = next;
        }
        assertEquals(initial.position().y() + 3, previous.position().y(), .01);
        for (int frame = 421; frame <= 600; frame++) {
            moving.follow(new Vec(0, -5, frame / 15.0), frame * 16_666_667L, false, false);
            previous = moving.apply(local, new Vec(0, 0, 1), 1, false);
            assertNotNull(previous);
        }
        assertEquals(initial.position().y() - 5, previous.position().y(), .01, "A sustained fall must not leave the camera at the old height");
    }

    @Test void trackingTheSameJourneyDoesNotDependOnFrameRate() {
        Vec reference = null;
        for (int fps : new int[]{24, 30, 60, 144}) {
            var motion = new FollowMotion(ZERO);
            Vec end = ZERO;
            for (int frame = 1; frame <= fps * 3; frame++) {
                double seconds = (double)frame / fps;
                end = motion.follow(new Vec(seconds * 2, seconds, seconds * 4), 1.0 / fps, true, true);
            }
            if (reference == null) reference = end;
            else assertTrue(end.distance(reference) < 1e-9, "The same movement drifted at " + fps + " FPS");
        }
    }

    @Test void repeatedJumpSpeedChangesDoNotPunchTheCameraForward() {
        for (int fps : new int[]{30, 60, 144}) {
            var steady = new FollowMotion(ZERO);
            var jumping = new FollowMotion(ZERO);
            double maximum = 0;
            for (int frame = 1; frame <= fps * 8; frame++) {
                double t = (double)frame / fps, phase = t % .65 / .65;
                Vec reference = steady.follow(new Vec(0, 0, t * 4), 1.0 / fps, true, true);
                Vec actual = jumping.follow(new Vec(0, phase < .9 ? Math.sin(phase / .9 * Math.PI) * 1.25 : 0,
                    t * 4 + .08 * Math.sin(t / .65 * Math.PI * 2)), 1.0 / fps, true, phase >= .9);
                if (t > 2) maximum = Math.max(maximum, Math.abs(actual.z() - reference.z()));
            }
            assertTrue(maximum < .045, "Jump speed pulses reached the camera at " + fps + " FPS: " + maximum);
        }
    }

    @Test void fastFallsKeepThePlayerInFrameInsteadOfHoldingTheAimAboveThem() {
        for (int fps : new int[]{15, 60, 144}) {
            var moving = new MovingGeometry(OPEN, ZERO, 0);
            moving.framing(Scene.Kind.FOLLOW, false);
            moving.course(0);
            var local = new Pose(new Vec(0, 2.275, -6.5), 0, 0);
            for (int frame = 0; frame < fps * 8; frame++) {
                double t = (double)frame / fps;
                // Falling accelerates into sustained terminal-speed travel, rather than teleporting.
                double fall = t < 2 ? 19.5 * t * t : 78 + (t - 2) * 78;
                Vec rider = new Vec(0, -fall, t * 4);
                assertTrue(moving.follow(rider, Math.round(t * 1e9), false, frame == 0));
                Pose view = moving.apply(local, new Vec(0, .2, 1.25), 1, false);
                assertNotNull(view);
                double subjectPitch = Pose.lookingAt(view.position(), rider).pitch();
                assertTrue(Math.abs(subjectPitch - view.pitch()) < 25,
                    "Falling player left the central frame at " + fps + " FPS, t=" + t);
            }
        }
    }

    @Test void oneManualSessionCanChangeActivityWithoutLosingItsCaptureOwner() {
        var config = new CinematicConfig();
        var moving = new MovingGeometry(OPEN, ZERO, 0);
        moving.course(0);
        var session = new CinematicSession(ZERO, new Pose(new Vec(0, 1, -4), 0, 0), 0, config, moving, new Random(9), Scene.Kind.FOLLOW);
        long now = 0;
        for (Scene.Kind kind : new Scene.Kind[]{Scene.Kind.FOLLOW, Scene.Kind.RIDE, Scene.Kind.SWIM, Scene.Kind.FLIGHT, Scene.Kind.FISHING, Scene.Kind.FOLLOW}) {
            for (int i = 0; i < 200 && !session.settled(); i++) {
                now += 50_000_000L;
                session.tick(now); session.frame(now);
            }
            assertTrue(session.settled());
            int take = session.take();
            session.beginCapture(now);
            session.activity(kind, kind == Scene.Kind.FISHING ? new Vec(0, 0, 8) : null);
            assertTrue(session.capturing());
            assertEquals(take, session.take());
            session.endCapture(now + 50_000_000L);
            now += 50_000_000L;
            session.activity(kind, kind == Scene.Kind.FISHING ? new Vec(0, 0, 8) : null);
            for (int i = 0; i < 200 && session.take() == take; i++) {
                now += 50_000_000L;
                session.tick(now); session.frame(now);
                assertFalse(session.ended());
            }
            assertTrue(session.take() > take, "Activity framing never changed to " + kind);
        }
    }

    @Test void screenshotsHoldTheWorldPoseAndResumeSmoothly() {
        var moving = new MovingGeometry(OPEN, ZERO, 0);
        Pose local = new Pose(new Vec(3, 2, -7), 0, 0);
        Pose before = moving.apply(local, ZERO, 1, false);
        assertTrue(moving.follow(new Vec(4, 0, 0), 100_000_000, true, false));
        assertEquals(before, moving.apply(local, ZERO, 1, true));
        assertTrue(moving.follow(new Vec(4, 0, 0), 110_000_000, false, false));
        Pose resumed = moving.apply(local, ZERO, 1, false);
        assertTrue(resumed.position().distance(before.position()) < 0.5);
        assertTrue(resumed.position().distance(before.position()) > 0);
    }

    @Test void courseChangesEaseAcrossNorthAndReversalsWaitForCover() {
        var moving = new MovingGeometry(OPEN, ZERO, 0);
        moving.course(170);
        Pose local = new Pose(new Vec(0, 2, -10), 0, 0);
        Pose previous = moving.apply(local, ZERO, 1, false);
        moving.course(-170);
        assertFalse(moving.needsReframe(Scene.Kind.BOAT), "Crossing north must take the short turn");
        for (long now = 20_000_000; now <= 3_000_000_000L; now += 20_000_000) {
            assertTrue(moving.follow(ZERO, now, false, false));
            Pose next = moving.apply(local, ZERO, 1, false);
            assertTrue(next.position().distance(previous.position()) < .08, "The following view must turn gradually");
            previous = next;
        }
        assertEquals(-170, Math.IEEEremainder(previous.yaw(), 360), .1);
        moving.course(10);
        assertTrue(moving.needsReframe(Scene.Kind.BOAT));
        assertFalse(moving.needsReframe(Scene.Kind.BOAT), "A reversal requests one cut, not a queue of cuts");
        assertTrue(moving.follow(ZERO, 3_020_000_000L, true, false));
        assertEquals(previous, moving.apply(local, ZERO, 1, true));
        Pose covered = moving.apply(local, ZERO, 1, false);
        assertEquals(previous.position(), covered.position());
        Pose destination = moving.apply(local, ZERO, 2, false);
        assertTrue(destination.position().distance(covered.position()) > 19);
        assertEquals(10, destination.yaw(), .001);
        assertFalse(moving.needsReframe(Scene.Kind.BOAT));
    }

    @Test void captureStillRequiresVisibilityOfTheMovingSubject() {
        Geometry hidden = new Geometry() {
            public boolean clear(Vec a, Vec b, double margin) { return true; }
            public boolean visible(Vec a, Vec b, double margin) { return b.x() < .5; }
        };
        var moving = new MovingGeometry(hidden, ZERO, 0);
        Pose local = new Pose(new Vec(0, 2, -10), 0, 0);
        assertNotNull(moving.apply(local, ZERO, 1, false));
        assertTrue(moving.follow(new Vec(1, 0, 0), 100_000_000L, true, false));
        assertNull(moving.apply(local, ZERO, 1, true));
    }

    @Test void cornersTightenTheSameTakeThenWidenSmoothlyButReversalsStillRequestCover() {
        for (Scene.Kind kind : new Scene.Kind[]{Scene.Kind.FOLLOW, Scene.Kind.BOAT, Scene.Kind.MINECART, Scene.Kind.FLIGHT}) {
            var moving = new MovingGeometry(OPEN, ZERO, 0);
            moving.framing(kind, true);
            moving.course(0);
            Pose local = new Pose(new Vec(0, 2, -10), 0, 0);
            Pose previous = moving.apply(local, ZERO, 1, false);
            moving.course(90);
            double minimum = 10;
            long pause = 0;
            for (long now = 20_000_000; now <= 14_000_000_000L; now += 20_000_000) {
                assertFalse(moving.needsReframe(kind), "A normal corner must not request another shot");
                assertTrue(moving.follow(ZERO, now + pause, false, false));
                Pose next = moving.apply(local, ZERO, 1, false);
                assertNotNull(next);
                assertTrue(next.position().distance(previous.position()) < .14, "Turning and widening must stay gradual: " + kind);
                assertEquals(1, moving.cuts(), "An open corner must not require a recovery cut");
                minimum = Math.min(minimum, Math.hypot(next.position().x(), next.position().z()));
                previous = next;
                if (now == 1_000_000_000L) {
                    pause = 2_000_000_000L;
                    moving.follow(ZERO, now + pause, true, false);
                    assertEquals(previous, moving.apply(local, ZERO, 1, true));
                }
            }
            assertTrue(minimum < 8, "The camera never tightened through the corner: " + kind);
            assertEquals(10, Math.hypot(previous.position().x(), previous.position().z()), .1);
            assertEquals(90, previous.yaw(), 1);
            moving.course(-90);
            assertTrue(moving.needsReframe(kind));
            assertFalse(moving.needsReframe(kind));
        }
    }
}
