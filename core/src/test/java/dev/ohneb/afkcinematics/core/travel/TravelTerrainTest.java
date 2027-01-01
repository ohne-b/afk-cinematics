package dev.ohneb.afkcinematics.core.travel;

import dev.ohneb.afkcinematics.core.Geometry;
import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Scene;
import dev.ohneb.afkcinematics.core.Vec;
import org.junit.jupiter.api.Test;

import static dev.ohneb.afkcinematics.core.Vec.ZERO;
import static org.junit.jupiter.api.Assertions.*;

class TravelTerrainTest {
    @Test void groveKeepsAContinuousRoomyViewWithBoundedQueries() {
        class Grove implements Geometry {
            int queries;
            boolean ray(Vec a, Vec b, double padding) {
                queries++;
                for (int tree = 0; tree < 9; tree++) {
                    double[] low = {1.3 - padding, -2 - padding, tree * 4.0 - padding};
                    double[] high = {2.3 + padding, 5 + padding, tree * 4.0 + 1 + padding};
                    double[] point = {a.x(), a.y(), a.z()}, delta = {b.x() - a.x(), b.y() - a.y(), b.z() - a.z()};
                    double enter = 0, exit = 1;
                    for (int axis = 0; axis < 3; axis++) {
                        if (Math.abs(delta[axis]) < 1e-9) {
                            if (point[axis] < low[axis] || point[axis] > high[axis]) { exit = -1; break; }
                        } else {
                            double x = (low[axis] - point[axis]) / delta[axis], y = (high[axis] - point[axis]) / delta[axis];
                            enter = Math.max(enter, Math.min(x, y)); exit = Math.min(exit, Math.max(x, y));
                        }
                    }
                    if (enter <= exit) return false;
                }
                return true;
            }
            public boolean clear(Vec a, Vec b, double margin) { return ray(a, b, .25 + margin); }
            public boolean visible(Vec a, Vec b, double margin) { return a.distance(b) <= 32 && ray(a, b, margin); }
        }
        for (Scene.Kind kind : new Scene.Kind[]{Scene.Kind.FOLLOW, Scene.Kind.BOAT}) {
            Grove grove = new Grove();
            var moving = new MovingGeometry(grove, new Vec(0, 1.2, -6), 0);
            moving.framing(kind, false);
            moving.course(0);
            Pose local = new Pose(new Vec(5, 2, -8), 0, 0), previous = null;
            for (int frame = 0; frame < 900; frame++) {
                Vec subject = new Vec(0, 1.2, -6 + frame / 20.0);
                moving.follow(subject, frame * 16_666_667L, false, true);
                Pose view = moving.apply(local, new Vec(0, 0, 1.25), 1, false);
                assertNotNull(view);
                int queryCount = grove.queries;
                assertTrue(grove.visible(view.position(), subject));
                if (previous != null) {
                    assertTrue(grove.clear(previous.position(), view.position()));
                    assertTrue(previous.position().distance(view.position()) < .14, "Camera jumped beside a trunk");
                }
                grove.queries = queryCount;
                assertEquals(1, moving.cuts(), "A continuous clear route should not need another cut");
                previous = view;
            }
            assertTrue(grove.queries < 18_000, "Repeated full searches: " + grove.queries);
        }
    }

