package dev.ohneb.afkcinematics.core.director;

import dev.ohneb.afkcinematics.core.Geometry;
import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Projection;
import dev.ohneb.afkcinematics.core.Shot;
import dev.ohneb.afkcinematics.core.Vec;
import dev.ohneb.afkcinematics.core.config.CinematicConfig;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class PlayerResizeTest {
    private static final Vec SUBJECT = new Vec(5, 65.17, 7);
    private static final Vec CENTER = SUBJECT.add(new Vec(0, -.27, 0));
    private static final Projection ZOOM = Projection.perspective(30, .5, true);

    private static class Room implements Geometry {
        double maxReach = 20;
        double longestSweep;
        public boolean clear(Vec from, Vec to, double margin) {
            longestSweep = Math.max(longestSweep, from.distance(to));
            return to.distance(SUBJECT) + margin < maxReach;
        }
        public boolean visible(Vec from, Vec to, double margin) { return true; }
    }

    private final Room room = new Room();

    private CinematicSession prepare(CinematicConfig.Transition transition) {
        var config = new CinematicConfig();
        config.subject = CinematicConfig.Subject.PLAYER;
        config.shots = EnumSet.of(Shot.Type.PORTRAIT);
        config.transition = transition;
        config.letterbox = true;
        var session = new CinematicSession(SUBJECT, new Pose(SUBJECT, 0, 0), 0, config, room, new Random(2));
        session.viewport(70, 16.0 / 9, true, .36, 1.26);
        session.tick(0);
        return session;
    }

    private static void narrow(CinematicSession session) {
        session.viewport(30, .5, true, .36, 1.26);
    }

    @Test void narrowWindowBeforeFirstFrameGetsOneFittingTake() {
        var session = prepare(CinematicConfig.Transition.CUT);
        narrow(session);
        for (long now = 0; now < 12_000_000_000L; now += 50_000_000L)
            assertTrue(ZOOM.fits(session.frame(now), CENTER, .3, .9, .98));
        assertEquals(1, session.take());
    }

    @Test void anImpossibleCropDuringAHoldCutsToAValidatedDistanceOnlyOnRelease() {
        var session = prepare(CinematicConfig.Transition.CUT);
        Pose first = session.frame(0);
        session.beginCapture(10);
        narrow(session);
        assertEquals(first, session.frame(20));
        session.endCapture(30);
        room.longestSweep = 0;
        Pose next = session.frame(40);
        assertTrue(ZOOM.fits(next, CENTER, .3, .9, .98));
        assertTrue(first.position().distance(next.position()) > 1);
        assertTrue(room.longestSweep < 1, "A corrective cut used a connecting sweep");
        assertEquals(2, session.take());
        narrow(session);
        assertNotNull(session.frame(50));
        assertEquals(2, session.take());
    }

    @Test void aResizeDoesNotBypassTheOpaqueFramePair() {
        var session = prepare(CinematicConfig.Transition.FADE);
        assertNotNull(session.frame(0));
        narrow(session);
        assertNotNull(session.frame(1));
        assertNotNull(session.frame(300_000_000L));
        assertEquals(1, session.fadeOpacity());
        assertEquals(1, session.take());
        session.coveredFrame();
        assertTrue(ZOOM.fits(session.frame(350_000_000L), CENTER, .3, .9, .98));
        assertEquals(2, session.take());
        assertNotNull(session.frame(600_000_000L));
        assertEquals(1, session.fadeOpacity());
        session.coveredFrame();
        assertNotNull(session.frame(900_000_000L));
        assertEquals(0, session.fadeOpacity());
    }

    @Test void aWallBeyondTheCurrentPortraitPreventsTheCorrection() {
        var session = prepare(CinematicConfig.Transition.CUT);
        assertNotNull(session.frame(0));
        narrow(session);
        room.maxReach = 5;
        assertNull(session.frame(1));
        assertTrue(session.ended());
        assertEquals(1, session.take());
    }
}
