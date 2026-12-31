package dev.ohneb.afkcinematics.core.director;

import dev.ohneb.afkcinematics.core.Geometry;
import dev.ohneb.afkcinematics.core.Scene;
import dev.ohneb.afkcinematics.core.Shot;
import dev.ohneb.afkcinematics.core.Vec;
import dev.ohneb.afkcinematics.core.config.CinematicConfig;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class CameraMoveTest {
    private static final Vec SUBJECT = new Vec(14, 64, -7);
    private static final Scene LANDSCAPE = new Scene(SUBJECT, SUBJECT.add(new Vec(0, 2, -12)), Scene.Kind.LANDSCAPE, 8);
    private static final Geometry OPEN = new Geometry() {
        public boolean clear(Vec from, Vec to, double margin) { return true; }
        public boolean visible(Vec from, Vec to, double margin) { return true; }
    };

    @Test void everyPacePansAcrossTheSubjectAtTheSameSpeed() {
        var config = new CinematicConfig();
        config.shots = EnumSet.of(Shot.Type.PAN);
        var player = new Scene(SUBJECT, SUBJECT, Scene.Kind.PLAYER, 0);
        for (Scene scene : new Scene[]{player, LANDSCAPE}) {
            Shot reference = new ShotSearch(scene, 30, config, null, new Random(2)).next(OPEN);
            double speed = reference.focusStart().distance(reference.focusEnd()) / reference.duration();
            assertTrue(speed > 0);
            for (var pace : CinematicConfig.Pace.values()) {
                config.pace = pace;
                Shot shot = new ShotSearch(scene, 30, config, null, new Random(2)).next(OPEN);
                assertEquals(shot.start(), shot.end());
                assertEquals(0, shot.focus(shot.duration() / 2).distance(SUBJECT), 1e-10);
                assertEquals(speed, shot.focusStart().distance(shot.focusEnd()) / shot.duration(), 1e-10);
            }
        }
    }

    @Test void anOrbitAtMaximumRangeKeepsItsDistanceThroughTheMiddle() {
        var config = new CinematicConfig();
        config.shots = EnumSet.of(Shot.Type.ARC);
        config.pace = CinematicConfig.Pace.LONG;
        for (int seed = 0; seed < 16; seed++) {
            Shot shot = new ShotSearch(LANDSCAPE, 0, config, null, new Random(seed)).next(OPEN);
            double radius = shot.start().distance(SUBJECT);
            assertTrue(shot.start().distance(shot.end()) > 2);
            for (int frame = 0; frame <= 60; frame++) {
                Vec position = shot.sample(shot.duration() * frame / 60).position();
                assertEquals(radius, position.distance(SUBJECT), .02);
                assertTrue(Math.hypot(position.x() - SUBJECT.x(), position.z() - SUBJECT.z()) <= 12.000001);
            }
        }
    }

    @Test void reducedMotionScalesTheActualMoveAfterAccountingForDistanceLimits() {
        var config = new CinematicConfig();
        for (Shot.Type type : new Shot.Type[]{Shot.Type.TRAVERSE, Shot.Type.PULL_AWAY, Shot.Type.DRIFT}) {
            config.shots = EnumSet.of(type);
            config.motion = CinematicConfig.Motion.GENTLE;
            Shot normal = new ShotSearch(LANDSCAPE, 0, config, null, new Random(1)).next(OPEN);
            config.motion = CinematicConfig.Motion.REDUCED;
            Shot reduced = new ShotSearch(LANDSCAPE, 0, config, null, new Random(1)).next(OPEN);
            assertEquals(normal.start(), reduced.start());
            assertEquals(0, normal.start().lerp(normal.end(), .3).distance(reduced.end()), 1e-10, type.name());
        }
    }

    @Test void allLandscapeMovesGetATurnEvenWhenThereAreMoreMovesThanRecentViews() {
        var config = new CinematicConfig();
        var history = new ShotHistory();
        var random = new Random(43);
        var eligible = EnumSet.copyOf(ShotSearch.stylesFor(LANDSCAPE, config));
        assertTrue(eligible.size() > 12);
        for (int cycle = 0; cycle < 2; cycle++) {
            var used = EnumSet.noneOf(Shot.Type.class);
            for (int take = 0; take < eligible.size(); take++) {
                var search = new ShotSearch(LANDSCAPE, 0, config, history.lastType(), random);
                search.prioritize(history);
                Shot shot = search.next(OPEN);
                assertNotNull(shot);
                assertTrue(used.add(shot.type()), "Repeated " + shot.type() + " before all clear moves played");
                history.add(LANDSCAPE, shot);
            }
            assertEquals(eligible, used);
        }
    }
}
