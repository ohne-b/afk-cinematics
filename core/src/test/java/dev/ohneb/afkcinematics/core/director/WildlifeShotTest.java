package dev.ohneb.afkcinematics.core.director;

import dev.ohneb.afkcinematics.core.Geometry;
import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Scene;
import dev.ohneb.afkcinematics.core.Shot;
import dev.ohneb.afkcinematics.core.Vec;
import dev.ohneb.afkcinematics.core.config.CinematicConfig;
import dev.ohneb.afkcinematics.core.scenery.ViewQuality;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.Random;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class WildlifeShotTest {
    private static final Scene FOX = new Scene(new Vec(8, 1, 0), new Vec(8, 1.7, -5), Scene.Kind.WILDLIFE, 8,
        new Scene.Animal(1, new UUID(0, 1), "minecraft:fox"));

    @Test void aGrazingAnimalInAnOpenFieldHasAUsableHorizon() {
        var cow = new Geometry.WildlifeTarget(new Vec(0, .7, 0), .9, 1.4);
        var eye = cow.vantage(45, 0);
        Pose view = Pose.lookingAt(eye, cow.focus());
        Vec[] rays = ViewQuality.directions(view, 70, 16.0 / 9, false);
        double[] depth = new double[rays.length];
        for (int i = 0; i < rays.length; i++) {
            double ground = rays[i].y() < 0 ? -eye.y() / rays[i].y() : ViewQuality.RANGE;
            depth[i] = ViewQuality.forwardDepth(rays[4], rays[i], Math.min(ground, ViewQuality.RANGE));
        }
        assertTrue(ViewQuality.score(depth, view.pitch(), false) >= 4);
        assertTrue(cow.vantage(45, 1).y() > eye.y());
        assertTrue(cow.vantage(45, 2).y() < eye.y());
    }

    @Test void driftKeepsTheAnimalAtAStableScaleAcrossPacesAndBothDirections() {
        var config = new CinematicConfig();
        boolean left = false, right = false;
        for (var pace : CinematicConfig.Pace.values()) {
            config.pace = pace;
            for (int seed = 0; seed < 24; seed++) {
                Shot shot = WildlifeShot.compose(FOX, config, new Random(seed));
                assertEquals(Shot.Type.DRIFT, shot.type());
                assertEquals(FOX.vantage(), shot.start());
                assertTrue(shot.duration() >= pace.minimumSeconds && shot.duration() <= pace.maximumSeconds);
                double sweep = shot.sample(shot.duration()).yaw() - shot.sample(0).yaw();
                left |= sweep < 0;
                right |= sweep > 0;
                assertEquals(1, Math.abs(sweep) / shot.duration(), 1e-9);
                double distance = shot.start().distance(FOX.focus());
                for (int i = 0; i <= 20; i++) {
                    var pose = shot.sample(shot.duration() * i / 20);
                    assertEquals(distance, pose.position().distance(FOX.focus()), .02);
                    assertEquals(shot.start().y(), pose.position().y(), 1e-9);
                    assertEquals(sweep * i / 20, pose.yaw(), .3);
                }
            }
        }
        assertTrue(left && right);
    }

    @Test void trackingAStepIsIndependentOfFrameRate() {
        var shot = WildlifeShot.compose(FOX, new CinematicConfig(), new Random(2));
        Vec target = FOX.focus().add(new Vec(1, .2, -.25));
        Vec expected = FOX.focus().lerp(target, 1 - 4 * Math.exp(-3));
        for (int frames : new int[]{1, 5, 15, 72}) {
            var tracking = new WildlifeShot(shot, 0);
            Vec focus = FOX.focus();
            for (int i = 1; i <= frames; i++)
                focus = tracking.follow(focus, target, 500_000_000L * i / frames);
            assertEquals(0, expected.distance(focus), 1e-10);
        }
    }

    @Test void reducedMotionShortensTheArcAndStillNeverMoves() {
        var config = new CinematicConfig();
        config.motion = CinematicConfig.Motion.REDUCED;
        Shot reduced = WildlifeShot.compose(FOX, config, new Random(2));
        assertEquals(.3, Math.abs(reduced.sample(reduced.duration()).yaw()) / reduced.duration(), 1e-9);
        config.motion = CinematicConfig.Motion.STILL;
        assertStill(WildlifeShot.compose(FOX, config, new Random(2)));
        config.motion = CinematicConfig.Motion.GENTLE;
        config.shots = EnumSet.of(Shot.Type.STILL);
        assertStill(WildlifeShot.compose(FOX, config, new Random(2)));
    }

    private static void assertStill(Shot shot) {
        assertEquals(Shot.Type.STILL, shot.type());
        assertEquals(shot.sample(0), shot.sample(shot.duration() * .5));
        assertEquals(shot.sample(0), shot.sample(shot.duration()));
    }
}
