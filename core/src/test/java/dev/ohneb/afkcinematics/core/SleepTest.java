package dev.ohneb.afkcinematics.core;

import org.junit.jupiter.api.Test;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Random;
import static org.junit.jupiter.api.Assertions.*;

class SleepTest {
    private static final Vec BED = new Vec(0, .8, 0);
    private static final Geometry OPEN = new Geometry() {
        public boolean clear(Vec a, Vec b, double margin) { return a.y() > margin && b.y() > margin; }
        public boolean visible(Vec a, Vec b, double margin) { return true; }
    };

    @Test void openingFitsBriefSleepRegardlessOfAfkSubjectAndStillDoesNotMove() {
        var config = new CinematicConfig();
        config.subject = CinematicConfig.Subject.SCENERY;
        for (var motion : CinematicConfig.Motion.values()) {
            config.motion = motion;
            var session = new CinematicSession(BED, new Pose(BED, 0, 0), 90, config, OPEN, new Random(1), Scene.Kind.SLEEP);
            session.tick(0);
            Pose start = session.frame(0);
            assertNotNull(start);
            assertFalse(session.scenery());
            for (long now = 50_000_000; now <= 500_000_000; now += 50_000_000) session.frame(now);
            double distance = start.position().distance(session.current().position());
            if (motion == CinematicConfig.Motion.STILL) assertEquals(0, distance);
            else assertTrue(distance > 0 && distance < .1);
        }
    }

    @Test void blockedMovementFallsBackToEnabledStillWithinABoundedSearch() {
        Geometry cramped = new Geometry() {
            public boolean clear(Vec a, Vec b, double margin) { return a.equals(b) && margin == 0; }
            public boolean visible(Vec a, Vec b, double margin) { return true; }
        };
        var config = new CinematicConfig();
        var plan = find(new SleepSearch(BED, 0, config, new ShotHistory(), new Random(1)), cramped);
        assertNotNull(plan);
        assertEquals(Shot.Type.STILL, plan.shot().type());
        config.shots = EnumSet.of(Shot.Type.DOLLY);
        assertNull(find(new SleepSearch(BED, 0, config, new ShotHistory(), new Random(1)), cramped));
        config.shots = EnumSet.of(Shot.Type.TRAIL);
        assertNull(find(new SleepSearch(BED, 0, config, new ShotHistory(), new Random(1)), OPEN));
    }

    @Test void freshSleepsVaryBothTheMoveAndTheBedAngle() {
        var config = new CinematicConfig();
        var moves = EnumSet.noneOf(Shot.Type.class);
        var angles = new HashSet<Long>();
        var random = new Random(7);
        for (int i = 0; i < 48; i++) {
            var shot = find(new SleepSearch(BED, 0, config, new ShotHistory(), random), OPEN).shot();
            moves.add(shot.type());
            angles.add(Math.round(shot.sample(0).yaw()));
        }
        assertEquals(EnumSet.of(Shot.Type.DOLLY, Shot.Type.DRIFT), moves);
        assertTrue(angles.size() >= 6);
    }

    @Test void compareBothBackgroundsAndAvoidRepeatingThePreviousView() {
        var world = new Geometry() {
            public boolean clear(Vec a, Vec b, double margin) { return true; }
            public boolean visible(Vec a, Vec b, double margin) { return true; }
            public double viewQuality(Pose view) { return view.position().x() > 0 ? 6 : 5; }
        };
        var config = new CinematicConfig();
        var history = new ShotHistory();
        var first = find(new SleepSearch(BED, 0, config, history, new Random(8)), world);
        assertTrue(first.shot().start().x() > 0);
        history.add(first.scene(), first.shot());
        var next = find(new SleepSearch(BED, 0, config, history, new Random(8)), world);
        assertTrue(next.shot().start().x() < 0);
        assertNotEquals(first.shot().type(), next.shot().type());
    }

    @Test void lensChangesAdjustTheDistanceWithoutChangingTheBedDirection() {
        var config = new CinematicConfig();
        config.useGameFov = false;
        double previous = Double.POSITIVE_INFINITY;
        for (int fov : new int[]{30, 70, 90, 140}) {
            config.customFov = fov;
            Vec start = find(new SleepSearch(BED, 0, config, new ShotHistory(), new Random(3)), OPEN).shot().start();
            assertTrue(start.distance(BED) < previous);
            previous = start.distance(BED);
            for (int bearing = 90; bearing <= 270; bearing += 90) {
                var shot = find(new SleepSearch(BED, bearing, config, new ShotHistory(), new Random(3)), OPEN).shot();
                Vec expected = BED.add(start.subtract(BED).rotateY(bearing));
                assertEquals(0, expected.distance(shot.start()), 1e-10);
            }
        }
    }

