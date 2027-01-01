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

class PlayerDriftTest {
    private static final long TICK = 50_000_000L;
    private static final Vec ANCHOR = new Vec(5, 65.17, 7);
    private static final double WIDE = 16.0 / 9;

    private static class Water implements Geometry {
        Vec live = ANCHOR;
        Vec from, blocked;
        boolean obstructed;
        Shot path;
        int validations;

        @Override public Vec playerSubject(Vec original) { return live; }
        @Override public Vec[] playerTargets(Vec subject, boolean fullBody) {
            return fullBody ? new Vec[]{subject, subject.add(new Vec(0, -.9, 0))} : new Vec[]{subject};
        }

        @Override public boolean valid(Shot shot, Vec entry, Vec... subjects) {
            path = shot;
            validations++;
            return Geometry.super.valid(shot, entry, subjects);
        }

        @Override public boolean clear(Vec previous, Vec eye, double margin) {
            from = previous;
            return !obstructed || previous.equals(eye);
        }

        @Override public boolean visible(Vec eye, Vec point, double margin) { return !point.equals(blocked); }
    }

    private static CinematicSession prepare(Water water, Shot.Type type, int fov, double aspect, int seed) {
        var config = new CinematicConfig();
        config.subject = CinematicConfig.Subject.PLAYER;
        config.shots = EnumSet.of(type);
        config.useGameFov = false;
        config.customFov = fov;
        config.letterbox = true;
        var session = new CinematicSession(ANCHOR, new Pose(ANCHOR, 0, 0), 0, config, water, new Random(seed));
        session.viewport(fov, aspect, true, .36, 1.26);
        session.tick(0);
        return session;
    }

    private static void assertFramed(Projection lens, Pose pose, Vec subject) {
        assertNotNull(pose);
        Vec center = subject.add(new Vec(0, -.27, 0));
        assertTrue(lens.fits(pose, center, .3, .9, .98));
    }

    @Test void descendingAndRisingKeepsTheWholePlayerInEveryTake() {
        for (var type : Shot.Type.values()) {
            if (!type.supportsAfk(false)) continue;
            for (double aspect : new double[]{.5, WIDE}) {
                var water = new Water();
                var session = prepare(water, type, 30, aspect, 2);
                var lens = Projection.perspective(30, aspect, true);
                Pose previous = session.frame(0);
                assertFramed(lens, previous, water.live);
                int validations = water.validations;
                for (int tick = 1; tick <= 80; tick++) {
                    water.live = ANCHOR.add(new Vec(0, -.05 * Math.min(tick, 80 - tick), 0));
                    session.tick(tick * TICK);
                    Pose view = session.frame(tick * TICK);
                    assertFramed(lens, view, water.live);
                    assertEquals(previous.position(), water.from, type.name());
                    assertTrue(Math.abs(view.pitch() - previous.pitch()) < 1, type.name());
                    previous = view;
                }
                assertEquals(1, session.take());
                assertEquals(validations, water.validations, "Replanning the whole path on each frame");
            }
        }
    }

    @Test void theFirstFrameUsesTheCheckedPathAndDoesNotAccumulateDrift() {
        var water = new Water();
        var session = prepare(water, Shot.Type.STILL, 30, .5, 2);
        water.live = ANCHOR.add(new Vec(1.25, -1.5, 0));
        Pose first = session.frame(TICK);
        assertFramed(Projection.perspective(30, .5, true), first, water.live);
        assertEquals(water.path.sample(0), first);
        assertEquals(water.path.focus(0), session.focus());
        assertEquals(first, session.frame(2 * TICK));
        assertEquals(1, session.take());
    }

    @Test void crossingTheNearSideOfARevealDoesNotWhipTheCameraBackAndForth() {
        var water = new Water();
        var session = prepare(water, Shot.Type.REVEAL, 110, WIDE, 6);
        var lens = Projection.perspective(110, WIDE, true);
        Pose previous = session.frame(0);
        Vec arm = previous.position().subtract(ANCHOR);
        Vec across = new Vec(arm.x(), 0, arm.z()).rotateY(-45).scale(1 / Math.hypot(arm.x(), arm.z()));
        for (int tick = 1; tick <= 40; tick++) {
            water.live = ANCHOR.add(across.scale(.05 * tick));
            Pose view = session.frame(tick * TICK);
            assertFramed(lens, view, water.live);
            assertTrue(view.position().distance(previous.position()) < .08);
            assertTrue(Math.abs(Math.IEEEremainder(view.yaw() - previous.yaw(), 360)) < 2.5);
            previous = view;
        }
        assertEquals(1, session.take());
    }

    @Test void resizeFadeKeepsFollowingTheBodyUntilTheCoveredCut() {
        var water = new Water();
        var config = new CinematicConfig();
        config.shots = EnumSet.of(Shot.Type.PORTRAIT);
        config.transition = CinematicConfig.Transition.FADE;
        var session = new CinematicSession(ANCHOR, new Pose(ANCHOR, 0, 0), 0, config, water, new Random(2));
        session.viewport(70, WIDE, true, .36, 1.26);
        session.tick(0);
        assertNotNull(session.frame(0));
        water.live = ANCHOR.add(new Vec(0, -1, 0));
        Pose before = session.frame(TICK);
        session.viewport(30, .5, true, .36, 1.26);
        for (int tick = 2; tick <= 8; tick++) {
            Pose outgoing = session.frame(tick * TICK);
            assertNotNull(outgoing);
            assertEquals(1, session.take());
            assertEquals(before.pitch(), outgoing.pitch(), 1);
            before = outgoing;
        }
        assertEquals(1, session.fadeOpacity());
        session.coveredFrame();
        assertFramed(Projection.perspective(30, .5, true), session.frame(9 * TICK), water.live);
        assertEquals(2, session.take());
        assertEquals(1, session.fadeOpacity());
    }

    @Test void aHeldFrameRequiresAVisibleBodyWithoutMovingTheCamera() {
        var water = new Water();
        var session = prepare(water, Shot.Type.PORTRAIT, 30, .5, 2);
        Pose first = session.frame(0);
        session.beginCapture(TICK);
        water.live = ANCHOR.add(new Vec(0, -1, 0));
        assertEquals(first, session.frame(2 * TICK));
        session.endCapture(3 * TICK);
        assertFramed(Projection.perspective(30, .5, true), session.frame(4 * TICK), water.live);
        assertEquals(1, session.take());
        session.beginCapture(5 * TICK);
        water.live = ANCHOR.add(new Vec(0, -1.2, 0));
        water.blocked = water.live.add(new Vec(0, -.9, 0));
        assertNull(session.frame(6 * TICK));
        assertTrue(session.ended());
    }

    @Test void aCorrectionCannotCrossABlockedSweep() {
        var water = new Water();
        var session = prepare(water, Shot.Type.STILL, 70, WIDE, 2);
        Pose first = session.frame(0);
        water.live = ANCHOR.add(new Vec(1.5, 0, 0));
        water.obstructed = true;
        assertNull(session.frame(TICK));
        assertEquals(first.position(), water.from);
        assertTrue(session.ended());
        assertEquals(first, session.current());
    }
}
