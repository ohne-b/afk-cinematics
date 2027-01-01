package dev.ohneb.afkcinematics.core.travel;

import dev.ohneb.afkcinematics.core.Geometry;
import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Projection;
import dev.ohneb.afkcinematics.core.Scene;
import dev.ohneb.afkcinematics.core.Shot;
import dev.ohneb.afkcinematics.core.Vec;
import dev.ohneb.afkcinematics.core.config.CinematicConfig;
import dev.ohneb.afkcinematics.core.director.CinematicSession;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.Random;

import static dev.ohneb.afkcinematics.core.GeometryFixtures.OPEN;
import static org.junit.jupiter.api.Assertions.*;

class TravelZoomTest {
    private static final double ASPECT = 16.0 / 9;
    private static final Vec CENTER = new Vec(0, -.27, 0);

    @Test void zoomingDuringALongEscortKeepsThePlayersFeetInTheWorldLens() {
        for (double reserve : new double[]{1, .85}) {
            var rig = escort(OPEN);
            var session = longEscort(rig);
            Pose previous = null;
            for (int tick = 0; tick <= 240; tick++) {
                long now = tick * 50_000_000L;
                double fov = tick >= 20 && tick < 219 ? 30 : 70;
                session.viewport(fov * reserve, ASPECT, true, .36, 1.26);
                session.tick(now);
                assertTrue(rig.follow(Vec.ZERO, now, false, true));
                Pose local = session.frame(now);
                rig.style(session.type());
                Pose view = rig.apply(local, session.focus(), session.take(), false);
                rig.worldLens(fov);
                assertNotNull(view);
                assertTrue(Projection.perspective(fov, ASPECT, true).fits(view, CENTER, .3, .9, 1),
                    "Body cropped at tick " + tick);
                assertEquals(1, session.take());
                assertEquals(tick < 20 ? 1 : 2, rig.cuts());
                if (tick > 20 && tick < 219) assertEquals(previous, view);
                if (tick > 219) assertTrue(view.position().distance(previous.position()) <= .300001);
                previous = view;
            }
        }
    }

    @Test void aGradualZoomDoesNotKeepCuttingAsTheFrontViewSettles() {
        for (int fps : new int[]{10, 30, 120}) {
            var rig = escort(OPEN);
            rig.style(Shot.Type.LEAD);
            Vec focus = new Vec(0, .2, .75);
            Pose local = Pose.lookingAt(new Vec(0, .975, -6.5).rotateY(155), focus);
            for (int frame = 0; frame <= 3 * fps; frame++) {
                double time = (double)frame / fps;
                double fov = 70 - 40 * Math.clamp(time - 1, 0, 1);
                rig.viewport(fov * .85, ASPECT, true, .36, 1.26);
                Vec player = new Vec(0, 0, 5.6 * time);
                assertTrue(rig.follow(player, Math.round(time * 1e9), false, true));
                Pose view = rig.apply(local, focus, 1, false);
                rig.worldLens(fov);
                assertTrue(Projection.perspective(fov, ASPECT, true).fits(view, player.add(CENTER), .3, .9, 1));
            }
            assertEquals(2, rig.cuts());
        }
    }

    @Test void aCornerZoomUsesTheAvailableReachBetweenTheWalls() {
        for (double left : new double[]{10, 9.5, 9, 8.5, 8, 7.25, 5.75}) {
            for (boolean gradual : new boolean[]{false, true}) zoomInCorner(left, 4, gradual, .85);
        }
    }

    @Test void aShortArmFramesThePhysicalBodyWhenThePaddedBoxCannotFit() {
        for (double back : new double[]{2, 4}) {
            for (double reserve : new double[]{1, .85}) {
                for (boolean gradual : new boolean[]{false, true}) zoomInCorner(5, back, gradual, reserve);
            }
        }
    }

    @Test void aTightZoomFollowsChangesInHeightAndReleasesItsPitchSmoothly() {
        releaseZoom(false);
    }

