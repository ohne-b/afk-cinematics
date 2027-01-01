package dev.ohneb.afkcinematics.core.director;

import dev.ohneb.afkcinematics.core.Geometry;
import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Scene;
import dev.ohneb.afkcinematics.core.Shot;
import dev.ohneb.afkcinematics.core.Vec;
import dev.ohneb.afkcinematics.core.config.CinematicConfig;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class SwoopTest {
    private static final Scene RIDGE = new Scene(Vec.ZERO, new Vec(0, 14, -22), Scene.Kind.AERIAL, 8);
    private static final Scene GROVE = new Scene(Vec.ZERO, new Vec(0, 1.8, -10), Scene.Kind.LANDSCAPE, 8);
    private static final Geometry OPEN = new Geometry() {
        public boolean clear(Vec from, Vec to, double margin) { return true; }
        public boolean visible(Vec from, Vec to, double margin) { return from.distance(to) + 2 * margin < 32; }
    };

    private static CinematicConfig swoop() {
        var config = new CinematicConfig();
        config.shots = EnumSet.of(Shot.Type.SWOOP);
        return config;
    }

    private static Shot opening(Scene scene, CinematicConfig config, Geometry world) {
        return new ShotSearch(scene, 0, config, null, new Random(2)).next(world);
    }

    @Test void onlyLandscapesAndAerialsOfferTheDive() {
        var config = swoop();
        for (var kind : Scene.Kind.values()) {
            var scene = new Scene(Vec.ZERO, RIDGE.vantage(), kind, 8);
            boolean supported = kind == Scene.Kind.AERIAL || kind == Scene.Kind.LANDSCAPE;
            assertEquals(supported, ShotSearch.stylesFor(scene, config).contains(Shot.Type.SWOOP));
        }
    }

    @Test void completesOneSmoothDipAndClimbWithoutLosingForwardSpeed() {
        for (var scene : new Scene[]{RIDGE, GROVE}) {
            for (var pace : CinematicConfig.Pace.values()) {
                var config = swoop();
                config.pace = pace;
                Shot shot = opening(scene, config, OPEN);
                assertNotNull(shot);
                assertTrue(shot.inRange(Vec.ZERO));
                Pose previous = shot.sample(0);
                boolean rising = false;
                for (int i = 1; i <= 200; i++) {
                    Pose next = shot.sample(shot.duration() * i / 200);
                    double dt = shot.duration() / 200;
                    assertTrue(next.position().z() - previous.position().z() > .055 * dt);
                    assertTrue(next.position().distance(previous.position()) < .65 * dt);
                    assertTrue(Math.abs(next.yaw() - previous.yaw()) < 1.5 * dt);
                    assertTrue(Math.abs(next.pitch() - previous.pitch()) < 2 * dt);
                    if (next.position().y() > previous.position().y()) rising = true;
                    else assertFalse(rising, "A second dip would read as a bob");
                    previous = next;
                }
                Vec middle = shot.path().at(.5);
                assertTrue(middle.y() < shot.start().y() - .02 * shot.duration());
                assertTrue(shot.end().y() > shot.start().y());
                assertTrue(Math.abs(shot.end().x()) > .07 * shot.duration());
                assertTrue(shot.sample(shot.duration()).pitch() < shot.sample(0).pitch());
                config.motion = CinematicConfig.Motion.REDUCED;
                Shot reduced = opening(scene, config, OPEN);
                for (double t : new double[]{0, .25, .5, .75, 1}) {
                    Vec expected = shot.start().lerp(shot.path().at(t), .3);
                    assertEquals(0, expected.distance(reduced.path().at(t)), 1e-10);
                }
            }
        }
    }

    @Test void aRidgeBelowTheChordBlocksTheWholeTake() {
        var config = swoop();
        Shot clear = opening(RIDGE, config, OPEN);
        double floor = clear.start().lerp(clear.path().at(.5), .5).y();
        assertTrue(clear.end().y() > floor);
        var terrain = new Geometry() {
            public boolean clear(Vec from, Vec to, double margin) { return Math.min(from.y(), to.y()) - margin > floor; }
            public boolean visible(Vec from, Vec to, double margin) { return true; }
        };
        assertNull(opening(RIDGE, config, terrain));
    }
}
