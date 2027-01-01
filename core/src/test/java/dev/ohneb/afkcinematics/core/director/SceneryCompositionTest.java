package dev.ohneb.afkcinematics.core.director;

import dev.ohneb.afkcinematics.core.Geometry;
import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Scene;
import dev.ohneb.afkcinematics.core.Shot;
import dev.ohneb.afkcinematics.core.Vec;
import dev.ohneb.afkcinematics.core.config.CinematicConfig;
import dev.ohneb.afkcinematics.core.scenery.ViewQuality;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class SceneryCompositionTest {
    private static final Scene FIRST = new Scene(Vec.ZERO, new Vec(0, 1, -8), Scene.Kind.LANDSCAPE, 8);
    private static final Scene SECOND = new Scene(new Vec(15, 0, 0), new Vec(15, 1, -8), Scene.Kind.LANDSCAPE, 7);

    private static class Landscape implements Geometry {
        int qualitySamples;
        @Override public boolean clear(Vec from, Vec to, double margin) { return true; }
        @Override public boolean visible(Vec from, Vec to, double margin) { return true; }
        @Override public Scene scenery(Vec anchor, Pose original, double bearing, int probe) {
            return switch (probe) {
                case 0 -> FIRST;
                case 1 -> SECOND;
                default -> null;
            };
        }
        @Override public double viewQuality(Pose view) {
            // The first location is clear at the edges but faces a wall halfway through each pan.
            qualitySamples++;
            if (view.position().x() >= 10) return 6;
            return Math.abs(Math.IEEEremainder(view.yaw(), 30)) < .01 ? 0 : 9;
        }
    }

    private static ShotPlanner.Plan choose(Geometry world) {
        return choose(world, Shot.Type.PAN);
    }

    private static ShotPlanner.Plan choose(Geometry world, Shot.Type type) {
        var config = new CinematicConfig();
        config.shots = EnumSet.of(type);
        config.subject = CinematicConfig.Subject.SCENERY;
        var planner = new ShotPlanner(Vec.ZERO, new Pose(Vec.ZERO, 0, 0), 0, config, new ShotHistory(), new Random(2));
        for (int step = 0; step < ScenerySearch.STEPS && !planner.exhausted(); step++) {
            var plan = planner.next(world);
            if (plan != null) return plan;
        }
        fail("No view within the advertised search budget");
        return null;
    }

    @Test void ranksTheActualMidpointEvenIfTheFirstProbeLookedBetter() {
        var landscape = new Landscape();
        assertSame(SECOND, choose(landscape).scene());
        assertEquals(12, landscape.qualitySamples);
    }

    @Test void looksForForegroundObstructionsBetweenTheOpeningAndMidpointOfALongDrive() {
        var landscape = new Landscape() {
            @Override public double viewQuality(Pose view) {
                qualitySamples++;
                if (view.position().x() >= 10) return 6;
                // The path is safe but a nearby bank fills the frame briefly. Every
                // direction from the first site crosses it at a quarter of the drive.
                double radius = Math.hypot(view.position().x(), view.position().z());
                return radius > 5.5 && radius < 6.6 ? 0 : 9;
            }
        };
        assertSame(SECOND, choose(landscape, Shot.Type.FLY_THROUGH).scene());
        assertTrue(landscape.qualitySamples <= 20, "At most five grids per clear move");
    }

    @Test void aStillNeedsOnlyOneGridEvenAtTheMostDistantViewpoint() {
        var landscape = new Landscape() {
            @Override public double viewQuality(Pose view) { qualitySamples++; return 8; }
        };
        assertSame(FIRST, choose(landscape, Shot.Type.STILL).scene());
        assertEquals(1, landscape.qualitySamples);
    }

    @Test void safetyAlwaysWinsAndTheBestClearFallbackSurvives() {
        var landscape = new Landscape() {
            @Override public boolean clear(Vec from, Vec to, double margin) { return from.x() < 5 && to.x() < 5; }
            @Override public double viewQuality(Pose view) { return 0; }
        };
        assertSame(FIRST, choose(landscape).scene());
    }

    @Test void nearFloorIsLessDistractingThanASideWall() {
        double[] floor = {32, 32, 32, 14, 16, 18, 1, 2, 1};
        double[] wall = {1, 32, 32, 2, 16, 18, 1, 14, 32};
        assertTrue(ViewQuality.score(floor, 4, true) > ViewQuality.score(wall, 4, true) + 1);
    }

    @Test void liveSubjectMustFitTheCroppedLensAfterMoving() {
        Pose pose = new Pose(new Vec(0, 0, -5), 0, 0);
        Vec shifted = new Vec(2, 0, 0);
        assertTrue(ViewQuality.frames(pose, Vec.ZERO, .9, 1.4, 30, .5, true));
        assertFalse(ViewQuality.frames(pose, shifted, .9, 1.4, 30, .5, true));
        assertTrue(ViewQuality.frames(pose, shifted, .9, 1.4, 70, 16.0 / 9, true));
    }
}