    @Test void crouchingOnZoomReleaseDoesNotSnapThePitchOnTheNextFrame() {
        releaseZoom(true);
    }

    private static void releaseZoom(boolean crouchOnRelease) {
        var rig = escort(new Corner(5, 2));
        Pose local = new Pose(new Vec(5.2, .325, -.2), 0, 0);
        Pose previous = null;
        for (int tick = 0; tick <= 180; tick++) {
            boolean crouched = crouchOnRelease ? tick >= 120 : tick >= 50 && tick < 90;
            double height = crouched ? 1.5 : 1.8;
            Vec subject = new Vec(0, .65 * height - 1.17, 0);
            Vec center = new Vec(0, height / 2 - 1.17, 0);
            double fov = tick < 20 || tick >= 120 ? 70 : 30;
            rig.viewport(fov * .85, ASPECT, true, .36, height * .7);
            assertTrue(rig.follow(subject, tick * 50_000_000L, false, true));
            int cuts = rig.cuts();
            Pose view = rig.apply(local, new Vec(0, .15, .6), 1, false);
            rig.worldLens(fov);
            assertNotNull(view);
            var lens = Projection.perspective(fov, ASPECT, true);
            assertTrue(lens.fits(view, center, .3, height / 2, 1), "Cropped at tick " + tick);
            // Standing back up can request a longer arm. Zooming out needs no new cut.
            if (tick != 0 && tick != 20 && tick != 90) assertEquals(cuts, rig.cuts());
            if (tick == 120) assertTrue(view.pitch() <= previous.pitch(), "Zoom release dipped toward the feet");
            if (tick >= 120) assertTrue(Math.abs(view.pitch() - previous.pitch()) < 2);
            previous = view;
        }
    }

    @Test void aPlayerTooTallForTheLensRetainsTheTopOfTheHead() {
        var rig = escort(new Corner(5, 2));
        Pose local = new Pose(new Vec(5.2, .325, -.2), 0, 0);
        for (int tick = 0; tick < 60; tick++) {
            double fov = tick < 20 ? 70 : 30;
            rig.viewport(fov, ASPECT, true, .36, 2.4 * .7);
            assertTrue(rig.follow(Vec.ZERO, tick * 50_000_000L, false, true));
            Pose view = rig.apply(local, Vec.ZERO, 1, false);
            rig.worldLens(fov);
            assertNotNull(view);
            var lens = Projection.perspective(fov, ASPECT, true);
            assertTrue(lens.fits(view, new Vec(0, .35 * 2.4, 0), 0, 0, 1));
        }
    }

    @Test void aSecondZoomCanMoveBehindThePlayerAfterLeavingTheCorner() {
        walkOut(50);
    }

    @Test void aZoomAlreadyAtFullStrengthRecoversOnceThereIsSpaceBehindThePlayer() {
        walkOut(30);
    }

    private static void walkOut(int firstFov) {
        var corner = new Corner(5, 2);
        var rig = escort(corner);
        var session = longEscort(rig);
        Pose previous = null;
        int work = 0;
        for (int tick = 0; tick < 219; tick++) {
            long now = tick * 50_000_000L;
            double fov = tick < 20 ? 70 : tick < 90 ? firstFov : 30;
            Vec player = new Vec(0, 0, Math.clamp(tick - 40, 0, 40) * .2);
            session.viewport(fov * .85, ASPECT, true, .36, 1.26);
            session.tick(now);
            assertTrue(rig.follow(player, now, false, true));
            Pose local = session.frame(now);
            if (tick == 0 && local == null) continue;
            rig.style(session.type());
            int cuts = rig.cuts();
            corner.queries = 0;
            Pose view = rig.apply(local, session.focus(), session.take(), false);
            work += corner.queries;
            rig.worldLens(fov);
            assertNotNull(view);
            Vec from = cuts == rig.cuts() ? previous.position() : view.position();
            assertTrue(corner.clear(from, view.position()));
            assertTrue(corner.visible(view.position(), player));
            assertTrue(corner.visible(view.position(), player.add(new Vec(0, -.65, 0))));
            if (tick >= 80) {
                var lens = Projection.perspective(fov, ASPECT, true);
                assertTrue(lens.fits(view, player.add(CENTER), .3, .9, 1), "Cropped at tick " + tick);
            }
            assertEquals(1, session.take());
            previous = view;
        }
        assertEquals(3, rig.cuts());
        assertTrue(work < 4_000, "Repeated geometry searches after leaving the corner");
    }

