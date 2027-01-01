package dev.ohneb.afkcinematics.core.travel;

import dev.ohneb.afkcinematics.core.Geometry;
import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Scene;
import dev.ohneb.afkcinematics.core.Shot;
import dev.ohneb.afkcinematics.core.Vec;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TravelPanTest {
    private static class World implements Geometry {
        boolean closed;
        public boolean clear(Vec from, Vec to, double margin) { return !closed; }
        public boolean visible(Vec from, Vec to, double margin) { return from.distance(to) <= 32; }
    }

    private static MovingGeometry planted(Geometry world, Shot.Type type, Scene.Kind kind) {
        var rig = new MovingGeometry(world, Vec.ZERO, 0);
        rig.framing(kind, true);
        rig.course(0);
        rig.viewport(70, 16.0 / 9, true, .6, 1.3);
        rig.style(type);
        return rig;
    }

    @Test void theHeadHasTheSameLagAcrossNorthAtEveryFrameRate() {
        Vec eye = new Vec(-17, 8, 2);
        for (int fps : new int[]{10, 15, 24, 60, 144}) {
            var head = new RoadsideView(eye, new Pose(eye, 170, 10).lookAhead(12), Vec.ZERO);
            for (int frame = 1; frame <= 2 * fps; frame++) {
                double time = (double)frame / fps;
                Vec aim = new Pose(eye, 170 + time * 20, 10 - time * 10).lookAhead(12);
                Pose forecast = head.preview(aim, Vec.ZERO, 1.0 / fps);
                Pose view = head.sample(aim, Vec.ZERO, 1.0 / fps);
                assertEquals(forecast, view);
                double lag = (1 - Math.exp(-6 * time)) / 6;
                assertEquals(170 + (time - lag) * 20, view.yaw(), 1e-8);
                assertEquals(10 - (time - lag) * 10, view.pitch(), 1e-8);
                assertEquals(eye, view.position());
            }
        }
    }

    @Test void aSteadyPassKeepsSpaceInFrontOfTheWalker() {
        Pose local = Pose.lookingAt(new Vec(12, 2.5, 5), Vec.ZERO);
        for (int fps : new int[]{10, 30, 144}) {
            var rig = planted(new World(), Shot.Type.PASS_BY, Scene.Kind.FOLLOW);
            for (int frame = 0; frame <= 3 * fps; frame++) {
                double time = (double)frame / fps;
                Vec player = new Vec(0, 0, 4 * time);
                assertTrue(rig.follow(player, Math.round(time * 1e9), false, true));
                Pose view = rig.apply(local, Vec.ZERO, 1, false);
                assertNotNull(view);
                assertEquals(local.position(), view.position());
                if (time >= 1.5) {
                    Vec ray = view.lookAhead(1).subtract(view.position());
                    double depth = -view.position().x() / ray.x();
                    assertTrue(view.lookAhead(depth).z() > player.z() + .2);
                }
            }
            assertEquals(1, rig.cuts());
        }
    }

    @Test void aNarrowViewAllowsTimeToPanBeforeRequestingAnotherTake() {
        for (var type : new Shot.Type[]{Shot.Type.PASS_BY, Shot.Type.OVERLOOK}) {
            for (int fps : new int[]{10, 30, 120}) {
                for (boolean front : new boolean[]{true, false}) {
                    var rig = planted(new World(), type, Scene.Kind.FOLLOW);
                    rig.framing(Scene.Kind.FOLLOW, front);
                    rig.viewport(30, .5, true, .6, 1.26);
                    double z = front ? 5 : -2;
                    Vec eye = type == Shot.Type.PASS_BY ? new Vec(12, 2.5, z) : new Vec(17, 8, z);
                    Pose local = Pose.lookingAt(eye, Vec.ZERO);
                    for (int frame = 0; frame <= 2 * fps; frame++) {
                        double time = (double)frame / fps;
                        Vec walker = new Vec(0, 0, 5 * time);
                        assertTrue(rig.follow(walker, Math.round(time * 1e9), false, true));
                        Pose view = rig.apply(local, Vec.ZERO, 1, false);
                        assertNotNull(view);
                        assertEquals(eye, view.position());
                        assertTrue(rig.projection().fits(view, walker, .6, 1.26, .92));
                        assertFalse(rig.needsReframe(Scene.Kind.FOLLOW), type + " requested an exit at " + time);
                    }
                    assertEquals(1, rig.cuts());
                }
            }
        }
    }

    @Test void aFutureObstructionStillRequestsAnEarlyExit() {
        var rig = planted(new World() {
            @Override public boolean visible(Vec from, Vec to, double margin) { return to.z() < 8; }
        }, Shot.Type.PASS_BY, Scene.Kind.FOLLOW);
        Pose local = Pose.lookingAt(new Vec(12, 2.5, 5), Vec.ZERO);
        for (int frame = 0; frame <= 24; frame++) {
            Vec walker = new Vec(0, 0, frame * .25);
            assertTrue(rig.follow(walker, frame * 50_000_000L, false, true));
            assertEquals(local.position(), rig.apply(local, Vec.ZERO, 1, false).position());
        }
        assertTrue(rig.needsReframe(Scene.Kind.FOLLOW));
    }

    @Test void aBoatThatGainsSpeedWhilePlanningCanStillCutToAPlantedOverlook() {
        for (boolean blocked : new boolean[]{false, true}) {
            var world = new World() {
                @Override public boolean visible(Vec from, Vec to, double margin) {
                    return (!blocked || to.z() < 28) && super.visible(from, to, margin);
                }
            };
            var rig = planted(world, Shot.Type.OVERLOOK, Scene.Kind.BOAT);
            rig.framing(Scene.Kind.BOAT, false);
            Pose first = Pose.lookingAt(new Vec(-17, 8, -2), Vec.ZERO);
            Pose next = Pose.lookingAt(new Vec(17, 8, -2), Vec.ZERO);
            assertTrue(rig.fixedWindow(next.position()));
            for (int tick = 0; tick <= 40; tick++) {
                assertTrue(rig.follow(new Vec(0, 0, tick * .4), tick * 50_000_000L, false, false));
                assertNotNull(rig.apply(first, Vec.ZERO, 1, false));
            }
            assertTrue(rig.needsReframe(Scene.Kind.BOAT));
            assertFalse(rig.fixedWindow(next.position()));
            Pose start = rig.apply(next, Vec.ZERO, 2, false);
            assertNotNull(start);
            if (blocked) {
                assertTrue(rig.needsReframe(Scene.Kind.BOAT), "A hidden future rider still requires recovery");
                continue;
            }
            assertTrue(start.position().x() > 14 && start.position().x() < 17);
            for (int tick = 41; tick <= 60; tick++) {
                assertTrue(rig.follow(new Vec(0, 0, tick * .4), tick * 50_000_000L, false, false));
                assertEquals(start.position(), rig.apply(next, Vec.ZERO, 2, false).position());
                assertFalse(rig.needsReframe(Scene.Kind.BOAT));
            }
            assertEquals(2, rig.cuts());
        }
    }

    @Test void aFastLaunchCutsOnceIfTheNextTakeIsStillBeingPrepared() {
        // Simulate a delayed successor. No replacement plan is supplied to the rig.
        for (var type : new Shot.Type[]{Shot.Type.PASS_BY, Shot.Type.OVERLOOK}) {
            for (int fps : new int[]{10, 24, 60, 144}) {
                var world = new World();
                var rig = planted(world, type, Scene.Kind.FLIGHT);
                Vec point = type == Shot.Type.PASS_BY ? new Vec(12, 2.5, 5) : new Vec(17, 8, 5);
                Pose local = Pose.lookingAt(point, Vec.ZERO);
                Pose previous = rig.apply(local, Vec.ZERO, 1, false);
                boolean requested = false;
                for (int frame = 1; frame <= 2 * fps; frame++) {
                    double time = (double)frame / fps;
                    Vec rider = new Vec(0, 0, 35 * time);
                    assertTrue(rig.follow(rider, Math.round(time * 1e9), false, false));
                    requested |= rig.needsReframe(Scene.Kind.FLIGHT);
                    int cuts = rig.cuts();
                    Pose view = rig.apply(local, Vec.ZERO, 1, false);
                    assertNotNull(view);
                    assertTrue(world.visible(view.position(), rider));
                    assertTrue(rig.projection().fits(view, rider, .6, 1.3, 1));
                    if (cuts == rig.cuts()) {
                        double turn = Math.IEEEremainder(view.yaw() - previous.yaw(), 360);
                        assertTrue(Math.abs(turn) * fps <= 45.001, "Unmarked pan snap at " + fps + " FPS");
                    } else assertTrue(requested);
                    if (rig.cuts() == 1) assertEquals(point, view.position());
                    previous = view;
                }
                assertEquals(2, rig.cuts());
            }
        }
    }

    @Test void trackingAfterAPanDoesNotRockWithEachChangeInCruisingSpeed() {
        var rig = planted(new World(), Shot.Type.PASS_BY, Scene.Kind.FLIGHT);
        Pose local = Pose.lookingAt(new Vec(12, 2.5, 5), Vec.ZERO);
        double z = 0, left = 180, right = -180;
        for (int tick = 0; tick <= 120; tick++) {
            // Repeat a modest change of speed on a straight flight after the pan expires.
            if (tick > 0) z += (25 + 2 * Math.sin(tick * Math.PI * .15)) / 20;
            assertTrue(rig.follow(new Vec(0, 0, z), tick * 50_000_000L, false, false));
            Pose view = rig.apply(local, Vec.ZERO, 1, false);
            assertNotNull(view);
            if (tick >= 60) {
                left = Math.min(left, view.yaw());
                right = Math.max(right, view.yaw());
            }
        }
        assertEquals(2, rig.cuts());
        assertTrue(right - left < .5, "Steady flight rocked the camera by " + (right - left) + " degrees");
    }

    @Test void aLostViewNeverCommitsAnObstructedRecovery() {
        var world = new World();
        var rig = planted(world, Shot.Type.PASS_BY, Scene.Kind.FLIGHT);
        Pose local = Pose.lookingAt(new Vec(12, 2.5, 5), Vec.ZERO);
        assertNotNull(rig.apply(local, Vec.ZERO, 1, false));
        assertTrue(rig.follow(Vec.ZERO, 50_000_000L, false, false));
        world.closed = true;
        assertNull(rig.apply(local, Vec.ZERO, 1, false));
        assertEquals(1, rig.cuts());
    }
}
