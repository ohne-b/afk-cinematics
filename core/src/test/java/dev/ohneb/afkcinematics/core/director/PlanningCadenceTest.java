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

class PlanningCadenceTest {
    private static final Scene RIDGE = new Scene(new Vec(0, 5, 6), new Vec(0, 7, -4), Scene.Kind.LANDSCAPE, 8);

    private static class Landscape implements Geometry {
        int probes;
        @Override public boolean clear(Vec from, Vec to, double margin) { return true; }
        @Override public boolean visible(Vec from, Vec to, double margin) { return true; }
        @Override public Scene scenery(Vec anchor, Pose original, double bearing, int probe) {
            probes++;
            return probe == Scene.PROBES - 1 ? RIDGE : null;
        }
    }

    private static CinematicSession session(Geometry world, CinematicConfig.Pace pace) {
        var config = new CinematicConfig();
        config.shots = EnumSet.of(Shot.Type.ARC);
        config.subject = CinematicConfig.Subject.SCENERY;
        config.pace = pace;
        return new CinematicSession(Vec.ZERO, new Pose(Vec.ZERO, 0, 0), 0, config, world, new Random(2));
    }

    @Test void sparseClientTicksDoNotLeaveTheCameraParkedAtTheEndOfItsPath() {
        for (long step : new long[]{100_000_000L, 250_000_000L, 500_000_000L, 900_000_000L}) {
            Landscape world = new Landscape();
            var session = session(world, CinematicConfig.Pace.SHORT);
            Pose last = null;
            int take = 0;
            for (long now = 0; now < 90_000_000_000L; now += step) {
                int probes = world.probes;
                session.tick(now);
                Pose pose = session.frame(now);
                assertTrue(world.probes - probes <= 8, "Terrain catch-up must stay bounded");
                assertFalse(session.ended());
                if (pose != null && take == session.take()) {
                    assertTrue(last.position().distance(pose.position()) > 1e-5, "Frozen at step " + step);
                }
                take = session.take();
                last = pose;
            }
            assertTrue(take >= 5, "Too few cuts at step " + step);
        }
    }

    @Test void capturesAndSuspendedClientsDoNotAccumulatePlanningDebt() {
        var world = new Landscape();
        var session = session(world, CinematicConfig.Pace.RELAXED);
        session.tick(0);
        assertEquals(2, world.probes);
        session.beginCapture(0);
        session.tick(5_000_000_000L);
        session.endCapture(10_000_000_000L);
        assertEquals(2, world.probes);
        session.tick(10_050_000_000L);
        assertEquals(4, world.probes);
        session.tick(20_000_000_000L);
        assertEquals(6, world.probes);
    }
}
