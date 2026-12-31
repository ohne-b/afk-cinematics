package dev.ohneb.afkcinematics.core.director;

import dev.ohneb.afkcinematics.core.Geometry;
import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Projection;
import dev.ohneb.afkcinematics.core.Scene;
import dev.ohneb.afkcinematics.core.Shot;
import dev.ohneb.afkcinematics.core.Vec;
import dev.ohneb.afkcinematics.core.config.CinematicConfig;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class PortraitTest {
    private static final Vec SUBJECT = new Vec(5, 65.17, 7);
    private static final Vec CENTER = SUBJECT.add(new Vec(0, -.27, 0));
    private static final Pose ENTRY = new Pose(SUBJECT, 0, 0);
    private static final Geometry OPEN = new Geometry() {
        public boolean clear(Vec from, Vec to, double margin) { return true; }
        public boolean visible(Vec from, Vec to, double margin) { return true; }
    };

    private static CinematicConfig portrait() {
        var config = new CinematicConfig();
        config.shots = EnumSet.of(Shot.Type.PORTRAIT);
        config.subject = CinematicConfig.Subject.PLAYER;
        config.letterbox = true;
        return config;
    }

    private static Shot opening(CinematicConfig config, int seed) {
        var planner = new ShotPlanner(SUBJECT, ENTRY, 0, config, new ShotHistory(), new Random(seed));
        return planner.next(OPEN).shot();
    }

    @Test void portraitsArePlayerShotsWithAMixedFallback() {
        var config = portrait();
        assertTrue(config.hasAfkShots());
        config.subject = CinematicConfig.Subject.SCENERY;
        assertFalse(config.hasAfkShots());
        assertTrue(ShotSearch.stylesFor(new Scene(SUBJECT, Vec.ZERO, Scene.Kind.GROUND, 0), config).isEmpty());
        config.subject = CinematicConfig.Subject.MIXED;
        config.playerShare = 0;
        assertTrue(config.hasAfkShots());
        var planner = new ShotPlanner(SUBJECT, ENTRY, 0, config, new ShotHistory(), new Random(2));
        while (!planner.exhausted()) {
            var plan = planner.next(OPEN);
            if (plan != null) {
                assertEquals(Scene.Kind.PLAYER, plan.scene().kind());
                assertEquals(Shot.Type.PORTRAIT, plan.shot().type());
                return;
            }
        }
        fail("Mixed mode skipped the only available move");
    }

    @Test void opensOnTheFaceAndEasesInCloserWhileTurning() {
        var config = portrait();
        config.pace = CinematicConfig.Pace.LONG;
        for (int seed = 0; seed < 32; seed++) {
            Shot shot = opening(config, seed);
            assertTrue(shot.start().z() > SUBJECT.z());
            assertTrue(shot.end().z() > SUBJECT.z(), "The camera wrapped behind the face");
            assertTrue(shot.start().distance(SUBJECT) < 4.6);
            assertTrue(shot.start().distance(SUBJECT) > shot.end().distance(SUBJECT) + .3);
            double turn = Math.IEEEremainder(shot.sample(shot.duration()).yaw() - shot.sample(0).yaw(), 360);
            assertTrue(Math.abs(turn) > 16 && Math.abs(turn) < 36);
        }
    }

    @Test void aProfilePushTurnsTowardTheFaceAtAnyBearing() {
        var config = portrait();
        config.pace = CinematicConfig.Pace.LONG;
        var scene = new Scene(SUBJECT, ENTRY.position(), Scene.Kind.PLAYER, 0);
        for (double bearing : new double[]{0, -180, 90, 43}) {
            for (int seed = 0; seed < 32; seed++) {
                var shot = new ShotSearch(scene, bearing, config, null, new Random(seed)).next(OPEN);
                Vec start = shot.start().subtract(SUBJECT).rotateY(-bearing);
                Vec end = shot.end().subtract(SUBJECT).rotateY(-bearing);
                if (Math.abs(start.x()) > start.z()) {
                    double first = Math.atan2(Math.abs(start.x()), start.z());
                    double last = Math.atan2(Math.abs(end.x()), end.z());
                    assertTrue(last < first, "A profile turned away from the face");
                }
            }
        }
    }

    @Test void aSnowbankAcrossTheLowerBodyForcesAnUnobstructedSide() {
        Vec shins = SUBJECT.add(new Vec(0, -.9, 0));
        var world = new Geometry() {
            public boolean clear(Vec from, Vec to, double margin) { return true; }
            public Vec[] playerTargets(Vec subject, boolean fullBody) {
                return fullBody ? new Vec[]{subject, shins} : new Vec[]{subject};
            }
            public boolean visible(Vec from, Vec to, double margin) {
                return !to.equals(shins) || from.z() + margin < SUBJECT.z();
            }
        };
        var search = new ShotPlanner(SUBJECT, ENTRY, 0, portrait(), new ShotHistory(), new Random(2));
        ShotPlanner.Plan plan = null;
        while (!search.exhausted() && plan == null) plan = search.next(world);
        assertNotNull(plan);
        assertTrue(plan.shot().start().z() < SUBJECT.z());
        assertTrue(plan.shot().end().z() < SUBJECT.z());
        Vec offset = plan.shot().start().subtract(SUBJECT);
        assertTrue(Math.abs(offset.x()) > Math.abs(offset.z()), "The portrait opened squarely behind the head");
    }

    @Test void portraitOnlySequencesVaryTheActualCloseAngleAcrossCuts() {
        var config = portrait();
        var viewport = new PlayerFraming(Projection.perspective(70, 16.0 / 9, true), .36, 1.26);
        for (var pace : CinematicConfig.Pace.values()) {
            config.pace = pace;
            var history = new ShotHistory();
            var random = new Random(2);
            Shot previous = null;
            for (int take = 0; take < 24; take++) {
                var plan = new ShotPlanner(SUBJECT, ENTRY, 0, config, history, random).next(OPEN);
                var shot = viewport.compose(plan.shot(), SUBJECT, 0);
                assertTrue(shot.start().z() > SUBJECT.z());
                if (previous != null) {
                    assertTrue(shot.start().distance(previous.start()) > 1, pace + " repeated opening on " + take);
                    assertTrue(shot.start().distance(previous.end()) > 1, pace + " jumped back on " + take);
                }
                history.add(plan.scene(), shot);
                previous = shot;
            }
        }
    }

    @Test void aNewObstructionAtTheFeetInvalidatesPreparedLiveAndHeldViews() {
        Vec shins = SUBJECT.add(new Vec(0, -.9, 0));
        for (int stage = 0; stage <= 2; stage++) {
            var world = new Geometry() {
                boolean blocked;
                public boolean clear(Vec from, Vec to, double margin) { return true; }
                public Vec[] playerTargets(Vec subject, boolean fullBody) { return new Vec[]{subject, shins}; }
                public boolean visible(Vec from, Vec to, double margin) { return !blocked || !to.equals(shins); }
            };
            var session = new CinematicSession(SUBJECT, ENTRY, 0, portrait(), world, new Random(2));
            session.tick(0);
            if (stage > 0) assertNotNull(session.frame(0));
            if (stage == 2) session.beginCapture(1);
            world.blocked = true;
            assertNull(session.frame(2));
            assertTrue(session.ended());
        }
    }

    @Test void theFullBodyFitsAcrossLensesAndWindowShapes() {
        var config = portrait();
        config.useGameFov = false;
        config.pace = CinematicConfig.Pace.LONG;
        for (int fov : new int[]{30, 45, 70, 90, 110, 140}) {
            config.customFov = fov;
            for (double aspect : new double[]{.5, 1, 16.0 / 9, 3.5}) {
                var lens = Projection.perspective(fov, aspect, true);
                for (int seed = 0; seed < 8; seed++) {
                    var framed = new PlayerFraming(lens, .36, 1.26).compose(opening(config, seed), SUBJECT, 0);
                    for (int i = 0; i <= 60; i++) {
                        Pose eye = framed.sample(framed.duration() * i / 60);
                        assertTrue(lens.fits(eye, CENTER, .3, .9, .98));
                        Vec eyes = SUBJECT.add(new Vec(0, .45, 0));
                        assertTrue(eyes.subtract(eye.position()).dot(Projection.Axes.of(eye).up()) > 0);
                    }
                }
            }
        }
    }

    @Test void reducedMotionKeepsTheCompositionAndStillLocksTheCamera() {
        var config = portrait();
        Shot normal = opening(config, 42);
        config.motion = CinematicConfig.Motion.REDUCED;
        Shot reduced = opening(config, 42);
        assertEquals(normal.start(), reduced.start());
        assertEquals(0, normal.start().lerp(normal.end(), .3).distance(reduced.end()), 1e-10);
        config.motion = CinematicConfig.Motion.STILL;
        Shot still = opening(config, 42);
        assertEquals(still.sample(0), still.sample(still.duration()));
    }
}
