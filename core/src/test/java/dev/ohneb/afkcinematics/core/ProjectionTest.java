package dev.ohneb.afkcinematics.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ProjectionTest {
    private static final Geometry OPEN = new Geometry() {
        public boolean clear(Vec from, Vec to, double margin) { return true; }
        public boolean visible(Vec from, Vec to, double margin) { return true; }
    };

    @Test void allEightCornersFitAcrossNarrowScreensAndObliqueAngles() {
        for (int yaw : new int[]{0, 40, 90, 139, 179, -90}) {
            var rig = new MovingGeometry(OPEN, Vec.ZERO, 0);
            rig.framing(Scene.Kind.BOAT, true);
            rig.course(yaw);
            rig.worldLens(30);
            rig.viewport(70, .5, true, .8, 1.3);
            var position = new Vec(14, 1, 0);
            var lead = new Vec(0, .2, 3.5);
            Pose view = rig.apply(Pose.lookingAt(position, lead), lead, 1, false);
            assertNotNull(view);
            assertTrue(Math.abs(Math.IEEEremainder(view.yaw() - yaw - 90, 360)) > .1, "All lead was lost");
            double slope = Math.tan(Math.toRadians(15));
            for (double x : new double[]{-.8, .8}) for (double y : new double[]{-1.3, 1.3})
                for (double z : new double[]{-.8, .8}) {
                    Vec ray = new Vec(x, y, z).subtract(view.position()).rotateY(-view.yaw());
                    double pitch = Math.toRadians(view.pitch());
                    double depth = ray.z() * Math.cos(pitch) - ray.y() * Math.sin(pitch);
                    double rise = ray.y() * Math.cos(pitch) + ray.z() * Math.sin(pitch);
                    assertTrue(Math.abs(ray.x()) < depth * slope * .5);
                    assertTrue(Math.abs(rise) < depth * slope * .82);
                }
        }
    }

    @Test void preservesCompositionWhenThereIsRoomAndCentersAnExtremelyCloseRecovery() {
        var lens = Projection.perspective(70, 16.0 / 9, true);
        Vec lead = new Vec(0, .2, 3.5);
        assertEquals(lead, lens.frame(new Vec(14, 1, 0), Vec.ZERO, lead, .8, 1.3));
        assertEquals(Vec.ZERO, lens.frame(new Vec(1, .1, 0), Vec.ZERO, lead, .8, 1.3));
        assertFalse(lens.fits(new Pose(Vec.ZERO, 0, 0), new Vec(0, 0, -5), .7, 1, 1));
    }
}
