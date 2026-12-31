package dev.ohneb.afkcinematics.core.director;

import dev.ohneb.afkcinematics.core.Geometry;
import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Scene;
import dev.ohneb.afkcinematics.core.Shot;
import dev.ohneb.afkcinematics.core.Vec;
import dev.ohneb.afkcinematics.core.config.CinematicConfig;
import org.junit.jupiter.api.Test;
import java.util.Random;
import java.util.EnumSet;
import static org.junit.jupiter.api.Assertions.*;

class CameraTest {
    private static final Vec SUBJECT = new Vec(0, 1, 0);
    private static final Pose ENTRY = new Pose(new Vec(0, 1.6, 0), 0, 0);
    private static final Geometry OPEN = new Geometry() {
        public boolean clear(Vec from, Vec to, double margin) { return true; }
        public boolean visible(Vec from, Vec target, double margin) { return true; }
    };

    @Test void turnsAcrossTheShortSideOfTheAngleBoundary() {
        Pose pose = new Pose(SUBJECT, 179, 0).blend(new Pose(SUBJECT, -179, 0), 0.5);
        assertEquals(180, pose.yaw(), 0.001);
        assertThrows(IllegalArgumentException.class, () -> new Vec(Double.NaN, 0, 0));
    }

    @Test void cameraPositionDoesNotDependOnFrameRate() {
        Pose slow = runAt(37), fast = runAt(144);
        assertEquals(slow.position().x(), fast.position().x(), 0.00001);
        assertEquals(slow.position().z(), fast.position().z(), 0.00001);
        assertEquals(slow.yaw(), fast.yaw(), 0.00001);
    }

    private static CinematicConfig playerConfig() {
        var config = new CinematicConfig();
        config.subject = CinematicConfig.Subject.PLAYER;
        return config;
    }

    private Pose runAt(int rate) {
        var config = playerConfig();
        config.shots = EnumSet.of(Shot.Type.ARC);
        var session = new CinematicSession(SUBJECT, ENTRY, 0, config, OPEN, new Random(42));
        session.tick(0);
        for (int i = 0; i <= rate * 8; i++) session.frame(Math.round(i * 1e9 / rate));
        assertFalse(session.ended());
        return session.current();
    }

    @Test void blockedPathsCannotBeAcceptedJustBecauseEndpointsAreClear() {
        Geometry wall = new Geometry() {
            public boolean clear(Vec from, Vec to, double margin) { return !(Math.min(from.x(), to.x()) < 0 && Math.max(from.x(), to.x()) >= 0); }
            public boolean visible(Vec from, Vec target, double margin) { return true; }
        };
        var shot = new Shot(Shot.Type.DRIFT, new Vec(-2, 2, -4), new Vec(0, 2, -4), new Vec(2, 2, -4), SUBJECT, SUBJECT, 20);
        assertFalse(wall.valid(shot, shot.start()));
    }

    @Test void changedObstacleStopsAnAlreadyValidatedShot() {
        boolean[] blocked = {false};
        Geometry changing = new Geometry() {
            public boolean clear(Vec from, Vec to, double margin) { return !blocked[0]; }
            public boolean visible(Vec from, Vec target, double margin) { return true; }
        };
        var session = new CinematicSession(SUBJECT, ENTRY, 0, playerConfig(), changing, new Random(1));
        session.tick(0);
        assertNotNull(session.frame(100_000_000));
        blocked[0] = true;
        assertNull(session.frame(110_000_000));
        assertTrue(session.ended());
    }

    @Test void playerPanChecksThePlayerAtHandoffDuringMotionAndWhileHeld() {
        var config = playerConfig();
        config.shots = EnumSet.of(Shot.Type.PAN);
        config.pace = CinematicConfig.Pace.QUICK;
        var world = new Geometry() {
            boolean blocked;
            public boolean clear(Vec a, Vec b, double margin) { return true; }
            public boolean visible(Vec a, Vec b, double margin) { return !blocked || !SUBJECT.equals(b); }
        };
        for (int stage = 0; stage <= 2; stage++) {
            world.blocked = false;
            var session = new CinematicSession(SUBJECT, ENTRY, 0, config, world, new Random(2));
            session.tick(0);
            if (stage > 0) {
                assertNotNull(session.frame(0));
                assertNotEquals(SUBJECT, session.focus());
            }
            if (stage == 2) session.beginCapture(1);
            world.blocked = true;
            assertNull(session.frame(50_000_000L));
            assertTrue(session.ended());
        }
    }

