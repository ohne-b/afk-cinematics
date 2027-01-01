package dev.ohneb.afkcinematics.core.director;

import dev.ohneb.afkcinematics.core.Geometry;
import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Projection;
import dev.ohneb.afkcinematics.core.Scene;
import dev.ohneb.afkcinematics.core.Shot;
import dev.ohneb.afkcinematics.core.Vec;
import dev.ohneb.afkcinematics.core.config.CinematicConfig;
import dev.ohneb.afkcinematics.core.config.CinematicConfig.Motion;
import dev.ohneb.afkcinematics.core.travel.MovingGeometry;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class TravelFramingTest {
    private static class World implements Geometry {
        public boolean clear(Vec from, Vec to, double margin) { return true; }
        public boolean visible(Vec from, Vec to, double margin) { return true; }
    }

    private static TravelSearch search(Scene.Kind kind, Shot.Type type) {
        return search(kind, type, 30, Motion.GENTLE);
    }

    private static TravelSearch search(Scene.Kind kind, Shot.Type type, int fov, Motion motion) {
        var config = new CinematicConfig();
        config.motion = motion;
        config.letterbox = true;
        config.useGameFov = false;
        config.customFov = fov;
        config.shots = EnumSet.of(type);
        return new TravelSearch(Vec.ZERO, kind, config, new ShotHistory(), new Random(3));
    }

    @Test void lowEscortPitchesDownAndFramesTheGliderCloserThanBroadside() {
        Vec glider = new Vec(0, -2.4, 22);
        Pose close = glide(Shot.Type.LOW_ESCORT, glider, 70, 16.0 / 9, Motion.GENTLE);
        Pose wide = glide(Shot.Type.BROADSIDE, glider, 70, 16.0 / 9, Motion.GENTLE);
        assertTrue(close.position().y() > glider.y());
        assertTrue(close.pitch() > 1 && close.pitch() < wide.pitch());
        assertTrue(angularSize(close, glider) > 1.75 * angularSize(wide, glider));
    }

    @Test void reducedMotionKeepsRoomForAFastLaunchOnANarrowFlightView() {
        glide(Shot.Type.LOW_ESCORT, new Vec(0, 0, 140), 45, .5, Motion.REDUCED);
    }

    private static Pose glide(Shot.Type type, Vec destination, int fov, double aspect, Motion motion) {
        var rig = new MovingGeometry(new World(), Vec.ZERO, 0, motion);
        rig.framing(Scene.Kind.FLIGHT, true);
        rig.course(0);
        rig.viewport(fov, aspect, true, .6, 1);
        rig.style(type);
        Shot shot = search(Scene.Kind.FLIGHT, type, fov, motion).next(rig).shot();
        Pose previous = rig.apply(shot.sample(0), shot.focusStart(), 1, false);
        for (int frame = 1; frame <= 240; frame++) {
            Vec glider = destination.scale(frame / 240.0);
            assertTrue(rig.follow(glider, Math.round(frame * 1e9 / 60), false, false));
            Pose view = rig.apply(shot.sample(0), shot.focusStart(), 1, false);
            assertTrue(rig.projection().fits(view, glider, .6, 1, 1));
            assertTrue(Math.abs(view.yaw() - previous.yaw()) * 60 < 45);
            previous = view;
        }
        assertEquals(1, rig.cuts());
        return previous;
    }

    private static double angularSize(Pose view, Vec glider) {
        Vec half = new Vec(0, 0, .9);
        double head = Pose.lookingAt(view.position(), glider.add(half)).yaw();
        double feet = Pose.lookingAt(view.position(), glider.subtract(half)).yaw();
        return Math.abs(Math.IEEEremainder(head - feet, 360));
    }

    @Test void plantedViewsReevaluateTheAppliedLens() {
        var rig = new MovingGeometry(new World(), Vec.ZERO, 0);
        rig.framing(Scene.Kind.FOLLOW, true);
        rig.course(0);
        var position = new Vec(8, 1, 0);
        rig.worldLens(30);
        rig.viewport(70, 16.0 / 9, true, .6, 1.3);
        assertFalse(rig.fixedWindow(position));
        rig.worldLens(70);
        rig.viewport(70, 16.0 / 9, true, .6, 1.3);
        assertTrue(rig.fixedWindow(position));
    }

    @Test void roadsideStartsFarEnoughBackForATallMountOnANarrowScreen() {
        var rig = new MovingGeometry(new World(), Vec.ZERO, 0);
        rig.framing(Scene.Kind.RIDE, true);
        rig.course(0);
        rig.viewport(30, .5, true, .9, 2.2);
        var search = search(Scene.Kind.RIDE, Shot.Type.PASS_BY);
        var plan = search.next(rig);
        assertNotNull(plan);
        Shot shot = plan.shot();
        rig.style(shot.type());
        for (int tick = 0; tick <= 40; tick++) {
            Vec rider = new Vec(0, 0, tick * .3);
            assertTrue(rig.follow(rider, tick * 50_000_000L, false, true));
            Pose view = rig.apply(shot.sample(0), shot.focusStart(), 1, false);
            assertNotNull(view);
            assertEquals(shot.start(), view.position());
            assertTrue(rig.projection().fits(view, rider, .9, 2.2, .92));
        }
        assertEquals(1, rig.cuts());
    }

    @Test void repeatedHopsStayInsideANarrowRoadsidePanWithoutBobbingTheLens() {
        var rig = new MovingGeometry(new World(), Vec.ZERO, 0);
        rig.framing(Scene.Kind.FOLLOW, true);
        rig.course(0);
        rig.viewport(30, .5, true, .6, 1.26);
        Shot shot = search(Scene.Kind.FOLLOW, Shot.Type.PASS_BY).next(rig).shot();
        rig.style(shot.type());
        Pose previous = null;
        for (int tick = 0; tick <= 60; tick++) {
            double hop = Math.clamp((tick - 20) % 17 / 12.0, 0, 1);
            Vec walker = new Vec(0, 5 * hop * (1 - hop), tick * .25);
            if (walker.y() == 0) rig.groundedAt(0);
            assertTrue(rig.follow(walker, tick * 50_000_000L, false, walker.y() == 0));
            Pose view = rig.apply(shot.sample(0), shot.focusStart(), 1, false);
            assertNotNull(view);
            assertEquals(shot.start(), view.position());
            assertTrue(rig.projection().fits(view, walker, .6, 1.26, .92));
            if (previous != null) assertTrue(Math.abs(view.pitch() - previous.pitch()) < .1);
            previous = view;
        }
        assertEquals(1, rig.cuts());
    }

    @Test void narrowTravelLensKeepsTheWholeRiderThroughAnOpenCorner() {
        for (var kind : Scene.Kind.values()) {
            if (!kind.travel()) continue;
            for (var type : Shot.Type.values()) {
                if (!type.travelOnly() || type.fixedTravel()) continue;
                for (double aspect : new double[]{.6, 16.0 / 9}) {
                    var rig = new MovingGeometry(new World(), Vec.ZERO, 0);
                    rig.framing(kind, true);
                    rig.course(0);
                    rig.style(type);
                    double width = kind == Scene.Kind.RIDE ? .9 : .6;
                    double height = kind == Scene.Kind.RIDE ? 2.2 : 1.3;
                    rig.viewport(30, aspect, true, width, height);
                    Projection lens = Projection.perspective(30, aspect, true);
                    var shot = search(kind, type).next(rig).shot();
                    double speed = switch (kind) {
                        case FOLLOW, SWIM -> 5.6;
                        case RIDE -> 14;
                        case FLIGHT -> 35;
                        default -> 8;
                    };
                    Vec subject = Vec.ZERO;
                    for (int frame = 0; frame < 180; frame++) {
                        double turn = Math.clamp((frame - 60) * 7.5, 0, 90);
                        rig.course(turn);
                        subject = subject.add(new Vec(0, 0, speed / 60).rotateY(turn));
                        assertTrue(rig.follow(subject, frame * 16_666_667L, false, true));
                        Pose camera = rig.apply(shot.sample(0), shot.focus(0), 1, false);
                        assertTrue(lens.fits(camera, subject, width, height, 1),
                            kind + " " + type + " at frame " + frame + " and aspect " + aspect);
                    }
                    assertEquals(1, rig.cuts());
                }
            }
        }
    }

    @Test void searchRetainsItsFirstLensAndCanStillUseTightAlternatives() {
        var kind = Scene.Kind.FOLLOW;
        var rig = new MovingGeometry(new World(), Vec.ZERO, 0);
        rig.framing(kind, true);
        rig.viewport(30, .6, true, .6, 1.3);
        var search = search(kind, Shot.Type.LOW_ESCORT);
        double length = search.next(rig).shot().start().length();
        rig.viewport(130, 16.0 / 9, false, .6, 1.3);
        assertEquals(length, search.next(rig).shot().start().length(), 1e-8);

        var cramped = new World() {
            @Override public boolean clear(Vec from, Vec to, double margin) {
                return from.length() + margin < 4.2 && to.length() + margin < 4.2;
            }
        };
        search = search(kind, Shot.Type.LOW_ESCORT);
        assertNull(search.next(cramped));
        assertNull(search.next(cramped));
        var fallback = search.next(cramped);
        assertNotNull(fallback);
        assertTrue(fallback.shot().start().length() < 4.2);
    }
}
