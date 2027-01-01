package dev.ohneb.afkcinematics.core.director;

import dev.ohneb.afkcinematics.core.Geometry;
import dev.ohneb.afkcinematics.core.Pose;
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

class TravelLeadTest {
    private static class World implements Geometry {
        public boolean clear(Vec from, Vec to, double margin) { return true; }
        public boolean visible(Vec from, Vec to, double margin) { return true; }
    }

    private static MovingGeometry rig(Geometry world, Scene.Kind kind, Motion motion) {
        var rig = new MovingGeometry(world, Vec.ZERO, 0, motion);
        rig.framing(kind, true);
        rig.course(0);
        rig.style(Shot.Type.BROADSIDE);
        return rig;
    }

    private static Shot sideView(MovingGeometry rig, Scene.Kind kind) {
        var config = new CinematicConfig();
        config.shots = EnumSet.of(Shot.Type.BROADSIDE);
        return new TravelSearch(Vec.ZERO, kind, config, new ShotHistory(), new Random(7)).next(rig).shot();
    }

    // Where the center ray actually meets the rider's plane.
    private static Vec center(Pose pose) {
        Vec direction = pose.lookAhead(1).subtract(pose.position());
        return pose.lookAhead(-pose.position().x() / direction.x());
    }

    @Test void broadsideLeavesRoomAheadEvenWhenTheActorOutrunsTheAuthoredLead() {
        for (var kind : Scene.Kind.values()) {
            if (!kind.travel()) continue;
            double speed = switch (kind) {
                case FOLLOW -> 5.6;
                case SWIM -> 3;
                case RIDE -> 14;
                case FLIGHT -> 35;
                default -> 8;
            };
            for (int fps : new int[]{10, 24, 60, 144}) {
                var rig = rig(new World(), kind, Motion.GENTLE);
                Shot shot = sideView(rig, kind);
                Pose previous = rig.apply(shot.sample(0), shot.focus(0), 1, false);
                double rest = center(previous).z();
                assertTrue(rest > 0 && rest < 1);
                for (int frame = 1; frame <= 6 * fps; frame++) {
                    double time = (double)frame / fps;
                    Vec rider = new Vec(0, 0, Math.min(time, 3) * speed);
                    assertTrue(rig.follow(rider, Math.round(time * 1e9), false, true));
                    Pose view = rig.apply(shot.sample(time), shot.focus(time), 1, false);
                    assertNotNull(view);
                    assertTrue(view.position().z() >= previous.position().z() - 1e-8);
                    assertTrue(view.position().z() <= rider.z() + 1e-8);
                    assertTrue(Math.abs(view.yaw() - previous.yaw()) * fps < 60, kind + " panned abruptly");
                    if (frame == 3 * fps) assertTrue(center(view).z() - rider.z() > rest + .5, kind.name());
                    if (frame == 6 * fps) assertEquals(rest, center(view).z() - rider.z(), .001);
                    previous = view;
                }
                assertEquals(1, rig.cuts());
            }
        }
    }

    @Test void reducedMotionAttenuatesThePanAndStillKeepsItsAngleThroughAHardStop() {
        double gentle = pan(Motion.GENTLE);
        double reduced = pan(Motion.REDUCED);
        assertTrue(gentle > 10);
        assertTrue(reduced > 0 && reduced < gentle * .4);
        assertEquals(0, pan(Motion.STILL), .001);
    }

    private double pan(Motion motion) {
        var rig = rig(new World(), Scene.Kind.FLIGHT, motion);
        Shot shot = sideView(rig, Scene.Kind.FLIGHT);
        Pose first = rig.apply(shot.sample(0), shot.focus(0), 1, false);
        double maximum = 0;
        for (int frame = 1; frame <= 240; frame++) {
            Vec player = new Vec(0, 0, Math.min(120, frame) * 35.0 / 60);
            assertTrue(rig.follow(player, Math.round(frame * 1e9 / 60), false, false));
            Pose view = rig.apply(shot.sample(0), shot.focus(0), 1, false);
            maximum = Math.max(maximum, Math.abs(view.yaw() - first.yaw()));
        }
        return maximum;
    }

    @Test void sustainedClimbsAndDivesTiltIntoTheDirectionOfFlight() {
        for (int sign : new int[]{1, -1}) {
            var rig = rig(new World(), Scene.Kind.FLIGHT, Motion.GENTLE);
            Shot shot = sideView(rig, Scene.Kind.FLIGHT);
            Pose view = null;
            Vec player = Vec.ZERO;
            for (int frame = 0; frame <= 60; frame++) {
                player = new Vec(0, sign * frame * .6, frame * 1.2);
                assertTrue(rig.follow(player, frame * 50_000_000L, false, false));
                view = rig.apply(shot.sample(0), shot.focus(0), 1, false);
            }
            assertTrue(sign * (center(view).y() - player.y()) > .5);
        }
    }

    @Test void fishingStillAndCenteredTunnelViewsKeepTheirAuthoredFocus() {
        for (var type : new Shot.Type[]{Shot.Type.ANGLER, Shot.Type.STILL, Shot.Type.TRAIL}) {
            var kind = type == Shot.Type.ANGLER ? Scene.Kind.FISHING : Scene.Kind.MINECART;
            var gentle = rig(new World(), kind, Motion.GENTLE);
            var fixed = rig(new World(), kind, Motion.STILL);
            gentle.style(type);
            fixed.style(type);
            Vec focus = type == Shot.Type.TRAIL ? Vec.ZERO : new Vec(0, .2, 2);
            Pose local = Pose.lookingAt(new Vec(0, 0, -5), focus);
            for (int frame = 0; frame < 60; frame++) {
                Vec player = new Vec(frame * .1, 0, frame * .3);
                long now = frame * 50_000_000L;
                assertTrue(gentle.follow(player, now, false, false));
                assertTrue(fixed.follow(player, now, false, false));
                Pose view = gentle.apply(local, focus, 1, false);
                assertNotNull(view);
                assertEquals(fixed.apply(local, focus, 1, false), view, type.name());
            }
        }
    }

    @Test void aClearPredictionCannotSubstituteForTheActualRider() {
        var world = new World() {
            Vec hidden;
            @Override public boolean visible(Vec from, Vec to, double margin) { return !to.equals(hidden); }
        };
        var rig = rig(world, Scene.Kind.FLIGHT, Motion.GENTLE);
        Shot shot = sideView(rig, Scene.Kind.FLIGHT);
        for (int frame = 0; frame < 60; frame++) {
            assertTrue(rig.follow(new Vec(0, 0, frame), frame * 50_000_000L, false, false));
            assertNotNull(rig.apply(shot.sample(0), shot.focus(0), 1, false));
        }
        world.hidden = new Vec(0, 0, 60);
        assertTrue(rig.follow(world.hidden, 3_000_000_000L, false, false));
        assertNull(rig.apply(shot.sample(0), shot.focus(0), 1, false));
        assertEquals(1, rig.cuts());
    }
}
