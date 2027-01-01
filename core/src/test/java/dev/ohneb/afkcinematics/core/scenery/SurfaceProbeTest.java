package dev.ohneb.afkcinematics.core.scenery;

import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Scene;
import dev.ohneb.afkcinematics.core.Vec;
import dev.ohneb.afkcinematics.core.scenery.SurfaceProbe.Column;
import dev.ohneb.afkcinematics.core.scenery.SurfaceProbe.Cover;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SurfaceProbeTest {
    @Test void coastlineRidgeAndTreeLineEachPullTheViewAlongTheOpenSide() {
        var probe = SurfaceProbe.at(Vec.ZERO, 0, 0);
        var land = new Column(probe.center(), Cover.GROUND);
        Vec east = probe.center().add(new Vec(2, 0, 0));
        var shore = probe.frame(land, List.of(land, new Column(east, Cover.WATER)));
        var drop = probe.frame(land, List.of(land, new Column(east.add(new Vec(0, -6, 0)), Cover.GROUND)));
        var tree = new Column(probe.center(), Cover.TREES);
        var forest = probe.frame(tree, List.of(tree, new Column(east, Cover.GROUND)));
        var plain = probe.frame(land, List.of(land, new Column(east, Cover.GROUND)));

        assertTrue(plain.vantage().x() < plain.focus().x());
        for (Scene scene : List.of(shore, drop, forest)) {
            assertTrue(scene.interest() > plain.interest());
            Vec offset = scene.vantage().subtract(scene.focus());
            assertTrue(offset.x() > 0 && -offset.z() > offset.x());
            assertEquals(probe.distance(), Math.hypot(offset.x(), offset.z()), 1e-10);
        }
    }

    @Test void symmetricOrMissingNeighborsCannotDeflectTheCamera() {
        var probe = SurfaceProbe.at(Vec.ZERO, 125, 8);
        var point = new Column(probe.center(), Cover.GROUND);
        Vec side = new Vec(2, 0, 0);
        var left = new Column(point.top().subtract(side), Cover.WATER);
        var right = new Column(point.top().add(side), Cover.WATER);
        var distant = new Column(point.top().add(side.scale(2)), Cover.WATER);
        Scene empty = probe.frame(point, List.of(point));
        assertEquals(empty, probe.frame(point, List.of(point, distant)));
        assertEquals(empty.vantage(), probe.frame(point, List.of(point, left, right)).vantage());
    }

    @Test void anOpenPlainOffersBothHighAndShallowAerialAngles() {
        for (double bearing : new double[]{0, 45, 136, -270}) {
            boolean ground = false, high = false, skyline = false;
            for (int i = 0; i < SurfaceProbe.COUNT; i++) {
                var probe = SurfaceProbe.at(Vec.ZERO, bearing, i);
                var point = new Column(probe.center(), Cover.GROUND);
                Scene scene = probe.frame(point, List.of(point));
                assertTrue(scene.near(Vec.ZERO));
                assertTrue(Scene.inRange(scene.vantage(), Vec.ZERO));
                ground |= scene.kind() == Scene.Kind.GROUND && scene.vantage().y() < 1;
                if (scene.kind() != Scene.Kind.AERIAL) continue;
                double pitch = Pose.lookingAt(scene.vantage(), scene.focus()).pitch();
                high |= pitch > 30;
                skyline |= pitch < 20;
            }
            assertTrue(ground && high && skyline);
        }
    }

    @Test void aSubmergedViewFollowsTheFloorWithoutBreachingTheWaterline() {
        var probe = SurfaceProbe.at(Vec.ZERO, 45, 9);
        for (double floor : new double[]{-3, -16}) {
            var water = new Column(probe.center(), Cover.WATER, floor);
            var scene = probe.frame(water, List.of(water));
            assertEquals(Scene.Kind.WATER, scene.kind());
            assertEquals(floor + 1, scene.focus().y());
            assertTrue(scene.vantage().y() <= -1.2 && scene.vantage().y() > scene.focus().y());
        }
    }
}
