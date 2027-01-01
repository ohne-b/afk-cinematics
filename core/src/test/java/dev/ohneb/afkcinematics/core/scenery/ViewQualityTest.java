package dev.ohneb.afkcinematics.core.scenery;

import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Vec;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ViewQualityTest {
    @Test void prefersLayeredViewsToCloseWallsAndGround() {
        double layered = score(32, 32, 20, 8, 18, 24, 4, 7, 10);
        assertTrue(layered > score(6, 6, 6, 6, 6, 6, 6, 6, 6));
        assertTrue(layered > score(32, 32, 32, 32, 32, 32, 32, 32, 32));
        assertTrue(layered > score(3, 4, 3, 2, 4, 2, 1, 2, 1));
        assertEquals(0, score(1, 2, 1, 1, 1, 2, 1, 1, 1));
    }

    @Test void aForegroundSilhouetteAddsDepthOnEitherSideOfTheFrame() {
        double plain = score(32, 32, 32, 21, 21, 21, 7, 7, 7);
        double left = score(7, 32, 32, 6, 23, 32, 4, 12, 10);
        double right = score(32, 32, 7, 32, 23, 6, 10, 12, 4);
        assertEquals(left, right, 1e-12);
        assertTrue(left > plain + 1);
        assertTrue(plain > score(32, 32, 32, 32, 3, 32, 6, 6, 6) + 1);
        assertTrue(plain > score(32, 32, 32, 32, 32, 32, 32, 32, 32) + 1);
    }

    @Test void skyAboveABankDoesNotMakeTheBankAnOpenView() {
        double bank = score(32, 32, 32, 6, 8, 7, 4, 4, 4);
        double clearing = score(32, 32, 32, 6, 18, 7, 4, 4, 4);
        double trail = score(32, 32, 32, 6, 8, 24, 4, 4, 4);
        assertTrue(bank > 0 && bank < 4.5, "A sheltered view is a fallback when no better shot exists");
        assertTrue(clearing > bank + 2);
        assertTrue(trail > bank + 1.5, "An opening beside the subject still gives the eye a way through");
    }

    @Test void aFlatWallDoesNotGainParallaxFromTheLens() {
        var pose = new Pose(new Vec(3, -2, 0), 145, 18);
        for (double aspect : new double[]{.5, 16.0 / 9, 21.0 / 9}) {
            Vec[] rays = ViewQuality.directions(pose, 85, aspect, true);
            for (Vec ray : rays) {
                double distance = 10 / ray.dot(rays[4]);
                assertEquals(10, ViewQuality.forwardDepth(rays[4], ray, distance), 1e-12);
                assertEquals(-1, ViewQuality.forwardDepth(rays[4], ray, -1));
                assertEquals(ViewQuality.RANGE, ViewQuality.forwardDepth(rays[4], ray, ViewQuality.RANGE));
            }
        }
    }

    @Test void invalidSamplesDoNotBecomeAnInfiniteScore() {
        assertTrue(Double.isFinite(score(32, 32, 32, Double.NaN, 12, Double.POSITIVE_INFINITY, 4, 4, 4)));
        assertEquals(score(32, 32, 32, -1, 16, 16, 2, 2, 2),
            score(32, 32, 32, Double.POSITIVE_INFINITY, 16, 16, 2, 2, 2));
        assertEquals(score(32, 32, 32, 32, 32, 32, 6, 6, 6), score(64, 64, 64, 64, 64, 64, 6, 6, 6));
    }

    @Test void raysFollowTheCameraAndVisibleFrame() {
        var pose = new Pose(new Vec(4, 7, 9), 83, -25);
        Vec[] wide = ViewQuality.directions(pose, 65, 21.0 / 9, false);
        Vec[] narrow = ViewQuality.directions(pose, 65, 0.5, true);
        assertTrue(wide[4].distance(pose.lookAhead(1).subtract(pose.position())) < 1e-12);
        for (Vec ray : wide) assertEquals(1, ray.length(), 1e-12);
        assertTrue(wide[3].distance(wide[5]) > narrow[3].distance(narrow[5]));
        assertTrue(wide[1].distance(wide[7]) > narrow[1].distance(narrow[7]));
    }

    @Test void unloadedTerrainNeverCountsAsDistantScenery() {
        assertEquals(0, score(-1, -1, -1, 8, 8, 8, 4, 4, 4));
        assertEquals(0, score(32, 32, 32, 12, -1, 12, 6, 6, 6));
        assertTrue(score(32, 32, 32, 12, 12, 12, 6, 6, 6)
            > score(-1, 32, -1, 12, 12, 12, 6, 6, 6));
    }

    @Test void downwardSurfaceViewsHaveALowerPreferenceWithoutExcludingCaves() {
        double[] depth = {16, 14, 12, 10, 8, 8, 5, 5, 5};
        assertTrue(ViewQuality.score(depth, 10, true) > ViewQuality.score(depth, 55, true));
        assertEquals(ViewQuality.score(depth, 10, false), ViewQuality.score(depth, 55, false));
        assertTrue(ViewQuality.score(depth, 55, false) > 0);
    }

    private static double score(double... depth) { return ViewQuality.score(depth, 10, true); }
}
