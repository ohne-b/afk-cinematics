package dev.ohneb.afkcinematics.core.director;

import dev.ohneb.afkcinematics.core.Geometry;
import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Projection;
import dev.ohneb.afkcinematics.core.Scene;
import dev.ohneb.afkcinematics.core.Shot;
import dev.ohneb.afkcinematics.core.Vec;
import dev.ohneb.afkcinematics.core.config.CinematicConfig;
import dev.ohneb.afkcinematics.core.travel.MovingGeometry;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class FishingResizeTest {
    private static final long TICK = 50_000_000L;
    private static final Vec PLAYER = Vec.ZERO;
    private static final Vec FLOAT = new Vec(0, -1, 8);
    private static final double WIDE = 16.0 / 9, NARROW = 9.0 / 16;

    private static class Shore implements Geometry {
        boolean blocked;
        double longestSweep;
        @Override public boolean clear(Vec from, Vec to, double margin) {
            longestSweep = Math.max(longestSweep, from.distance(to));
            return !blocked;
        }
        @Override public boolean visible(Vec from, Vec to, double margin) { return true; }
    }

    private final Shore shore = new Shore();
    private final MovingGeometry rig = new MovingGeometry(shore, PLAYER, 0);

    private CinematicSession prepare(CinematicConfig.Transition transition) {
        var config = new CinematicConfig();
        config.letterbox = true;
        config.shots = EnumSet.of(Shot.Type.ANGLER);
        config.motion = CinematicConfig.Motion.STILL;
        config.transition = transition;
        rig.framing(Scene.Kind.FISHING, true);
        var session = new CinematicSession(PLAYER, new Pose(PLAYER, 0, 0), 0, config, rig,
            new Random(2), Scene.Kind.FISHING, FLOAT);
        session.viewport(70, WIDE, true, .6, 1.3);
        for (int tick = 0; tick < 3; tick++) session.tick(tick * TICK);
        assertEquals(0, session.take());
        return session;
    }

    private static void assertFramed(Pose pose, double aspect, Vec bobber) {
        assertNotNull(pose);
        var lens = Projection.perspective(70, aspect, true);
        assertTrue(lens.fits(pose, PLAYER, .36, 1.2, .98), "Angler cropped");
        assertTrue(lens.fits(pose, bobber, .12, .15, .98), "Float cropped");
    }

    @Test void firstFrameFitsTheLiveViewportEvenIfThePlanWasWide() {
        var session = prepare(CinematicConfig.Transition.CUT);
        session.viewport(70, NARROW, true, .6, 1.3);
        assertFramed(session.frame(3 * TICK), NARROW, FLOAT);
        assertEquals(1, session.take());
        assertTrue(session.fishingView());
    }

    @Test void resizingACaptureWaitsForReleaseAndCutsOnlyOnce() {
        var session = prepare(CinematicConfig.Transition.CUT);
        var first = session.frame(3 * TICK);
        assertFramed(first, WIDE, FLOAT);
        session.beginCapture(4 * TICK);
        session.viewport(70, NARROW, true, .6, 1.3);
        assertEquals(first, session.frame(5 * TICK));
        session.endCapture(6 * TICK);
        for (int tick = 7; tick < 20; tick++) {
            session.tick(tick * TICK);
            assertFramed(session.frame(tick * TICK), NARROW, FLOAT);
            assertEquals(2, session.take());
        }
        assertEquals(0, shore.longestSweep, 1e-10, "A corrective cut swept across intervening terrain");
    }

    @Test void movingTheLiveFloatBehindTheAnglerChangesThePreparedView() {
        var original = prepare(CinematicConfig.Transition.CUT).frame(3 * TICK);
        Vec eye = original.position();
        Vec hidden = new Vec(-eye.x() * .25, -.6, -eye.z() * .25);
        // Mere projection would accept this composition, even though the sightline
        // crosses the player's body on its way to the new hook.
        Vec aim = PLAYER.lerp(hidden, FishingSearch.weight(Shot.Type.ANGLER)).add(new Vec(0, .12, 0));
        assertFramed(Pose.lookingAt(eye, aim), WIDE, hidden);
        var session = prepare(CinematicConfig.Transition.CUT);
        session.fishing(hidden);
        Pose corrected = session.frame(3 * TICK);
        assertFramed(corrected, WIDE, hidden);
        assertNotEquals(eye, corrected.position());
        assertEquals(1, session.take());
        for (int step = 0; step <= 100; step++) {
            Vec ray = corrected.position().lerp(hidden, step / 100.0);
            if (ray.y() < .7) assertTrue(Math.hypot(ray.x(), ray.z()) >= .3);
        }
    }

    @Test void aResizeNeverSkipsEitherOpaqueFrame() {
        var session = prepare(CinematicConfig.Transition.FADE);
        assertNotNull(session.frame(3 * TICK));
        session.viewport(70, NARROW, true, .6, 1.3);
        for (int tick = 4; tick <= 12; tick++) {
            assertNotNull(session.frame(tick * TICK));
            assertEquals(1, session.take());
        }
        assertEquals(1, session.fadeOpacity());
        session.coveredFrame();
        assertFramed(session.frame(13 * TICK), NARROW, FLOAT);
        assertEquals(2, session.take());
        session.frame(19 * TICK);
        assertEquals(1, session.fadeOpacity());
        session.coveredFrame();
        session.frame(25 * TICK);
        assertEquals(0, session.fadeOpacity());
    }

    @Test void aBlockedCorrectionCannotReplaceTheLastAppliedView() {
        var session = prepare(CinematicConfig.Transition.CUT);
        var first = session.frame(3 * TICK);
        shore.blocked = true;
        session.viewport(70, NARROW, true, .6, 1.3);
        assertNull(session.frame(4 * TICK));
        assertEquals(first, session.current());
        assertEquals(1, session.take());
        assertTrue(session.ended());
    }
}
