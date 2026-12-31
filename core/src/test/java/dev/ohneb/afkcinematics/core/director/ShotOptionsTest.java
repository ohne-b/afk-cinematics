package dev.ohneb.afkcinematics.core.director;

import dev.ohneb.afkcinematics.core.Geometry;
import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Scene;
import dev.ohneb.afkcinematics.core.Shot;
import dev.ohneb.afkcinematics.core.Vec;
import dev.ohneb.afkcinematics.core.config.CinematicConfig;
import org.junit.jupiter.api.Test;
import java.util.EnumSet;
import java.util.Random;
import static org.junit.jupiter.api.Assertions.*;

class ShotOptionsTest {
    private static final Vec SUBJECT = new Vec(0, 1, 0);
    private static final Pose ENTRY = new Pose(new Vec(0, 1.6, 0), 0, 0);
    private static final Geometry OPEN = new Geometry() {
        public boolean clear(Vec from, Vec to, double margin) { return true; }
        public boolean visible(Vec from, Vec target, double margin) { return true; }
    };

    @Test void afkAvailabilityAccountsForTheSelectedSubjectAndStillFallback() {
        var config = new CinematicConfig();
        config.shots = EnumSet.of(Shot.Type.ANGLER, Shot.Type.TRAIL);
        for (var subject : CinematicConfig.Subject.values()) {
            config.subject = subject;
            assertFalse(config.hasAfkShots());
        }
        config.shots.add(Shot.Type.OVERHEAD);
        config.subject = CinematicConfig.Subject.SCENERY;
        assertTrue(config.hasAfkShots());
        config.subject = CinematicConfig.Subject.MIXED;
        config.playerShare = 100;
        assertTrue(config.hasAfkShots(), "Mixed can fall back to scenery");
        config.subject = CinematicConfig.Subject.PLAYER;
        assertFalse(config.hasAfkShots());
        assertEquals(0, ShotSearch.playerAttempts(config));

        config.motion = CinematicConfig.Motion.STILL;
        assertTrue(config.hasAfkShots());
        assertTrue(ShotSearch.playerAttempts(config) > 0);
        assertEquals(EnumSet.of(Shot.Type.ANGLER, Shot.Type.TRAIL, Shot.Type.OVERHEAD), config.shots);
        config.motion = CinematicConfig.Motion.GENTLE;
        config.shots.clear();
        assertTrue(config.hasAfkShots());
    }

    @Test void eachSelectedStyleHasItsOwnCameraMotion() {
        for (Shot.Type type : Shot.Type.values()) {
            if (type.sceneryOnly() || type.travelOnly() || type.fishingOnly()) continue;
            var config = new CinematicConfig();
            config.shots = EnumSet.of(type);
            Shot shot = new ShotSearch(new Scene(SUBJECT, ENTRY.position(), Scene.Kind.PLAYER, 0), 0, config, null, new Random(2)).next(OPEN);
            assertNotNull(shot, type.name());
            assertEquals(type, shot.type());
            Pose first = shot.sample(0), last = shot.sample(shot.duration());
            if (type == Shot.Type.PAN) {
                assertEquals(first.position(), last.position());
                assertTrue(Math.abs(Math.IEEEremainder(last.yaw() - first.yaw(), 360)) / shot.duration() > 2.0 / 46);
            } else if (type == Shot.Type.STILL) assertEquals(first, last);
            else assertTrue(first.position().distance(last.position()) > 0.1, type.name());
            if (type == Shot.Type.CRANE) assertTrue(Math.abs(first.position().y() - last.position().y()) / shot.duration() > 1.0 / 46);
        }
    }

    @Test void aLowCeilingFallsBackOnlyToAnEnabledStyle() {
        Geometry low = new Geometry() {
            public boolean clear(Vec from, Vec to, double margin) { return Math.max(from.y(), to.y()) + margin <= 2.5; }
            public boolean visible(Vec from, Vec target, double margin) { return true; }
        };
        var config = new CinematicConfig();
        config.shots = EnumSet.of(Shot.Type.CRANE, Shot.Type.DRIFT);
        Shot shot = find(new ShotSearch(new Scene(SUBJECT, ENTRY.position(), Scene.Kind.PLAYER, 0), 0, config, null, new Random(2)), low);
        assertNotNull(shot);
        assertEquals(Shot.Type.DRIFT, shot.type());
        config.shots = EnumSet.of(Shot.Type.CRANE);
        assertNull(find(new ShotSearch(new Scene(SUBJECT, ENTRY.position(), Scene.Kind.PLAYER, 0), 0, config, null, new Random(2)), low));
    }

    @Test void visibilityFollowsTheWholePan() {
        Geometry narrow = new Geometry() {
            public boolean clear(Vec from, Vec to, double margin) { return true; }
            public boolean visible(Vec from, Vec target, double margin) { return target.distance(SUBJECT) + margin < 0.5; }
        };
        var config = new CinematicConfig();
        config.shots = EnumSet.of(Shot.Type.PAN);
        assertNull(find(new ShotSearch(new Scene(SUBJECT, ENTRY.position(), Scene.Kind.PLAYER, 0), 0, config, null, new Random(2)), narrow));
    }