    @Test void longerPaceDoesNotSpeedUpTheCamera() {
        var config = new CinematicConfig();
        config.shots = EnumSet.of(Shot.Type.DOLLY);
        var history = new ShotHistory();
        var first = find(new SleepSearch(BED, 0, config, history, new Random(1)), OPEN);
        history.add(first.scene(), first.shot());
        config.pace = CinematicConfig.Pace.QUICK;
        var quick = find(new SleepSearch(BED, 0, config, history, new Random(1)), OPEN).shot();
        config.pace = CinematicConfig.Pace.LONG;
        var slow = find(new SleepSearch(BED, 0, config, history, new Random(1)), OPEN).shot();
        assertTrue(quick.duration() < slow.duration());
        assertTrue(quick.sample(3).position().distance(slow.sample(3).position()) < 1e-9);
    }

    @Test void longerSleepsUseDrySceneryOrReturnToTheBed() {
        for (boolean dryView : new boolean[]{true, false}) {
            var world = new Geometry() {
                public boolean clear(Vec a, Vec b, double margin) { return true; }
                public boolean visible(Vec a, Vec b, double margin) { return true; }
                public Scene scenery(Vec anchor, Pose original, double bearing, int probe) {
                    if (probe == 0) return new Scene(BED, new Vec(5, 2, 0), Scene.Kind.WATER, 10);
                    if (dryView && probe == 1) return new Scene(BED, new Vec(-5, 2, 0), Scene.Kind.LANDSCAPE, 5);
                    return null;
                }
            };
            var config = new CinematicConfig();
            config.subject = CinematicConfig.Subject.PLAYER;
            config.motion = CinematicConfig.Motion.STILL;
            var session = new CinematicSession(BED, new Pose(BED, 0, 0), 0, config, world, new Random(1), Scene.Kind.SLEEP);
            for (int tick = 0; tick <= 160; tick++) {
                long now = tick * 50_000_000L;
                session.tick(now);
                assertNotNull(session.frame(now));
                if (tick < 160) assertFalse(session.scenery());
            }
            assertEquals(2, session.take());
            assertEquals(dryView, session.scenery());
            assertFalse(session.underwater());
        }
    }

    @Test void handoffRechecksTheFutureSightlineToTheFootOfTheBed() {
        var world = new Geometry() {
            boolean blocked;
            Vec start;
            public boolean clear(Vec a, Vec b, double margin) { return true; }
            public boolean available(Scene scene, Vec eye) {
                start = scene.vantage();
                return true;
            }
            public boolean visible(Vec a, Vec b, double margin) {
                // Both the center and the opening frame stay clear.
                return !blocked || b.z() > -.6 || a.distance(start) < .1;
            }
        };
        var config = new CinematicConfig();
        config.shots = EnumSet.of(Shot.Type.DOLLY);
        var session = new CinematicSession(BED, new Pose(BED, 0, 0), 0, config, world, new Random(1), Scene.Kind.SLEEP);
        session.tick(0);
        world.blocked = true;
        assertNull(session.frame(1));
        assertEquals(0, session.take());
        assertTrue(session.ended());
    }

    @Test void captureStillValidatesTheWholeSleepingBody() {
        boolean[] blocked = {false};
        Geometry changing = new Geometry() {
            public boolean clear(Vec a, Vec b, double margin) { return true; }
            public boolean visible(Vec a, Vec b, double margin) { return !blocked[0] || b.z() < .6; }
        };
        var session = new CinematicSession(BED, new Pose(BED, 0, 0), 0, new CinematicConfig(), changing, new Random(1), Scene.Kind.SLEEP);
        session.tick(0);
        assertNotNull(session.frame(0));
        session.beginCapture(1);
        blocked[0] = true;
        assertNull(session.frame(2));
        assertTrue(session.ended());
    }

    private static ShotPlanner.Plan find(SleepSearch search, Geometry geometry) {
        int attempts = 0;
        while (!search.exhausted()) {
            assertTrue(++attempts <= 18);
            var plan = search.next(geometry);
            if (plan != null) return plan;
        }
        return null;
    }
}