    private static final class Corner implements Geometry {
        private final double left, back;
        int queries;

        Corner(double left, double back) {
            this.left = left;
            this.back = back;
        }

        private boolean inside(Vec p, double margin) {
            return p.x() > -left + margin && p.x() < 5 - margin
                && p.z() > -back + margin && p.y() > -1.17 + margin;
        }

        public boolean clear(Vec from, Vec to, double margin) {
            queries++;
            return inside(from, .25 + margin) && inside(to, .25 + margin);
        }

        public boolean visible(Vec from, Vec to, double margin) {
            queries++;
            return inside(from, margin) && inside(to, margin);
        }
    }

    private static void zoomInCorner(double left, double back, boolean gradual, double reserve) {
        var corner = new Corner(left, back);
        var rig = escort(corner);
        var session = longEscort(rig);
        Pose previous = null;
        int work = 0;
        for (int tick = 0; tick < 219; tick++) {
            long now = tick * 50_000_000L;
            double fov = gradual ? 70 - Math.clamp(tick - 20, 0, 40) : tick < 20 ? 70 : 30;
            session.viewport(fov * reserve, ASPECT, true, .36, 1.26);
            session.tick(now);
            assertTrue(rig.follow(Vec.ZERO, now, false, true));
            Pose local = session.frame(now);
            if (tick == 0 && local == null) continue;
            rig.style(session.type());
            int cuts = rig.cuts();
            corner.queries = 0;
            Pose view = rig.apply(local, session.focus(), session.take(), false);
            work += corner.queries;
            rig.worldLens(fov);
            assertNotNull(view);
            Vec from = cuts == rig.cuts() ? previous.position() : view.position();
            assertTrue(corner.clear(from, view.position()));
            assertTrue(corner.visible(view.position(), Vec.ZERO));
            assertTrue(Projection.perspective(fov, ASPECT, true).fits(view, CENTER, .3, .9, 1),
                "Cropped at tick " + tick + " with left wall at " + -left);
            if (fov == 30 && left > 5) assertTrue(view.position().x() < 0);
            if (fov == 30 && left >= 8.5) {
                Pose centered = Pose.lookingAt(view.position(), Vec.ZERO);
                assertTrue(rig.projection().fits(centered, Vec.ZERO, .6, 1.26, .92));
            }
            assertEquals(1, session.take());
            previous = view;
        }
        assertEquals(2, rig.cuts());
        assertTrue(work < 3_500, "Repeated geometry searches in a stationary corner");
    }

