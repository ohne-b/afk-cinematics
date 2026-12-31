package dev.ohneb.afkcinematics.core.director;

import dev.ohneb.afkcinematics.core.Geometry;
import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Shot;
import dev.ohneb.afkcinematics.core.Vec;
import dev.ohneb.afkcinematics.core.config.CinematicConfig;
import org.junit.jupiter.api.Test;
import java.util.EnumSet;
import java.util.Random;
import static org.junit.jupiter.api.Assertions.*;

class SessionTimingTest {
    private static final Geometry OPEN = new Geometry() {
        public boolean clear(Vec from, Vec to, double margin) { return true; }
        public boolean visible(Vec from, Vec to, double margin) { return true; }
    };

    private static CinematicSession session() {
        var config = new CinematicConfig();
        config.subject = CinematicConfig.Subject.PLAYER;
        config.shots = EnumSet.of(Shot.Type.DRIFT);
        config.pace = CinematicConfig.Pace.QUICK;
        return new CinematicSession(Vec.ZERO, new Pose(Vec.ZERO, 0, 0), 0, config, OPEN, new Random(2));
    }

    @Test void deadlinesAreIndependentOfTheNanoTimeOriginAndWraparound() {
        for (long origin : new long[]{-100_000_000_000L, Long.MAX_VALUE - 500_000_000L, Long.MIN_VALUE}) {
            var reference = session();
            var shifted = session();
            for (long time = 0; time <= 30_000_000_000L; time += 50_000_000L) {
                reference.tick(time);
                shifted.tick(origin + time);
                assertEquals(reference.frame(time), shifted.frame(origin + time));
                assertEquals(reference.take(), shifted.take());
            }
            assertTrue(shifted.take() >= 4);
        }
    }

    @Test void hitchBeforeTheOuterCaptureDoesNotAdvanceTheShotOnRelease() {
        var session = session();
        session.tick(0);
        assertNotNull(session.frame(0));
        Pose held = session.frame(1_000_000_000L);
        session.beginCapture(4_000_000_000L);
        session.beginCapture(4_500_000_000L);
        session.endCapture(4_800_000_000L);
        session.endCapture(5_000_000_000L);
        assertEquals(held, session.frame(5_000_000_000L));
        assertNotEquals(held, session.frame(5_050_000_000L));
    }
}
