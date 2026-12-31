package dev.ohneb.afkcinematics.core.director;

import dev.ohneb.afkcinematics.core.Geometry;
import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Scene;
import dev.ohneb.afkcinematics.core.Shot;
import dev.ohneb.afkcinematics.core.Vec;
import dev.ohneb.afkcinematics.core.config.CinematicConfig;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class ShotVarietyTest {
    private static final Pose ENTRY = new Pose(Vec.ZERO, 0, 0);
    private static final Geometry OPEN = new Geometry() {
        public boolean clear(Vec from, Vec to, double margin) { return true; }
        public boolean visible(Vec from, Vec to, double margin) { return true; }
    };

    @Test void anotherRoundChangesMoveOrderWithoutSkippingOrRepeatingAtTheBoundary() {
        verifyRounds(Scene.Kind.PLAYER, EnumSet.of(Shot.Type.ARC, Shot.Type.PAN, Shot.Type.DOLLY, Shot.Type.CRANE));
        verifyRounds(Scene.Kind.BOAT, EnumSet.of(Shot.Type.TRAIL, Shot.Type.LEAD, Shot.Type.ESCORT, Shot.Type.BROADSIDE));
        verifyRounds(Scene.Kind.FISHING, EnumSet.of(Shot.Type.ANGLER, Shot.Type.FLOAT, Shot.Type.CAST_LINE));
    }

    private static void verifyRounds(Scene.Kind kind, EnumSet<Shot.Type> enabled) {
        var config = new CinematicConfig();
        config.subject = CinematicConfig.Subject.PLAYER;
        config.shots = enabled.clone();
        // Planted shots need a moving rig and must not hold up the available boat views.
        if (kind == Scene.Kind.BOAT) config.shots.add(Shot.Type.PASS_BY);
        var random = new Random(31);
        var history = new ShotHistory();
        var orders = new HashSet<List<Shot.Type>>();
        for (int round = 0; round < 8; round++) {
            var order = new ArrayList<Shot.Type>();
            for (int i = 0; i < enabled.size(); i++) {
                Shot.Type previous = history.lastType();
                Shot shot = next(kind, config, history, random);
                assertNotEquals(previous, shot.type());
                order.add(shot.type());
            }
            assertEquals(enabled, EnumSet.copyOf(order));
            orders.add(order);
        }
        assertTrue(orders.size() > 1, "The first " + kind + " shuffle repeated forever");
    }

    @Test void repeatedPlayerViewsKeepTheMiddleDistanceAndVaryTheAngles() {
        var config = new CinematicConfig();
        config.subject = CinematicConfig.Subject.PLAYER;
        config.shots = EnumSet.of(Shot.Type.STILL);
        var history = new ShotHistory();
        var random = new Random(31);
        var positions = new ArrayList<Vec>();
        int middle = 0, repeats = 0;
        for (int i = 0; i < 128; i++) {
            Vec eye = next(Scene.Kind.PLAYER, config, history, random).start();
            if (i > 0) assertTrue(eye.distance(positions.getLast()) > 1);
            if (Math.round(eye.length()) == 10) middle++;
            // Eight compass angles at two extreme distances used to repeat in a fixed loop.
            if (i >= 16 && eye.distance(positions.get(i - 16)) < .1) repeats++;
            positions.add(eye);
        }
        assertTrue(middle > 12, "The middle distance fell out of the rotation");
        assertTrue(repeats < 56, "Stationary views fell into the same sixteen-shot loop");
    }

    private static Shot next(Scene.Kind kind, CinematicConfig config, ShotHistory history, Random random) {
        var planner = new ShotPlanner(Vec.ZERO, ENTRY, 0, config, history, random, kind,
            kind == Scene.Kind.FISHING ? new Vec(0, 0, 10) : null);
        while (!planner.exhausted()) {
            var plan = planner.next(OPEN);
            if (plan != null) {
                history.add(plan.scene(), plan.shot());
                return plan.shot();
            }
        }
        throw new AssertionError("Open terrain should always permit a shot");
    }
}