    @Test void followingLowersUnderCoverWithoutCrowdingTheRider() {
        Geometry canopy = new Geometry() {
            private boolean line(Vec a, Vec b, double margin) {
                int steps = Math.max(1, (int)Math.ceil(a.distance(b) * 100));
                for (int i = 0; i <= steps; i++) {
                    Vec p = a.lerp(b, (double)i / steps);
                    if (p.y() - margin <= -1.17 || p.y() + margin >= 1.4 && p.y() - margin <= 7
                        && p.z() + margin >= 4 && p.z() - margin <= 20) return false;
                }
                return true;
            }
            public boolean clear(Vec a, Vec b, double margin) { return line(a, b, .25 + margin); }
            public boolean visible(Vec a, Vec b, double margin) { return line(a, b, margin); }
        };
        for (Scene.Kind kind : new Scene.Kind[]{Scene.Kind.FOLLOW, Scene.Kind.RIDE}) {
            var moving = new MovingGeometry(canopy, new Vec(0, 0, -8), 0);
            moving.framing(kind, false);
            moving.course(0);
            Pose local = new Pose(new Vec(2.2, 2.275, -6.1), 0, 0), previous = null;
            double closest = Double.POSITIVE_INFINITY, largestStep = 0;
            int previousCuts = 0;
            for (int frame = 0; frame <= 780; frame++) {
                Vec rider = new Vec(0, 0, -8 + frame / 15.0);
                assertTrue(moving.follow(rider, frame * 16_666_667L, false, true));
                Pose view = moving.apply(local, new Vec(0, .2, 1.25), 1, false);
                assertNotNull(view);
                assertTrue(canopy.visible(view.position(), rider));
                assertTrue(view.position().z() < rider.z(), "Front views are disabled");
                if (previous != null) {
                    if (moving.cuts() == previousCuts) assertTrue(canopy.clear(previous.position(), view.position()));
                    largestStep = Math.max(largestStep, previous.position().distance(view.position()));
                }
                assertTrue(canopy.clear(view.position(), view.position()));
                if (rider.z() >= 12 && rider.z() <= 19)
                    closest = Math.min(closest, view.position().distance(rider));
                previous = view;
                previousCuts = moving.cuts();
            }
            assertTrue(closest > 5, "A lower full-distance view fits, but the camera crowded to " + closest);
            assertEquals(1, moving.cuts(), "There is a continuous route beneath the canopy");
            assertTrue(largestStep < .17, "Cover caused a camera jump: " + largestStep);
            assertEquals(local.position().y(), previous.position().y(), .01, "The camera must settle back after cover");
        }
    }

    @Test void walkingBesideWallsKeepsARoomyRearViewOverHills() {
        for (int direction : new int[]{1, -1}) {
            Geometry hillside = new Geometry() {
                private double floor(double z) { return direction * Math.clamp(Math.floor(z / 2), 0, 5); }
                private boolean line(Vec a, Vec b, double margin) {
                    int steps = Math.max(1, (int)Math.ceil(a.distance(b) * 50));
                    for (int i = 0; i <= steps; i++) {
                        Vec p = a.lerp(b, (double)i / steps);
                        if (Math.abs(p.x()) + margin >= 1 || p.y() - margin <= floor(p.z() + direction * margin)) return false;
                    }
                    return true;
                }
                public boolean clear(Vec a, Vec b, double margin) { return line(a, b, .25 + margin); }
                public boolean visible(Vec a, Vec b, double margin) { return line(a, b, margin); }
            };
            var moving = new MovingGeometry(hillside, new Vec(0, 1.2, -4), 0);
            moving.framing(Scene.Kind.FOLLOW, false);
            moving.course(0);
            Pose local = new Pose(new Vec(2.22, 2.275, -6.1), 0, 0), previous = null;
            int oldCuts = 0;
            for (int frame = 0; frame <= 360; frame++) {
                double z = -4 + frame / 20.0;
                Vec rider = new Vec(0, direction * Math.clamp(Math.floor(z / 2), 0, 5) + 1.2, z);
                assertTrue(moving.follow(rider, frame * 16_666_667L, false, true));
                Pose view = moving.apply(local, new Vec(0, .2, 1.25), 1, false);
                assertNotNull(view, "Lost the wall-side route at " + frame);
                assertTrue(hillside.clear(view.position(), view.position()));
                assertEquals(1, moving.cuts(), "A usable rear corridor should not require a cut at " + frame);
                assertTrue(hillside.visible(view.position(), rider));
                assertTrue(rider.z() - view.position().z() > 3,
                    "An angled view collapsed into a close-up despite a clear rear corridor at " + frame);
                if (previous != null && !hillside.clear(previous.position(), view.position())) {
                    assertEquals(oldCuts + 1, moving.cuts());
                }
                if (previous != null) assertTrue(previous.position().distance(view.position()) < .35,
                    "Wall-side framing jumped at " + frame);
                previous = view;
                oldCuts = moving.cuts();
            }
        }
    }

