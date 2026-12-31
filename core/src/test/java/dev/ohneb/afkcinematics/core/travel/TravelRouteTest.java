package dev.ohneb.afkcinematics.core.travel;

import dev.ohneb.afkcinematics.core.Geometry;
import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Scene;
import dev.ohneb.afkcinematics.core.Vec;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TravelRouteTest {
    private static final Pose TRAIL = Pose.lookingAt(new Vec(0, 2, -10), Vec.ZERO);

    @Test void steadyTravelDoesOneSweepAndChecksTheActualRiderEveryFrame() {
        class World implements Geometry {
            int queries;
            Vec previous, rider, destination, observedFrom;
            public boolean clear(Vec from, Vec to, double margin) {
                queries++;
                if (margin == 0 && from.equals(previous)) destination = to;
                return true;
            }
            public boolean visible(Vec from, Vec to, double margin) {
                queries++;
                if (to.equals(rider)) observedFrom = from;
                return true;
            }
        }
        for (var kind : new Scene.Kind[]{Scene.Kind.FOLLOW, Scene.Kind.FLIGHT}) {
            var world = new World();
            var rig = new MovingGeometry(world, Vec.ZERO, 0);
            rig.framing(kind, true);
            rig.course(0);
            Pose view = rig.apply(TRAIL, Vec.ZERO, 1, false);
            for (int frame = 1; frame <= 180; frame++) {
                world.previous = view.position();
                world.rider = new Vec(0, 0, frame * (kind.walking() ? .08 : .5));
                world.queries = 0;
                world.observedFrom = world.destination = null;
                assertTrue(rig.follow(world.rider, Math.round(frame * 1e9 / 60), false, true));
                view = rig.apply(TRAIL, Vec.ZERO, 1, false);
                assertNotNull(view);
                assertEquals(view.position(), world.destination, "Missing sweep from the last applied eye");
                assertEquals(view.position(), world.observedFrom, "Missing sightline to the rider");
                assertTrue(world.queries <= (kind.walking() ? 8 : 6), "Repeated geometry queries: " + world.queries);
            }
            assertEquals(1, rig.cuts());
        }
    }

    @Test void passingTheSteeringMarginAloneCannotBypassTheFullClearanceCheck() {
        Geometry world = new Geometry() {
            public boolean clear(Vec from, Vec to, double margin) {
                return Math.min(from.z(), to.z()) - margin > -10.2;
            }
            public boolean visible(Vec from, Vec to, double margin) { return true; }
        };
        var rig = new MovingGeometry(world, Vec.ZERO, 0);
        rig.course(0);
        Pose first = rig.apply(TRAIL, Vec.ZERO, 1, false);
        assertNotNull(first);
        assertTrue(first.position().z() > -9.9 && first.position().z() < -9.8);
    }
}
