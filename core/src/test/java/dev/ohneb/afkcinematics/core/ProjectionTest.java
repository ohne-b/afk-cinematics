package dev.ohneb.afkcinematics.core;

import dev.ohneb.afkcinematics.core.travel.MovingGeometry;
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

    @Test void broadsideRecoveryEasesBackToCenterAtCloseRange() {
        for (double fov : new double[]{59.5, 70, 140}) {
            var lens = Projection.perspective(fov, 16.0 / 9, true);
            Pose previous = null;
            for (int step = 80; step <= 320; step++) {
                double reach = step * .01;
                Vec camera = new Vec(14, 1, 0).scale(reach / Math.sqrt(197));
                Vec aim = new Vec(0, .2, 1.75).scale(Math.min(1, reach / 3));
                Pose view = Pose.lookingAt(camera, lens.frame(camera, Vec.ZERO, aim, .6, 1.26));
                if (previous != null) {
                    assertEquals(previous.yaw(), view.yaw(), .6, "Yaw snapped at " + reach);
                    assertEquals(previous.pitch(), view.pitch(), .3, "Pitch snapped at " + reach);
                }
                previous = view;
            }
        }
    }

    @Test void closeEscortSharesOverflowWhenTheBodyNoLongerFits() {
        var lens = Projection.perspective(70, .5, true);
        Vec aim = new Vec(0, .2, .625);
        for (int angle : new int[]{65, 179, -175, -65}) {
            Vec camera = new Vec(0, .1625, -2.6).rotateY(angle);
            Pose previous = null;
            for (int i = 0; i < 80; i++) {
                Vec subject = new Vec(0, i * .01, 0);
                Pose view = Pose.lookingAt(camera, lens.frame(camera, subject, aim, .6, 1.26));
                if (previous != null) {
                    assertEquals(0, Math.IEEEremainder(view.yaw() - previous.yaw(), 360), .2);
                    assertEquals(previous.pitch(), view.pitch(), .3);
                }
                previous = view;
            }
        }
    }

    @Test void pitchedTrailKeepsIntermediateLeadAsThePlayerJumps() {
        var lens = Projection.perspective(30, 16.0 / 9, true);
        Vec camera = new Vec(2.2231309316, 2.275, -6.1080020351);
        Vec aim = new Vec(0, .2, 1.25);
        Pose previous = null;
        for (int step = 0; step <= 125; step++) {
            Vec body = new Vec(0, step / 100.0, .5);
            Pose view = Pose.lookingAt(camera, lens.frame(camera, body, aim, .6, 1.26));
            if (previous != null) {
                assertEquals(previous.yaw(), view.yaw(), .2, "Yaw snapped at " + step);
                assertEquals(previous.pitch(), view.pitch(), .2, "Pitch snapped at " + step);
            }
            if (step == 52) assertTrue(lens.fits(view, body, .6, 1.26, .93));
            previous = view;
        }
    }

    @Test void narrowPlayerPansPreserveTheirMidpointAndKeepTheBodyWithinTheLens() {
        Vec eye = new Vec(0, .55, -7);
        Vec end = new Vec(1.2, 0, 0);
        Shot pan = new Shot(Shot.Type.PAN, eye, eye, eye, end.scale(-1), end, 46);
        var lens = Projection.perspective(30, .5, true);
        assertFalse(lens.fits(pan.sample(0), Vec.ZERO, .36, 1.26, 1));
        Shot framed = lens.pan(pan, Vec.ZERO, .36, 1.26);
        assertTrue(framed.focusStart().distance(framed.focusEnd()) > .1);
        assertEquals(Vec.ZERO, framed.focus(23));
        for (int second = 0; second <= 46; second++) {
            assertTrue(lens.fits(framed.sample(second), Vec.ZERO, .36, 1.26, 1));
        }
    }
}
