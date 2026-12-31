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
            assertTrue(shot.start().distance(SUBJECT) < 4.6);
            assertTrue(shot.start().distance(SUBJECT) > shot.end().distance(SUBJECT) + .3);
            double turn = Math.IEEEremainder(shot.sample(shot.duration()).yaw() - shot.sample(0).yaw(), 360);
            assertTrue(Math.abs(turn) > 16 && Math.abs(turn) < 36);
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
