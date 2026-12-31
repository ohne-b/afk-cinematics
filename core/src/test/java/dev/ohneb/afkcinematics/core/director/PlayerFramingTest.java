package dev.ohneb.afkcinematics.core.director;

import dev.ohneb.afkcinematics.core.CameraPath;
import dev.ohneb.afkcinematics.core.Geometry;
import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Projection;
import dev.ohneb.afkcinematics.core.Scene;
import dev.ohneb.afkcinematics.core.Shot;
import dev.ohneb.afkcinematics.core.Vec;
import dev.ohneb.afkcinematics.core.config.CinematicConfig;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class PlayerFramingTest {
    private static final Vec SUBJECT = new Vec(14, 64, -10);
    private static final Vec EYE = SUBJECT.add(new Vec(7, .55, 0));
    private static final Shot STILL = new Shot(Shot.Type.STILL, CameraPath.line(EYE, EYE), SUBJECT, SUBJECT, 10);
    private static final double WIDTH = .36, HEIGHT = 1.26;

    private static PlayerFraming screen(double fov, double aspect) {
        return new PlayerFraming(Projection.perspective(fov, aspect, true), WIDTH, HEIGHT);
    }

    @Test void leavesSpaceInFrontOfTheFaceAndNeverMovesAStill() {
        var screen = screen(70, 16.0 / 9);
        Shot first = screen.compose(STILL, SUBJECT, 0);
        Shot reverse = screen.compose(STILL, SUBJECT, 180);
        assertTrue(first.focusStart().z() > SUBJECT.z() + 1.5);
        assertTrue(reverse.focusStart().z() < SUBJECT.z() - 1.5);
        assertEquals(first.sample(0), first.sample(10));
        assertEquals(STILL.path(), first.path());
        Shot headOn = screen.compose(STILL, SUBJECT, 90);
        assertEquals(SUBJECT.z(), headOn.focusStart().z(), 1e-8);
    }

    @Test void conservesLookRoomAcrossLensesAndFitsBothSidesOfAnOrbit() {
        var scene = new Scene(SUBJECT, EYE, Scene.Kind.PLAYER, 0);
        var config = new CinematicConfig();
        config.pace = CinematicConfig.Pace.LONG;
        for (int bearing = 0; bearing < 360; bearing += 30) {
            Shot orbit = CameraMove.compose(scene, Shot.Type.ARC, EYE.subtract(SUBJECT).rotateY(bearing),
                new Vec(0, 0, 1), 5.5, config, new Random(bearing));
            for (double aspect : new double[]{.5, 1, 16.0 / 9, 3.5}) {
                for (double fov : new double[]{30, 70, 110, 140}) {
                    PlayerFraming screen = screen(fov, aspect);
                    Shot framed = screen.compose(orbit, SUBJECT, 0);
                    assertSame(orbit.path(), framed.path());
                    for (int i = 0; i <= 120; i++) {
                        Pose pose = framed.sample(framed.duration() * i / 120);
                        assertTrue(screen.lens().fits(pose, SUBJECT, WIDTH, HEIGHT, 1), pose.toString());
                    }
                }
            }
        }
        assertTrue(screen(30, .5).compose(STILL, SUBJECT, 0).focusStart().z() > SUBJECT.z());
    }

    @Test void closeMovesDoNotCropTheFeetAtTheNarrowestLens() {
        var config = new CinematicConfig();
        config.subject = CinematicConfig.Subject.PLAYER;
        config.letterbox = true;
        config.useGameFov = false;
        config.customFov = 30;
        var viewport = screen(30, .5);
        var open = new Geometry() {
            public boolean clear(Vec from, Vec to, double margin) { return true; }
            public boolean visible(Vec from, Vec to, double margin) { return true; }
        };
        Vec center = SUBJECT.subtract(new Vec(0, .27, 0));
        for (Shot.Type type : config.afkShots(false)) {
            config.shots = EnumSet.of(type);
            var shot = new ShotPlanner(SUBJECT, new Pose(EYE, 0, 0), 0, config, new ShotHistory(),
                new Random(2)).next(open).shot();
            Shot framed = viewport.compose(shot, SUBJECT, 0);
            for (int i = 0; i <= 100; i++) {
                Pose eye = framed.sample(shot.duration() * i / 100);
                assertTrue(viewport.lens().fits(eye, center, .3, .9, 1), type.name());
            }
        }
    }

    @Test void smallRipplesSettleAndVerticalDriftTiltsWithoutMovingTheCamera() {
        var screen = screen(30, .5);
        Shot composed = screen.compose(STILL, SUBJECT, 0);
        assertSame(composed, screen.follow(composed, SUBJECT, SUBJECT));
        Vec ripple = SUBJECT.add(new Vec(0, .02, 0));
        Shot settled = screen.follow(composed, SUBJECT, ripple);
        assertTrue(settled.focusStart().distance(composed.focusStart()) < .001);
        Vec lower = SUBJECT.add(new Vec(0, -1.5, 0));
        Shot tilted = screen.follow(composed, SUBJECT, lower);
        assertSame(composed.path(), tilted.path());
        assertTrue(tilted.sample(0).pitch() > composed.sample(0).pitch() + 10);
        assertTrue(screen.lens().fits(tilted.sample(0), lower, WIDTH, HEIGHT, .98));
    }

    @Test void anApproachingBodyOnlyPushesBackAsFarAsTheLensRequires() {
        var screen = screen(30, .5);
        Shot composed = screen.compose(STILL, SUBJECT, 0);
        Vec previous = EYE;
        for (int step = 1; step <= 40; step++) {
            Vec live = SUBJECT.add(new Vec(.05 * step, 0, 0));
            Shot actual = screen.follow(composed, SUBJECT, live);
            assertTrue(screen.lens().fits(actual.sample(0), live, WIDTH, HEIGHT, .98));
            assertTrue(previous.distance(actual.start()) < .06);
            previous = actual.start();
        }
        assertTrue(previous.distance(EYE) > .5);
        assertTrue(previous.distance(EYE) < 2);
    }

    @Test void aWallBesideTheActorCanRemoveLookRoomButNeverHideTheActor() {
        var world = new Geometry() {
            boolean actorBlocked;
            public boolean clear(Vec from, Vec to, double margin) { return true; }
            public boolean visible(Vec from, Vec to, double margin) { return !actorBlocked && SUBJECT.equals(to); }
        };
        var session = player(world);
        session.viewport(70, 16.0 / 9, true, WIDTH, HEIGHT);
        session.tick(0);
        assertNotNull(session.frame(0));
        assertEquals(SUBJECT, session.focus());
        world.actorBlocked = true;
        assertNull(session.frame(1));
        assertTrue(session.ended());
    }

    @Test void aWallBeyondTheActorStillAllowsACompactProfile() {
        var alcove = new Geometry() {
            public boolean clear(Vec from, Vec to, double margin) { return true; }
            public boolean visible(Vec from, Vec to, double margin) { return to.distance(SUBJECT) + margin < .5; }
        };
        var scene = new Scene(SUBJECT, EYE, Scene.Kind.PLAYER, 0);
        var checks = new ShotValidation(alcove, SUBJECT, 0);
        var viewport = screen(70, 16.0 / 9);
        Shot compact = checks.destination(STILL, scene, viewport, null);
        assertNotNull(compact);
        assertSame(STILL.path(), compact.path());
        assertTrue(compact.focusStart().z() > SUBJECT.z() + .2);
        assertTrue(compact.focusStart().distance(SUBJECT) < .5);
        assertTrue(viewport.lens().fits(compact.sample(0), SUBJECT, WIDTH, HEIGHT, .98));
    }

    @Test void recomposesOnlyOnViewportChangeAndNeverDuringACapture() {
        var world = new Geometry() {
            int paths;
            public boolean clear(Vec from, Vec to, double margin) { return true; }
            public boolean visible(Vec from, Vec to, double margin) { return true; }
            @Override public boolean valid(Shot shot, Vec entry, Vec... subjects) {
                paths++;
                return Geometry.super.valid(shot, entry, subjects);
            }
        };
        var session = player(world);
        session.viewport(70, 16.0 / 9, true, WIDTH, HEIGHT);
        session.tick(0);
        Pose first = session.frame(0);
        int checks = world.paths;
        assertNotNull(first);
        assertNotEquals(SUBJECT, session.focus());
        for (int i = 1; i < 10; i++) {
            session.viewport(70, 16.0 / 9, true, WIDTH, HEIGHT);
            assertEquals(first, session.frame(i));
        }
        assertEquals(checks, world.paths);
        session.beginCapture(10);
        session.viewport(30, .5, true, WIDTH, HEIGHT);
        assertEquals(first, session.frame(15));
        assertEquals(checks, world.paths);
        session.endCapture(20);
        Pose portrait = session.frame(21);
        assertEquals(first.position(), portrait.position());
        assertTrue(screen(30, .5).lens().fits(portrait, SUBJECT, WIDTH, HEIGHT, 1));
        assertEquals(checks + 1, world.paths);
    }

    private static CinematicSession player(Geometry world) {
        var config = new CinematicConfig();
        config.subject = CinematicConfig.Subject.PLAYER;
        config.shots = EnumSet.of(Shot.Type.STILL);
        return new CinematicSession(SUBJECT, new Pose(SUBJECT, 0, 0), 0, config, world, new Random(2));
    }
}