    @Test void walkingDownTerracesRaisesTheCameraInsteadOfCuttingAtEachStep() {
        Geometry terraces = new Geometry() {
            private double floor(double z) { return Math.clamp(Math.ceil(6 - z / 2), 0, 6); }
            private boolean line(Vec a, Vec b, double margin) {
                int steps = Math.max(1, (int)Math.ceil(a.distance(b) * 100));
                for (int i = 0; i <= steps; i++) {
                    Vec p = a.lerp(b, (double)i / steps);
                    if (p.y() - margin <= floor(p.z() - margin)) return false;
                }
                return true;
            }
            public boolean clear(Vec a, Vec b, double margin) { return line(a, b, .25 + margin); }
            public boolean visible(Vec a, Vec b, double margin) { return line(a, b, margin); }
        };
        var moving = new MovingGeometry(terraces, new Vec(0, 7.5, -4), 0);
        moving.framing(Scene.Kind.FOLLOW, false);
        moving.course(0);
        Pose local = new Pose(new Vec(0, .6, -6.5), 0, 0), previous = null;
        for (int frame = 0; frame < 360; frame++) {
            double z = -4 + frame / 15.0;
            Vec rider = new Vec(0, Math.clamp(Math.ceil(6 - z / 2), 0, 6) + 1.5, z);
            moving.follow(rider, frame * 16_666_667L, false, true);
            Pose view = moving.apply(local, ZERO, 1, false);
            assertNotNull(view);
            assertEquals(1, moving.cuts(), "A clear hillside should not need repeated blackouts at " + frame + ": " + view + ", rider=" + rider);
            assertTrue(terraces.visible(view.position(), rider));
            if (previous != null) assertTrue(terraces.clear(previous.position(), view.position()));
            previous = view;
        }
    }

    @Test void raisedWalkingCameraSettlesGraduallyAfterClearingALedge() {
        Geometry ledge = new Geometry() {
            private boolean line(Vec a, Vec b, double margin) {
                for (int i = 0; i <= 100; i++) {
                    Vec p = a.lerp(b, i / 100.0);
                    if (Math.abs(p.x()) + margin >= .6 || p.y() - margin <= 0
                        || p.z() - margin <= 0 && p.y() - margin <= 6) return false;
                }
                return true;
            }
            public boolean clear(Vec a, Vec b, double margin) { return line(a, b, .25 + margin); }
            public boolean visible(Vec a, Vec b, double margin) { return line(a, b, margin); }
        };
        var moving = new MovingGeometry(ledge, new Vec(0, 1.2, 5.5), 0);
        moving.framing(Scene.Kind.FOLLOW, false);
        moving.course(0);
        Pose local = new Pose(new Vec(0, .6, -6.5), 0, 0), previous = null;
        double previousDrop = 0;
        for (int frame = 0; frame <= 480; frame++) {
            moving.follow(new Vec(0, 1.2, 5.5 + frame / 20.0), frame * 16_666_667L, false, true);
            Pose view = moving.apply(local, ZERO, 1, false);
            assertNotNull(view);
            assertEquals(1, moving.cuts());
            if (frame == 0) assertTrue(view.position().y() > 7, "Fixture did not establish the raised view");
            if (previous != null) {
                assertTrue(view.position().distance(previous.position()) < .17,
                    "Clearing the ledge caused an abrupt drop at " + frame);
                double drop = view.position().y() - previous.position().y();
                assertTrue(Math.abs(drop - previousDrop) < .06, "Ledge settling began with a velocity jump at " + frame);
                previousDrop = drop;
            }
            previous = view;
        }
        assertEquals(1.8, previous.position().y(), .01, "The view remained elevated after the ledge");
    }
}
