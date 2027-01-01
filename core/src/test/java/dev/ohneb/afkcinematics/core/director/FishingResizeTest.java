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
        boolean blocked, tightClearance;
        double limit = 32, longestSweep;
        Vec hidden;
        int blockedAttempts;
        @Override public boolean clear(Vec from, Vec to, double margin) {
            longestSweep = Math.max(longestSweep, from.distance(to));
            if (blocked) blockedAttempts++;
            return !blocked && to.length() + margin <= limit && (!tightClearance || margin == 0 || to.length() < 1.25);
        }
        @Override public boolean visible(Vec from, Vec to, double margin) { return !to.equals(hidden); }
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

    private static CinematicSession twoAngles(Geometry world, CinematicConfig.Transition transition) {
        return twoAngles(world, transition, 2);
    }

    private static CinematicSession twoAngles(Geometry world, CinematicConfig.Transition transition, int seed) {
        var moving = new MovingGeometry(world, PLAYER, 0);
        moving.framing(Scene.Kind.FISHING, true);
        moving.course(0);
        var config = new CinematicConfig();
        config.shots = EnumSet.of(Shot.Type.ANGLER, Shot.Type.CAST_LINE);
        config.transition = transition;
        config.letterbox = true;
        var session = new CinematicSession(PLAYER, new Pose(PLAYER, 0, 0), 0, config, moving,
            new Random(seed), Scene.Kind.FISHING, FLOAT);
        session.viewport(70, WIDE, true, .6, 1.3);
        for (int tick = 0; tick <= 2; tick++) {
            session.tick(tick * TICK);
            session.frame(tick * TICK);
        }
        assertEquals(Shot.Type.ANGLER, session.type());
        return session;
    }

    @Test void anImmediateResizeBetweenTicksDoesNotConsumeNext() {
        var session = twoAngles(shore, CinematicConfig.Transition.CUT);
        session.nextShot();
        session.viewport(70, NARROW, true, .6, 1.3);
        assertFramed(session.frame(2 * TICK + 1), NARROW, FLOAT);
        for (int tick = 3; tick < 15; tick++) {
            session.tick(tick * TICK);
            assertFramed(session.frame(tick * TICK), NARROW, FLOAT);
        }
        assertEquals(Shot.Type.CAST_LINE, session.type());
    }

    private static Shore narrowBank() {
        return new Shore() {
            @Override public boolean clear(Vec from, Vec to, double margin) {
                return !blocked && Math.max(Math.abs(from.x()), Math.abs(to.x())) + margin < 8;
            }
        };
    }

    private static Shore rearWall() {
        return new Shore() {
            @Override public boolean clear(Vec from, Vec to, double margin) {
                return !blocked && Math.min(from.z(), to.z()) - margin > -5;
            }
        };
    }

    @Test void aBlockedShoulderViewKeepsTheSameCorrectionAndQueuesNext() {
        var baseline = twoAngles(rearWall(), CinematicConfig.Transition.CUT, 3);
        baseline.viewport(70, NARROW, true, .6, 1.3);
        Pose correction = baseline.frame(2 * TICK + 1);
        assertFramed(correction, NARROW, FLOAT);

        var session = twoAngles(rearWall(), CinematicConfig.Transition.CUT, 3);
        session.nextShot();
        session.viewport(70, NARROW, true, .6, 1.3);
        assertEquals(correction, session.frame(2 * TICK + 1));
        assertEquals(2, session.take());
        assertEquals(Shot.Type.ANGLER, session.type());
        for (int tick = 3; tick <= 5; tick++) {
            session.tick(tick * TICK);
            assertFramed(session.frame(tick * TICK), NARROW, FLOAT);
        }
        assertEquals(3, session.take());
        assertEquals(Shot.Type.CAST_LINE, session.type());
    }

    @Test void nextFindsAnAlternateShoulderWhenTheRearWallAndBothBanksBlockTheFirstPair() {
        var bank = narrowBank();
        var wall = rearWall();
        var corner = new Shore() {
            @Override public boolean clear(Vec from, Vec to, double margin) {
                return bank.clear(from, to, margin) && wall.clear(from, to, margin);
            }
        };
        // Resize before planning, during either partial pass, or at the handoff.
        for (int resize = 2; resize <= 5; resize++) {
            var session = twoAngles(corner, CinematicConfig.Transition.CUT, 3);
            session.nextShot();
            for (int tick = 3; tick <= resize; tick++) {
                session.tick(tick * TICK);
                if (tick < resize) assertNotNull(session.frame(tick * TICK));
            }
            session.viewport(70, NARROW, true, .6, 1.3);
            assertFramed(session.frame(resize * TICK + 1), NARROW, FLOAT);
            assertEquals(2, session.take());
            assertEquals(Shot.Type.CAST_LINE, session.type());
        }
    }

    @Test void aRejectedPartialPlanCountsTowardsTheFourCurveLimit() {
        var bank = new Shore() {
            int paths, points;
            @Override public boolean valid(Shot shot, Vec entry, Vec... targets) {
                paths++;
                return false;
            }
            @Override public boolean clear(Vec from, Vec to, double margin) {
                assertEquals(from, to);
                points++;
                return !blocked;
            }
        };
        var config = new CinematicConfig();
        config.shots = EnumSet.of(Shot.Type.ANGLER, Shot.Type.CAST_LINE);
        var lens = Projection.perspective(70, NARROW, true);
        for (boolean blocked : new boolean[]{false, true}) {
            bank.blocked = blocked;
            for (int spent = 0; spent <= 1; spent++) {
                var search = new FishingSearch(PLAYER, FLOAT, config, new ShotHistory(), new Random(3));
                bank.paths = spent;
                bank.points = 0;
                assertNull(search.recover(Shot.Type.CAST_LINE, Shot.Type.ANGLER, bank, lens, spent));
                assertEquals(blocked ? 2 : 4, bank.paths);
                assertTrue(bank.points <= (blocked ? 11 : 4));
            }
        }
    }

    @Test void nextCanEscapeAConstrictedBankBeforeTheFirstPlanningTick() {
        var session = twoAngles(narrowBank(), CinematicConfig.Transition.CUT);
        session.nextShot();
        session.viewport(70, NARROW, true, .6, 1.3);
        assertFramed(session.frame(2 * TICK + 1), NARROW, FLOAT);
        assertEquals(2, session.take());
        assertEquals(Shot.Type.CAST_LINE, session.type());
    }

    @Test void aResizeCanUseAnEnabledShoulderWhenNeitherBankFits() {
        var session = twoAngles(narrowBank(), CinematicConfig.Transition.CUT);
        session.viewport(70, NARROW, true, .6, 1.3);
        assertFramed(session.frame(2 * TICK + 1), NARROW, FLOAT);
        assertEquals(Shot.Type.CAST_LINE, session.type());
        assertEquals(2, session.take());
    }

    @Test void theThirdFishingStyleCanSatisfyNextWithoutASecondCut() {
        for (boolean manual : new boolean[]{true, false}) {
            for (int seed : new int[]{1, 4}) {
                var bank = new Shore() {
                    @Override public boolean clear(Vec from, Vec to, double margin) {
                        boolean narrow = Math.max(Math.abs(from.x()), Math.abs(to.x())) + margin < 8;
                        return narrow && (seed == 1 ? Math.min(from.z(), to.z()) - margin > -3
                            : Math.max(from.z(), to.z()) + margin < 9);
                    }
                };
                var moving = new MovingGeometry(bank, PLAYER, 0);
                moving.framing(Scene.Kind.FISHING, true);
                if (manual) moving.course(0);
                var session = new CinematicSession(PLAYER, new Pose(PLAYER, 0, 0), 0,
                    new CinematicConfig(), moving, new Random(seed), Scene.Kind.FISHING, FLOAT);
                session.viewport(70, WIDE, true, .6, 1.3);
                for (int tick = 0; tick <= 2; tick++) session.tick(tick * TICK);
                Pose first = session.frame(2 * TICK);
                assertEquals(Shot.Type.ANGLER, session.type());
                moving.style(session.type());
                assertNotNull(moving.apply(first, session.focus(), session.take(), false, FLOAT));
                session.nextShot();
                session.viewport(70, NARROW, true, .6, 1.3);
                for (int tick = 2; tick <= 12; tick++) {
                    long now = tick * TICK + 1;
                    if (tick > 2) session.tick(now);
                    assertTrue(moving.follow(PLAYER, now, false, true));
                    Pose local = session.frame(now);
                    moving.style(session.type());
                    assertFramed(moving.apply(local, session.focus(), session.take(), false, FLOAT), NARROW, FLOAT);
                    assertEquals(seed == 1 ? Shot.Type.FLOAT : Shot.Type.CAST_LINE, session.type());
                    assertEquals(2, session.take());
                }
            }
        }
    }

    @Test void anOrdinaryResizeChecksAtMostTwoCompleteCurves() {
        var bank = new Shore() {
            int paths;
            @Override public boolean valid(Shot shot, Vec entry, Vec... targets) {
                paths++;
                return false;
            }
        };
        var search = new FishingSearch(PLAYER, FLOAT, new CinematicConfig(), new ShotHistory(), new Random(2));
        var lens = Projection.perspective(70, NARROW, true);
        assertNull(search.recover(Shot.Type.ANGLER, null, bank, lens, 0));
        assertEquals(2, bank.paths);
    }

    @Test void anUnfinishedNextSearchCanRescueTheCastAfterAResize() {
        for (boolean blocked : new boolean[]{false, true}) {
            var bank = narrowBank();
            var session = twoAngles(bank, CinematicConfig.Transition.CUT);
            session.nextShot();
            session.tick(3 * TICK);
            assertNotNull(session.frame(3 * TICK));
            session.tick(4 * TICK); // Four of the six shoulder views have been compared.
            assertEquals(Shot.Type.ANGLER, session.type());
            session.viewport(70, NARROW, true, .6, 1.3);
            bank.blocked = blocked;
            Pose pose = session.frame(4 * TICK);
            if (blocked) {
                assertNull(pose, "The partial result bypassed cut-time terrain validation");
                assertTrue(session.ended());
                assertEquals(1, session.take());
            } else {
                assertFramed(pose, NARROW, FLOAT);
                assertEquals(2, session.take());
                assertEquals(Shot.Type.CAST_LINE, session.type());
            }
        }
    }

    @Test void aDueNextShotTakesPrecedenceOverRepairingTheOutgoingView() {
        for (var transition : CinematicConfig.Transition.values()) {
            var session = twoAngles(narrowBank(), transition);
            session.nextShot();
            for (int tick = 3; tick <= 5; tick++) {
                long time = tick * TICK;
                session.tick(time);
                if (tick == 5) session.viewport(70, NARROW, true, .6, 1.3);
                session.frame(time);
            }
            if (transition == CinematicConfig.Transition.FADE) {
                for (int tick = 6; tick <= 11; tick++) {
                    session.tick(tick * TICK);
                    assertNotNull(session.frame(tick * TICK));
                    assertEquals(Shot.Type.ANGLER, session.type());
                }
                assertEquals(1, session.fadeOpacity());
                session.coveredFrame();
                assertFramed(session.frame(12 * TICK), NARROW, FLOAT);
                assertEquals(1, session.fadeOpacity());
                session.coveredFrame();
                assertFramed(session.frame(18 * TICK), NARROW, FLOAT);
                assertEquals(0, session.fadeOpacity());
            }
            assertFalse(session.ended());
            assertEquals(2, session.take());
            assertEquals(Shot.Type.CAST_LINE, session.type());
            assertFramed(session.current(), NARROW, FLOAT);
        }
    }

    @Test void firstFrameFitsTheLiveViewportEvenIfThePlanWasWide() {
        var session = prepare(CinematicConfig.Transition.CUT);
        session.viewport(70, NARROW, true, .6, 1.3);
        assertFramed(session.frame(3 * TICK), NARROW, FLOAT);
        assertEquals(1, session.take());
        assertTrue(session.fishingView());
    }

    @Test void longCastsCanUseTheNextAngleWhenTheFirstPairCannotFit() {
        checkNarrowCut(Shot.Type.ANGLER, 0, 23.5, 30, 0);
        checkNarrowCut(Shot.Type.CAST_LINE, 0, 23.5, 30, 0);
    }

    @Test void theWorldAlignedBodyStillFitsAfterRotatingTheCourse() {
        checkNarrowCut(Shot.Type.CAST_LINE, 20, 16, 70, 200);
    }

    private void checkNarrowCut(Shot.Type style, int seed, double range, int fov, double heading) {
        var config = new CinematicConfig();
        config.shots = EnumSet.of(style);
        config.transition = CinematicConfig.Transition.CUT;
        config.letterbox = true;
        config.customFov = fov;
        config.useGameFov = false;
        Vec hook = new Vec(0, -1.05, range).rotateY(45);
        var moving = new MovingGeometry(shore, PLAYER, 0);
        moving.framing(Scene.Kind.FISHING, true);
        moving.course(heading);
        var session = new CinematicSession(PLAYER, new Pose(PLAYER, 0, 0), 0, config, moving,
            new Random(seed), Scene.Kind.FISHING, hook);
        session.viewport(fov, WIDE, true, .6, 1.3);
        for (int tick = 0; tick < 3; tick++) session.tick(tick * TICK);
        session.viewport(fov, NARROW, true, .6, 1.3);
        var lens = Projection.perspective(fov, NARROW, true);
        for (int step = 0; step < 10; step++) {
            long now = 3 * TICK + step * 1_000_000_000L;
            assertTrue(moving.follow(PLAYER, now, false, true));
            Vec live = hook.add(new Vec(0, -.12 * Math.abs(Math.sin(step)), 0));
            session.fishing(live);
            var local = session.frame(now);
            var view = moving.apply(local, session.focus(), session.take(), false, live);
            assertNotNull(view, style.name());
            assertEquals(1, session.take());
            assertTrue(lens.fits(view, PLAYER, .36, 1.26, .98));
            assertTrue(lens.fits(view, live.rotateY(heading), .16, .16, .98));
        }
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

    @Test void manualFishingKeepsAClearCastWhenOnlyTheExtraTravelMarginIsBlocked() {
        rig.course(32);
        var session = prepare(CinematicConfig.Transition.CUT);
        session.viewport(70, NARROW, true, .6, 1.3);
        shore.tightClearance = true;
        for (int tick = 3; tick <= 15; tick++) {
            assertTrue(rig.follow(PLAYER, tick * TICK, false, true));
            Pose local = session.frame(tick * TICK);
            assertFramed(local, NARROW, FLOAT);
            rig.style(session.type());
            Pose world = rig.apply(local, session.focus(), session.take(), false, FLOAT);
            assertFramed(world, NARROW, FLOAT.rotateY(32));
            assertEquals(1, rig.cuts());
        }
    }

    @Test void aMovingAnglerKeepsTheFloatWhenTheFilteredCameraWouldPassBetweenThem() {
        rig.framing(Scene.Kind.FISHING, true);
        Vec aim = PLAYER.lerp(FLOAT, .45);
        var local = Pose.lookingAt(new Vec(8, 1, 4), aim);
        assertFramed(rig.apply(local, aim, 1, false, FLOAT), WIDE, FLOAT);
        Vec angler = new Vec(7.5, 0, 0);
        assertTrue(rig.follow(angler, 1_000_000L, false, true));
        var world = rig.apply(local, aim, 1, false, FLOAT);
        assertNotNull(world);
        var relative = new Pose(world.position().subtract(angler), world.yaw(), world.pitch());
        assertFramed(relative, WIDE, FLOAT);
        assertEquals(1, rig.cuts());
        assertEquals(angler.length(), shore.longestSweep, 1e-10);
    }

    @Test void aShorterManualArmMustStillFitBothSubjects() {
        rig.framing(Scene.Kind.FISHING, true);
        rig.course(0);
        Vec aim = PLAYER.lerp(FLOAT, .45);
        var local = Pose.lookingAt(new Vec(9, 1, 4), aim);
        shore.limit = 8.5;
        Pose shorter = rig.apply(local, aim, 1, false, FLOAT);
        assertFramed(shorter, WIDE, FLOAT);
        assertTrue(shorter.position().length() < shore.limit);
        shore.limit = 32;
        assertTrue(rig.follow(PLAYER, TICK, false, true));
        Pose widening = rig.apply(local, aim, 1, false, FLOAT);
        assertFramed(widening, WIDE, FLOAT);
        assertTrue(widening.position().distance(shorter.position()) <= .1001);
        shore.limit = 1.5;
        assertNull(rig.apply(local, aim, 2, false, FLOAT));
        assertEquals(1, rig.cuts());
    }

    @Test void aHoldStillChecksTheWorldSightlineToTheLiveHook() {
        rig.framing(Scene.Kind.FISHING, true);
        rig.course(32);
        Vec aim = PLAYER.lerp(FLOAT, .45);
        var local = Pose.lookingAt(new Vec(8, 1, 4), aim);
        var first = rig.apply(local, aim, 1, false, FLOAT);
        assertFramed(first, WIDE, FLOAT.rotateY(32));
        rig.viewport(30, NARROW, true, .6, 1.3);
        assertEquals(first, rig.apply(local, aim, 1, true, FLOAT));
        Vec drift = FLOAT.add(new Vec(.1, 0, 0));
        shore.hidden = drift.rotateY(32);
        assertNull(rig.apply(local, aim, 1, true, drift));
    }

    private Pose applied(CinematicSession session, int tick) {
        assertTrue(rig.follow(PLAYER, tick * TICK, false, true));
        Pose local = session.frame(tick * TICK);
        return rig.apply(local, session.focus(), session.take(), session.capturing(), FLOAT);
    }

    @Test void aResizeNeverSkipsEitherOpaqueFrame() {
        var session = prepare(CinematicConfig.Transition.FADE);
        assertNotNull(applied(session, 3));
        session.viewport(70, NARROW, true, .6, 1.3);
        for (int tick = 4; tick <= 12; tick++) {
            assertNotNull(applied(session, tick));
            assertEquals(1, session.take());
        }
        assertEquals(1, session.fadeOpacity());
        session.coveredFrame();
        assertFramed(applied(session, 13), NARROW, FLOAT);
        assertEquals(2, session.take());
        assertFramed(applied(session, 19), NARROW, FLOAT);
        assertEquals(1, session.fadeOpacity());
        session.coveredFrame();
        assertFramed(applied(session, 25), NARROW, FLOAT);
        assertEquals(0, session.fadeOpacity());
    }

    @Test void aBlockedCorrectionCannotReplaceTheLastAppliedView() {
        var session = prepare(CinematicConfig.Transition.CUT);
        var first = session.frame(3 * TICK);
        shore.blocked = true;
        session.viewport(70, NARROW, true, .6, 1.3);
        assertNull(session.frame(4 * TICK));
        assertEquals(6, shore.blockedAttempts, "Check only the opening point of each blocked bank angle");
        assertEquals(0, shore.longestSweep, 1e-10);
        assertEquals(first, session.current());
        assertEquals(1, session.take());
        assertTrue(session.ended());
    }
}
