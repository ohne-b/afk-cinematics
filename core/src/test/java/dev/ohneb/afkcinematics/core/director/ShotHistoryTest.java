package dev.ohneb.afkcinematics.core.director;

import dev.ohneb.afkcinematics.core.CameraPath;
import dev.ohneb.afkcinematics.core.Geometry;
import dev.ohneb.afkcinematics.core.Scene;
import dev.ohneb.afkcinematics.core.Shot;
import dev.ohneb.afkcinematics.core.Vec;
import dev.ohneb.afkcinematics.core.config.CinematicConfig;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Random;

import static dev.ohneb.afkcinematics.core.Shot.Type.*;
import static org.junit.jupiter.api.Assertions.*;

class ShotHistoryTest {
    private static final Scene RIDGE = new Scene(Vec.ZERO, new Vec(0, 2, -10), Scene.Kind.LANDSCAPE, 8);
    private static final Geometry OPEN = new Geometry() {
        public boolean clear(Vec from, Vec to, double margin) { return true; }
        public boolean visible(Vec from, Vec to, double margin) { return true; }
    };

    @Test void exitFramesMatterEvenWhenTheMoveOpenedFarAway() {
        var history = new ShotHistory();
        Vec start = new Vec(-17, 2, -10);
        Shot pass = new Shot(TRAVERSE, CameraPath.line(start, RIDGE.vantage()), new Vec(-17, 0, 0), Vec.ZERO, 36);
        history.add(RIDGE, pass);
        assertEquals(10, history.viewPenalty(pass.sample(0), true));
        assertEquals(10, history.viewPenalty(pass.sample(36), true));
        assertEquals(0, history.viewPenalty(pass.sample(36), false));
        var opposite = new Scene(Vec.ZERO, new Vec(0, 2, 10), Scene.Kind.LANDSCAPE, 7);
        assertTrue(history.sceneScore(opposite) > history.sceneScore(RIDGE));
    }

    @Test void advancingMidPassPenalizesTheLastVisibleFrameInsteadOfTheUnseenFinish() {
        var history = new ShotHistory();
        var start = new Vec(-18, 2, -10);
        var end = new Vec(18, 2, -10);
        var pass = new Shot(TRAVERSE, CameraPath.line(start, end), new Vec(-18, 0, 0), new Vec(18, 0, 0), 40);
        history.add(RIDGE, pass);
        assertEquals(0, history.viewPenalty(pass.sample(20), true));
        history.departing(pass.sample(20));
        assertEquals(10, history.viewPenalty(pass.sample(0), true));
        assertEquals(10, history.viewPenalty(pass.sample(20), true));
        assertEquals(0, history.viewPenalty(pass.sample(40), true));
        assertEquals(TRAVERSE, history.lastType());
        assertSame(RIDGE, history.lastLandscape());
    }

    @Test void varyMotionBeforeRepeatingAndDoNotStarveAnUnusedMove() {
        var history = new ShotHistory();
        var choices = new ArrayList<>(List.of(FLY_THROUGH, PULL_AWAY, REVEAL, PAN));
        history.add(RIDGE, reference(FLY_THROUGH));
        history.prioritize(choices);
        assertEquals(List.of(REVEAL, PAN, PULL_AWAY, FLY_THROUGH), choices);
        history.add(RIDGE, reference(REVEAL));
        history.add(RIDGE, reference(PAN));
        history.prioritize(choices);
        assertEquals(PULL_AWAY, choices.getFirst());
    }

    @Test void aSingleLandmarkStillGetsDifferentAnglesWithOnlyStillSelected() {
        var history = new ShotHistory();
        var config = new CinematicConfig();
        config.shots = EnumSet.of(STILL);
        var views = new ArrayList<Vec>();
        for (int take = 0; take < 3; take++) {
            var search = new ShotSearch(RIDGE, 0, config, history.lastType(), new Random(take));
            search.prioritize(history);
            var shot = search.next(OPEN);
            assertNotNull(shot);
            assertTrue(views.stream().allMatch(previous -> previous.distance(shot.start()) >= 5));
            views.add(shot.start());
            history.add(RIDGE, shot);
        }
        assertEquals(RIDGE.vantage(), views.getFirst());
    }

    @Test void aClearOpeningPrefersTheFaceAndKeepsBothSidesAvailable() {
        var scene = new Scene(Vec.ZERO, Vec.ZERO, Scene.Kind.PLAYER, 0);
        var config = new CinematicConfig();
        config.shots = EnumSet.of(STILL);
        for (int bearing : new int[]{0, 90, 150, -45}) {
            boolean left = false, right = false;
            for (int seed = 0; seed < 32; seed++) {
                var search = new ShotSearch(scene, bearing, config, null, new Random(seed));
                search.prioritize(new ShotHistory());
                Vec local = search.next(OPEN).start().rotateY(-bearing);
                assertTrue(local.z() > 0);
                if (local.x() > 0) right = true;
                if (local.x() < 0) left = true;
            }
            assertTrue(left && right);
        }
    }

    private static Shot reference(Shot.Type type) {
        return new Shot(type, CameraPath.line(RIDGE.vantage(), RIDGE.vantage()), Vec.ZERO, Vec.ZERO, 30);
    }
}
