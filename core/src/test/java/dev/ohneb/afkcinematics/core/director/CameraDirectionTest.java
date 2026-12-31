package dev.ohneb.afkcinematics.core.director;

import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Scene;
import dev.ohneb.afkcinematics.core.Shot;
import dev.ohneb.afkcinematics.core.Vec;
import dev.ohneb.afkcinematics.core.config.CinematicConfig;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class CameraDirectionTest {
    private static final Scene PLAYER = new Scene(Vec.ZERO, Vec.ZERO, Scene.Kind.PLAYER, 0);
    private static final Scene LAND = new Scene(Vec.ZERO, new Vec(0, 2, -12), Scene.Kind.LANDSCAPE, 8);

    private static Shot move(Scene scene, Shot.Type type, double radius, CinematicConfig.Pace pace, int seed) {
        var config = new CinematicConfig();
        config.pace = pace;
        return CameraMove.compose(scene, type, new Vec(0, .55, -radius), new Vec(0, 0, 1), 5.5, config, new Random(seed));
    }

    @Test void orbitsCoverAnExpressiveAngleWithoutPulsingInAndOut() {
        for (int seed = 0; seed < 30; seed++) {
            for (double radius : new double[]{5.5, 7, 10, 14}) {
                Shot shot = move(PLAYER, Shot.Type.ARC, radius, CinematicConfig.Pace.LONG, seed);
                double first = shot.sample(0).yaw();
                double last = shot.sample(shot.duration()).yaw();
                assertTrue(Math.abs(last - first) >= 40);
                double reach = shot.start().length();
                double step = (last - first) / 100, previous = first;
                for (int i = 0; i <= 100; i++) {
                    Pose pose = shot.sample(shot.duration() * i / 100);
                    assertEquals(reach, pose.position().length(), .003);
                    if (i > 0) assertEquals(step, pose.yaw() - previous, Math.abs(step) * .05);
                    previous = pose.yaw();
                }
            }
        }
    }

    @Test void boomSwingsFromLiftToLateralMotionWithoutStopping() {
        Shot shot = move(PLAYER, Shot.Type.CRANE, 7, CinematicConfig.Pace.LONG, 2);
        Vec first = shot.path().first().subtract(shot.start());
        Vec last = shot.end().subtract(shot.path().second());
        assertTrue(first.y() > 2 * Math.abs(first.x()));
        assertTrue(last.y() > 0 && last.y() < Math.abs(last.x()));
        for (int i = 0; i < 80; i++) {
            double at = i * shot.duration() / 80;
            assertTrue(shot.sample(at + .1).position().distance(shot.sample(at).position()) > .006);
        }
    }

    @Test void aDistantPanTurnsAtTheSameRateAsANearOne() {
        for (var pace : CinematicConfig.Pace.values()) {
            Shot near = move(LAND, Shot.Type.PAN, 5, pace, 3);
            Shot far = move(LAND, Shot.Type.PAN, 12, pace, 3);
            assertEquals(near.duration(), far.duration());
            for (int i = 0; i <= 100; i++) {
                double time = near.duration() * i / 100;
                assertEquals(near.sample(time).yaw(), far.sample(time).yaw(), 1e-10);
            }
            assertTrue(Math.abs(far.sample(0).yaw()) * 2 > .85 * far.duration());
        }
    }

    @Test void shortRevealsRiseAndThenPullAwayAtEveryPace() {
        for (var pace : CinematicConfig.Pace.values()) {
            for (var scene : new Scene[]{PLAYER, LAND}) {
                Shot shot = move(scene, Shot.Type.REVEAL, 10, pace, 3);
                Vec opening = shot.path().first().subtract(shot.start());
                Vec finish = shot.end().subtract(shot.path().second());
                assertTrue(opening.y() > 2 * Math.abs(opening.z()), pace.name());
                assertTrue(finish.y() > 0 && finish.y() < Math.abs(finish.z()) / 2);
                assertTrue(shot.start().length() < shot.end().length());
            }
        }
    }

    @Test void compoundMovesNeverReverseOrJumpEvenOnShortCutsAtLowFrameRates() {
        for (var pace : CinematicConfig.Pace.values()) {
            for (var type : new Shot.Type[]{Shot.Type.DRIFT, Shot.Type.LOW_PASS, Shot.Type.REVEAL,
                    Shot.Type.OVERHEAD, Shot.Type.FLYOVER}) {
                for (double radius : new double[]{5.5, 7, 10, 14}) {
                    Shot shot = move(type == Shot.Type.OVERHEAD ? LAND : PLAYER, type, radius, pace, 42);
                    Pose previous = shot.sample(0);
                    Vec chord = shot.end().subtract(shot.start());
                    for (int frame = 1; frame <= shot.duration() * 10; frame++) {
                        Pose next = shot.sample(frame / 10.0);
                        Vec step = next.position().subtract(previous.position());
                        assertTrue(chord.dot(step) > 0, type.name());
                        assertTrue(step.length() < .045, type.name());
                        assertTrue(Math.abs(Math.IEEEremainder(next.yaw() - previous.yaw(), 360)) < .55, type.name());
                        assertTrue(Math.abs(next.pitch() - previous.pitch()) < .55, type.name());
                        previous = next;
                    }
                }
            }
        }
    }
}