    @Test void pacingControlsDurationAndAvailableStylesAvoidImmediateRepeats() {
        var config = new CinematicConfig();
        config.shots = EnumSet.of(Shot.Type.ARC, Shot.Type.DOLLY);
        Shot reference = null;
        for (var pace : CinematicConfig.Pace.values()) {
            config.pace = pace;
            Shot shot = new ShotSearch(new Scene(SUBJECT, ENTRY.position(), Scene.Kind.PLAYER, 0), 0, config, Shot.Type.ARC, new Random(2)).next(OPEN);
            assertEquals(Shot.Type.DOLLY, shot.type());
            assertTrue(shot.duration() >= pace.minimumSeconds && shot.duration() < pace.maximumSeconds);
            if (reference != null) {
                assertEquals(0, reference.sample(3).position().distance(shot.sample(3).position()), 1e-9);
                assertEquals(0, reference.focus(3).distance(shot.focus(3)), 1e-9);
            }
            reference = shot;
        }
    }

    @Test void aShortCutKeepsTheCurvedPathAndMovingFocusAtTheirOriginalSpeed() {
        var full = new Shot(Shot.Type.ARC, new Vec(0, 3, -8), new Vec(8, 4, -8), new Vec(8, 3, 0),
            SUBJECT, SUBJECT.add(new Vec(3, 0, 0)), CinematicConfig.Pace.LONG.maximumSeconds);
        for (double duration : new double[]{6, 10, 18, 30, 46}) {
            Shot take = full.cutAfter(duration);
            assertEquals(duration, take.duration());
            for (double time = 0; time <= duration; time += .5) {
                assertEquals(0, full.sample(time).position().distance(take.sample(time).position()), 1e-9);
                assertEquals(0, full.focus(time).distance(take.focus(time)), 1e-9);
            }
            assertTrue(take.sample(duration).position().distance(take.sample(duration - .1).position()) > .01,
                "Long takes must still be moving when they cut");
        }
    }

    @Test void playerCoverageUsesWideAngledViewsAroundBothSides() {
        var views = new java.util.HashSet<Integer>();
        var distances = new java.util.HashSet<Integer>();
        var config = new CinematicConfig();
        config.shots = EnumSet.of(Shot.Type.STILL);
        var random = new Random(4);
        for (int seed = 0; seed < 64; seed++) {
            Shot shot = new ShotSearch(new Scene(SUBJECT, ENTRY.position(), Scene.Kind.PLAYER, 0), 0, config, null, random).next(OPEN);
            Vec offset = shot.start().subtract(SUBJECT);
            double distance = Math.hypot(offset.x(), offset.z());
            assertTrue(distance >= 6.999 && distance <= 14.001);
            distances.add((int)Math.round(distance));
            views.add((int)Math.round(Math.toDegrees(Math.atan2(offset.x(), -offset.z()))));
        }
        assertEquals(java.util.Set.of(25, -25, 65, -65, 115, -115, 155, -155), views);
        assertEquals(java.util.Set.of(7, 10, 14), distances);
    }

    @Test void limitedSpaceFallsBackToFiveAndAHalfBlocks() {
        Geometry limited = new Geometry() {
            public boolean clear(Vec from, Vec to, double margin) {
                return Math.max(from.distance(SUBJECT), to.distance(SUBJECT)) + margin < 6;
            }
            public boolean visible(Vec from, Vec to, double margin) { return true; }
        };
        var config = new CinematicConfig();
        config.shots = EnumSet.of(Shot.Type.STILL);
        Shot shot = find(new ShotSearch(new Scene(SUBJECT, ENTRY.position(), Scene.Kind.PLAYER, 0), 0, config, null, new Random(4)), limited);
        assertNotNull(shot, "The previous wide distance must remain available when farther views are blocked");
        Vec offset = shot.start().subtract(SUBJECT);
        assertEquals(5.5, Math.hypot(offset.x(), offset.z()), 1e-9);
    }

    @Test void overheadIsAvailableForSceneryButNeverForThePlayer() {
        var config = new CinematicConfig();
        config.shots = EnumSet.of(Shot.Type.OVERHEAD);
        assertTrue(new ShotSearch(new Scene(SUBJECT, ENTRY.position(), Scene.Kind.PLAYER, 0), 0, config, null, new Random(1)).exhausted());
        var scene = new Scene(SUBJECT, SUBJECT.add(new Vec(0, 4, -8)), Scene.Kind.LANDSCAPE, 1);
        assertNotNull(find(new ShotSearch(scene, 0, config, null, new Random(1)), OPEN));
    }

    private static Shot find(ShotSearch search, Geometry geometry) {
        for (int attempt = 0; attempt < 100 && !search.exhausted(); attempt++) {
            Shot shot = search.next(geometry);
            if (shot != null) return shot;
        }
        assertTrue(search.exhausted());
        return null;
    }
}
