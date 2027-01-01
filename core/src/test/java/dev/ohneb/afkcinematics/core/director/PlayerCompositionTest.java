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

class PlayerCompositionTest {
    private static final Vec SUBJECT = new Vec(12, 72, -3);
    private static final Pose ENTRY = new Pose(SUBJECT, 0, 0);

    private static class World implements Geometry {
        double fov = 70;
        @Override public double baseFov() { return fov; }
        @Override public boolean clear(Vec from, Vec to, double margin) { return true; }
        @Override public boolean visible(Vec from, Vec to, double margin) { return true; }
    }

    private Shot opening(World world, CinematicConfig config) {
        config.subject = CinematicConfig.Subject.PLAYER;
        return new ShotPlanner(SUBJECT, ENTRY, 0, config, new ShotHistory(), new Random(2)).next(world).shot();
    }

    @Test void firstViewKeepsThePlayerReadableAndScalesTheEntirePathAtWideFov() {
        var world = new World();
        var config = new CinematicConfig();
        for (Shot.Type type : new Shot.Type[]{Shot.Type.STILL, Shot.Type.ARC, Shot.Type.PAN, Shot.Type.CRANE}) {
            config.shots = EnumSet.of(type);
            world.fov = 70;
            Shot normal = opening(world, config);
            assertEquals(7, horizontal(normal.start()), 1e-8);
            world.fov = 110;
            Shot wide = opening(world, config);
            assertEquals(7 * Math.tan(Math.toRadians(35)) / Math.tan(Math.toRadians(55)), horizontal(wide.start()), 1e-8);
            assertEquals(normal.duration(), wide.duration());
            for (double t = 0; t <= wide.duration(); t += .1) {
                Pose a = normal.sample(t), b = wide.sample(t);
                assertEquals(a.yaw(), b.yaw(), 1e-8);
                assertEquals(a.pitch(), b.pitch(), 1e-8);
            }
        }
    }

    @Test void customLensChecksTheActualScaledRouteBeforeAcceptingIt() {
        var config = new CinematicConfig();
        config.useGameFov = false;
        config.customFov = 140;
        config.shots = EnumSet.of(Shot.Type.STILL);
        var world = new World() {
            @Override public boolean clear(Vec a, Vec b, double margin) { return horizontal(a) < 3; }
        };
        assertEquals(2.8, horizontal(opening(world, config).start()), 1e-8);
    }

    @Test void travelUsesOneLensForBothSidesAndPreservesTheRailTunnelFallback() {
        var config = new CinematicConfig();
        config.shots = EnumSet.of(Shot.Type.TRAIL);
        var world = new World();
        world.fov = 140;
        var travel = new TravelSearch(SUBJECT, Scene.Kind.MINECART, config, new ShotHistory(), new Random(9));
        var first = travel.next(world);
        assertEquals(5, horizontal(first.shot().start()), 1e-8);
        world.fov = 70;
        assertEquals(5, horizontal(travel.next(world).shot().start()), 1e-8);
        travel.next(world);
        travel.next(world);
        var tunnel = travel.next(world).shot();
        assertEquals(SUBJECT.add(new Vec(0, 0, -5)), tunnel.start());
        assertEquals(SUBJECT, tunnel.focusStart());
    }

    @Test void lowEscortUsesItsOwnDistanceWhenScalingForAWideLens() {
        var config = new CinematicConfig();
        config.shots = EnumSet.of(Shot.Type.LOW_ESCORT);
        var world = new World();
        world.fov = 140;
        for (var kind : new Scene.Kind[]{Scene.Kind.FOLLOW, Scene.Kind.BOAT, Scene.Kind.FLIGHT}) {
            var travel = new TravelSearch(SUBJECT, kind, config, new ShotHistory(), new Random(7));
            double distance = kind == Scene.Kind.FOLLOW ? 3.5 : kind == Scene.Kind.BOAT ? 5 : 7.5;
            assertEquals(distance, horizontal(travel.next(world).shot().start()), 1e-8);
        }
    }

    private static double horizontal(Vec eye) {
        Vec offset = eye.subtract(SUBJECT);
        return Math.hypot(offset.x(), offset.z());
    }
}
