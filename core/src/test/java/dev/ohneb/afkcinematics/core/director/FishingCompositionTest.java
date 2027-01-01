package dev.ohneb.afkcinematics.core.director;

import dev.ohneb.afkcinematics.core.Geometry;
import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Projection;
import dev.ohneb.afkcinematics.core.Scene;
import dev.ohneb.afkcinematics.core.Shot;
import dev.ohneb.afkcinematics.core.Vec;
import dev.ohneb.afkcinematics.core.config.CinematicConfig;
import dev.ohneb.afkcinematics.core.travel.MovingGeometry;

import java.util.EnumSet;
import java.util.Random;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FishingCompositionTest {
    private static final Vec PLAYER = new Vec(0, 1.15, 0), BOBBER = new Vec(0, .1, 8);
    private static final EnumSet<Shot.Type> STYLES = EnumSet.of(Shot.Type.ANGLER, Shot.Type.FLOAT, Shot.Type.CAST_LINE);

    private static class Water implements Geometry {
        @Override public boolean clear(Vec from, Vec to, double margin) { return Math.min(from.y(), to.y()) >= .25 + margin; }
        @Override public boolean visible(Vec from, Vec to, double margin) { return from.distance(to) + 2 * margin <= 32; }
    }

    @Test void sideShoulderAndWaterlineViewsKeepTheirOwnForeground() {
        var config = new CinematicConfig();
        var random = new Random(12);
        for (Shot.Type style : STYLES) {
            config.shots = EnumSet.of(style);
            var history = new ShotHistory();
            double lowest = Double.POSITIVE_INFINITY, highest = Double.NEGATIVE_INFINITY;
            boolean left = false, right = false;
            for (int i = 0; i < 12; i++) {
                var plan = plan(BOBBER, config, new Water(), history, random);
                assertEquals(BOBBER, plan.scene().focus());
                assertEquals(style, plan.shot().type());
                Vec eye = plan.shot().start();
                lowest = Math.min(lowest, eye.y());
                highest = Math.max(highest, eye.y());
                left |= eye.x() < 0;
                right |= eye.x() > 0;
                switch (style) {
                    case FLOAT -> {
                        assertTrue(eye.z() > BOBBER.z());
                        assertTrue(eye.y() > BOBBER.y() && eye.y() < BOBBER.y() + 1.3);
                    }
                    case CAST_LINE -> assertTrue(eye.z() < PLAYER.z() && eye.y() > PLAYER.y());
                    case ANGLER -> assertTrue(Math.abs(eye.x()) > Math.abs(eye.z() - BOBBER.z() / 2));
                    default -> fail();
                }
                history.add(plan.scene(), plan.shot());
            }
            assertTrue(left && right, style.name());
            assertTrue(highest - lowest > .5, style.name());
            if (style != Shot.Type.CAST_LINE) assertTrue(lowest < PLAYER.y(), style.name());
        }
    }

    @Test void aLowOpeningOnOnlyOneSideStillGivesTheWholeCastAView() {
        var gap = new Water() {
            @Override public boolean clear(Vec a, Vec b, double margin) {
                return super.clear(a, b, margin) && Math.min(a.x(), b.x()) > margin && Math.max(a.y(), b.y()) + margin < 1;
            }
        };
        var config = new CinematicConfig();
        config.shots = EnumSet.of(Shot.Type.ANGLER);
        var plan = plan(BOBBER, config, gap, new ShotHistory(), new Random(0));
        assertTrue(plan.shot().start().x() > 0);
        assertTrue(plan.shot().start().y() < 1);
    }

    @Test void bothEndsStayInsideTheLetterboxThroughTheFullArc() {
        var config = new CinematicConfig();
        config.letterbox = true;
        config.pace = CinematicConfig.Pace.LONG;
        var rig = new MovingGeometry(new Water(), Vec.ZERO, 0);
        for (double aspect : new double[]{.5, 16.0 / 9}) {
            for (double fov : new double[]{30, 70, 110}) {
                rig.viewport(fov, aspect, true, .6, 1.3);
                var lens = Projection.perspective(fov, aspect, true);
                for (double length : new double[]{3, 8, 16, 23.5}) {
                    Vec bobber = new Vec(0, .1, length).rotateY(38);
                    for (Shot.Type style : STYLES) {
                        config.shots = EnumSet.of(style);
                        var shot = plan(bobber, config, rig, new ShotHistory(), new Random(11)).shot();
                        assertTrue(shot.inRange(PLAYER));
                        for (int step = 0; step <= 40; step++) {
                            var pose = shot.sample(shot.duration() * step / 40);
                            assertTrue(lens.fits(pose, PLAYER, .6, 1.3, .92), style.name());
                            assertTrue(lens.fits(pose, bobber, .25, .25, .92), style.name());
                        }
                    }
                }
            }
        }
    }

    @Test void theShoulderViewSeesPastThePlayerEvenWhenTheFloatIsClose() {
        var config = new CinematicConfig();
        config.shots = EnumSet.of(Shot.Type.CAST_LINE);
        config.pace = CinematicConfig.Pace.LONG;
        var rig = new MovingGeometry(new Water(), Vec.ZERO, 0);
        for (double aspect : new double[]{.5, 16.0 / 9}) {
            rig.viewport(30, aspect, true, .6, 1.3);
            for (double length : new double[]{.55, 1, 3, 8, 23.5}) {
                Vec bobber = new Vec(0, .1, length);
                var shot = plan(bobber, config, rig, new ShotHistory(), new Random(11)).shot();
                for (int step = 0; step <= 20; step++) {
                    Vec eye = shot.sample(shot.duration() * step / 20).position();
                    assertTrue(eye.z() < PLAYER.z());
                    for (int i = 0; i <= 160; i++) {
                        Vec ray = bobber.lerp(eye, i / 160.0);
                        if (ray.y() < 1.8) assertTrue(Math.hypot(ray.x(), ray.z()) > .3);
                    }
                }
            }
        }
    }

    @Test void aCustomLensChangesThePlannedRouteBeforeCheckingTerrain() {
        var config = new CinematicConfig();
        config.shots = EnumSet.of(Shot.Type.ANGLER);
        config.useGameFov = false;
        config.customFov = 110;
        var near = new Water() {
            @Override public boolean clear(Vec from, Vec to, double margin) {
                return super.clear(from, to, margin) && Math.abs(from.x()) + margin < 5;
            }
        };
        var wide = plan(BOBBER, config, near, new ShotHistory(), new Random(7)).shot();
        config.customFov = 30;
        var search = new FishingSearch(PLAYER, BOBBER, config, new ShotHistory(), new Random(7));
        while (!search.exhausted()) assertNull(search.next(near));
        var tight = plan(BOBBER, config, new Water(), new ShotHistory(), new Random(7)).shot();
        assertTrue(tight.start().distance(PLAYER) > wide.start().distance(PLAYER));
    }

    @Test void realHookDriftRemainsInTheFrameWithoutMovingTheCameraOffItsPath() {
        var config = new CinematicConfig();
        config.letterbox = true;
        config.pace = CinematicConfig.Pace.LONG;
        for (Shot.Type style : STYLES) {
            config.shots = EnumSet.of(style);
            for (int fov : new int[]{30, 140}) {
                config.useGameFov = false;
                config.customFov = fov;
                var rig = new MovingGeometry(new Water(), Vec.ZERO, 0);
                var lens = Projection.perspective(fov, .55, true);
                var session = new CinematicSession(PLAYER, new Pose(PLAYER, 0, 0), 0, config, rig,
                    new Random(7), Scene.Kind.FISHING, BOBBER);
                session.viewport(fov, .55, true, .6, 1.3);
                for (int tick = 0; tick < 3; tick++) session.tick(tick * 50_000_000L);
                for (int step = 0; step <= 60; step++) {
                    long now = 150_000_000L + step * 500_000_000L;
                    session.fishing(BOBBER);
                    var planned = session.frame(now);
                    assertNotNull(planned);
                    Vec hook = BOBBER.add(new Vec(.45, 0, 0).rotateY(step * 6));
                    session.fishing(hook);
                    var tracked = session.frame(now);
                    assertNotNull(tracked);
                    assertEquals(planned.position(), tracked.position());
                    assertTrue(lens.fits(tracked, PLAYER, .36, 1.2, .98));
                    assertTrue(lens.fits(tracked, hook, .12, .15, .98));
                }
                assertEquals(1, session.take());
            }
        }
    }

    private static ShotPlanner.Plan plan(Vec bobber, CinematicConfig config, Geometry geometry,
                                         ShotHistory history, Random random) {
        var search = new FishingSearch(PLAYER, bobber, config, history, random);
        while (!search.exhausted()) {
            var plan = search.next(geometry);
            if (plan != null) return plan;
        }
        throw new AssertionError("No composition for " + config.shots + " at " + bobber);
    }
}