    @Test void lookingDownDoesNotRejectAWideEntryAboveFlatGround() {
        Geometry ground = new Geometry() {
            public boolean clear(Vec from, Vec to, double margin) { return Math.min(from.y(), to.y()) - margin > 0.25; }
            public boolean visible(Vec from, Vec target, double margin) { return Math.min(from.y(), target.y()) - margin > 0; }
        };
        var config = playerConfig();
        config.shots = EnumSet.of(Shot.Type.STILL);
        var session = new CinematicSession(SUBJECT, new Pose(ENTRY.position(), 0, 90), 0, config, ground, new Random(2));
        session.tick(0);
        for (int tick = 0; tick < 100; tick++) {
            assertNotNull(session.frame(tick * 50_000_000L), "A downward entry heading must not project the subject below the floor");
        }
        assertFalse(session.ended());
    }

    @Test void noSpaceAndBackwardTimeStopWithoutAnInvalidPose() {
        Geometry closed = new Geometry() {
            public boolean clear(Vec from, Vec to, double margin) { return false; }
            public boolean visible(Vec from, Vec target, double margin) { return false; }
        };
        var session = new CinematicSession(SUBJECT, ENTRY, 0, playerConfig(), closed, new Random(1));
        for (int i = 0; i < 240; i++) session.tick(i * 50_000_000L);
        assertTrue(session.ended());
        assertFalse(session.showing());
        var open = new CinematicSession(SUBJECT, ENTRY, 0, playerConfig(), OPEN, new Random(1));
        open.tick(0);
        assertNotNull(open.frame(50_000_000L));
        assertNull(open.frame(0));
        assertTrue(open.ended());
    }

    @Test void aClientHitchPausesMotionAndStillChecksChangedTerrain() {
        boolean[] blocked = {false};
        Geometry world = new Geometry() {
            public boolean clear(Vec from, Vec to, double margin) { return !blocked[0]; }
            public boolean visible(Vec from, Vec to, double margin) { return !blocked[0]; }
        };
        var config = playerConfig();
        config.shots = EnumSet.of(Shot.Type.DRIFT);
        var session = new CinematicSession(SUBJECT, ENTRY, 0, config, world, new Random(5));
        for (int tick = 0; tick <= 180; tick++) {
            session.tick(tick * 50_000_000L);
            session.frame(tick * 50_000_000L);
        }
        assertTrue(session.settled());
        Pose before = session.current();
        session.tick(14_000_000_000L);
        assertEquals(before, session.frame(14_000_000_000L));
        assertFalse(session.ended());
        assertNotEquals(before.position(), session.frame(14_050_000_000L).position());
        blocked[0] = true;
        session.tick(19_000_000_000L);
        assertNull(session.frame(19_000_000_000L));
        assertTrue(session.ended());
    }

    @Test void stillMotionDoesNotMoveAfterEntry() {
        var config = playerConfig();
        config.motion = CinematicConfig.Motion.STILL;
        var search = new ShotSearch(new Scene(SUBJECT, ENTRY.position(), Scene.Kind.PLAYER, 0), 0, config, null, new Random(4));
        Shot shot = search.next(OPEN);
        assertNotNull(shot);
        assertEquals(shot.sample(0), shot.sample(shot.duration()));
    }

    @Test void widerEntryCutsOnceAndKeepsStillShotsStationary() {
        var config = playerConfig();
        config.shots = EnumSet.of(Shot.Type.STILL);
        for (int seed = 0; seed < 16; seed++) {
            var session = new CinematicSession(SUBJECT, ENTRY, 0, config, OPEN, new Random(seed));
            session.tick(0);
            Pose previous = session.frame(0);
            assertNotEquals(ENTRY, previous);
            assertEquals(1, session.take());
            for (int frame = 0; frame <= 140; frame++) {
                Pose next = session.frame(frame * 50_000_000L);
                assertNotNull(next);
                assertEquals(0, previous.position().distance(next.position()), 1e-10, "A still take drifted after its entry cut");
                assertEquals(previous.yaw(), next.yaw(), 1e-10);
                previous = next;
            }
            assertTrue(session.settled());
        }
    }

    @Test void successiveShotsStayWithinTheLocalCameraRange() {
        var config = playerConfig();
        for (int seed = 0; seed < 3; seed++) {
            var session = new CinematicSession(SUBJECT, ENTRY, 0, config, OPEN, new Random(seed));
            for (int tick = 0; tick < 12000; tick++) {
                long now = tick * 50_000_000L;
                session.tick(now);
                Pose pose = session.frame(now);
                assertNotNull(pose);
                Vec offset = pose.position().subtract(SUBJECT);
                assertTrue(Math.hypot(offset.x(), offset.z()) <= 14.000001, "Successive shots drifted beyond fourteen blocks");
                assertTrue(offset.y() >= -0.650001 && offset.y() <= 5.500001, "Successive shots drifted vertically");
            }
        }
    }
}