    @Test void aLaunchKeepsTheGliderInShotWhileTheExpiredPanTracksThroughAZoomAndTurn() {
        for (double reserve : new double[]{.85, 1}) {
            var rig = new MovingGeometry(OPEN, Vec.ZERO, 0);
            rig.framing(Scene.Kind.FLIGHT, true);
            rig.course(0);
            var config = new CinematicConfig();
            config.letterbox = true;
            config.shots = EnumSet.of(Shot.Type.PASS_BY);
            var session = new CinematicSession(Vec.ZERO, new Pose(Vec.ZERO, 0, 0), 0,
                config, rig, new Random(3), Scene.Kind.FLIGHT);
            Vec rider = Vec.ZERO;
            int take = 0;
            Pose beforeZoom = null;
            for (int tick = 0; tick <= 120; tick++) {
                long now = tick * 50_000_000L;
                double fov = tick < 20 ? 70 : 30;
                session.viewport(fov * reserve, .5, true, .36, .42);
                session.tick(now);
                double bearing = -4.5 * Math.clamp(tick - 20, 0, 20);
                Vec forward = new Vec(0, 0, 1).rotateY(bearing);
                if (tick > 0) rider = rider.add(forward.scale(35.0 / 20));
                rig.course(bearing);
                assertTrue(rig.follow(rider, now, false, false));
                if (session.showing() && rig.needsReframe(Scene.Kind.FLIGHT)) session.handoffSoon(now);
                Pose local = session.frame(now);
                rig.style(session.type());
                Pose view = rig.apply(local, session.focus(), session.take(), false);
                rig.worldLens(fov);
                assertNotNull(view);
                if (tick == 19) {
                    take = session.take();
                    assertTrue(take > 1, "The prepared successor never took over");
                    beforeZoom = view;
                }
                if (tick == 20) {
                    // The course is still straight on the first frame with the narrower lens.
                    double turn = Math.IEEEremainder(view.yaw() - beforeZoom.yaw(), 360);
                    assertTrue(Math.abs(turn) < 1, "Zoom snapped the tracking pan by " + turn + " degrees");
                }
                if (tick >= 20) assertEquals(take, session.take());
                assertTrue(rig.projection().fits(view, rider, .6, 1, 1), "Body cropped at tick " + tick);
                var lens = Projection.perspective(fov, .5, true);
                Vec half = forward.scale(.9);
                assertTrue(lens.fits(view, rider.add(half), 0, 0, 1), "Head cropped at tick " + tick);
                assertTrue(lens.fits(view, rider.subtract(half), 0, 0, 1), "Feet cropped at tick " + tick);
            }
        }
    }

    @Test void zoomDuringAHoldWaitsForReleaseAndValidatesTheWiderEye() {
        var world = new Geometry() {
            public boolean clear(Vec from, Vec to, double margin) { return to.x() < 6; }
            public boolean visible(Vec from, Vec to, double margin) { return from.z() < 1; }
        };
        var rig = escort(world);
        Pose local = Pose.lookingAt(new Vec(5.2, .325, 0), Vec.ZERO);
        Pose initial = rig.apply(local, Vec.ZERO, 1, false);
        assertEquals(local.position(), initial.position());
        rig.worldLens(30);
        rig.viewport(70, ASPECT, true, .36, 1.26);
        assertTrue(rig.follow(Vec.ZERO, 50_000_000L, true, true));
        assertEquals(initial, rig.apply(local, Vec.ZERO, 1, true));
        assertTrue(rig.follow(Vec.ZERO, 100_000_000L, false, true));
        Pose view = rig.apply(local, Vec.ZERO, 1, false);
        assertNotNull(view);
        assertEquals(2, rig.cuts());
        assertTrue(world.clear(view.position(), view.position()));
        assertTrue(world.visible(view.position(), Vec.ZERO));
        assertTrue(rig.projection().fits(view, CENTER, .3, .9, 1));
    }

    private static CinematicSession longEscort(MovingGeometry rig) {
        var config = new CinematicConfig();
        config.letterbox = true;
        config.pace = CinematicConfig.Pace.LONG;
        config.shots = EnumSet.of(Shot.Type.LOW_ESCORT);
        return new CinematicSession(Vec.ZERO, new Pose(Vec.ZERO, 0, 0), 0,
            config, rig, new Random(2), Scene.Kind.FOLLOW);
    }

    private static MovingGeometry escort(Geometry world) {
        var rig = new MovingGeometry(world, Vec.ZERO, 0);
        rig.framing(Scene.Kind.FOLLOW, true);
        rig.course(0);
        rig.viewport(70, ASPECT, true, .36, 1.26);
        rig.style(Shot.Type.LOW_ESCORT);
        return rig;
    }
}
