package dev.ohneb.afkcinematics.core.director;

import dev.ohneb.afkcinematics.core.Geometry;
import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Scene;
import dev.ohneb.afkcinematics.core.Shot;
import dev.ohneb.afkcinematics.core.Vec;
import dev.ohneb.afkcinematics.core.config.CinematicConfig;
import dev.ohneb.afkcinematics.core.travel.MovingGeometry;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.Random;

import static dev.ohneb.afkcinematics.core.Vec.ZERO;
import static org.junit.jupiter.api.Assertions.*;

class TravelSearchTest {
    private static final Geometry OPEN = new Geometry() {
        public boolean clear(Vec a, Vec b, double margin) { return true; }
        public boolean visible(Vec a, Vec b, double margin) { return true; }
    };

    @Test void disablingFrontViewsCoversSelectionTurnsAndRecovery() {
        var config = new CinematicConfig();
        config.frontTravel = false;
        config.shots = EnumSet.of(Shot.Type.LEAD);
        var search = new TravelSearch(ZERO, Scene.Kind.FOLLOW, config, new ShotHistory(), new Random(3));
        var plan = search.next(OPEN);
        assertNotNull(plan, "A disabled front-only selection still needs a rear fallback");
        assertTrue(plan.shot().start().z() < 0);
        var moving = new MovingGeometry(OPEN, ZERO, 0);
        moving.framing(Scene.Kind.FOLLOW, false);
        moving.course(0);
        for (int frame = 0; frame < 180; frame++) {
            double heading = frame < 60 ? 0 : frame < 120 ? 110 : -70;
            moving.course(heading);
            moving.follow(ZERO, frame * 16_666_667L, false, true);
            Pose view = moving.apply(plan.shot().sample(0), plan.shot().focus(0), 1, false);
            assertNotNull(view);
            double radians = Math.toRadians(heading);
            assertTrue(-Math.sin(radians) * view.position().x() + Math.cos(radians) * view.position().z() <= .05,
                "A recovery or turn revealed a front-facing camera");
        }
        assertTrue(moving.cuts() >= 1);
    }

    @Test void travelViewsKeepTheirOffsetAndFindCloseFallbacks() {
        Geometry narrow = new Geometry() {
            public boolean clear(Vec a, Vec b, double margin) { return a.distance(ZERO) < 14 && b.distance(ZERO) < 14; }
            public boolean visible(Vec a, Vec b, double margin) { return true; }
        };
        for (var kind : new Scene.Kind[]{Scene.Kind.BOAT, Scene.Kind.MINECART, Scene.Kind.FLIGHT}) {
            for (var type : Shot.Type.values()) {
                if (!type.travelOnly() || type.fixedTravel()) continue;
                var config = new CinematicConfig();
                config.shots = EnumSet.of(type);
                var search = new TravelSearch(ZERO, kind, config, new ShotHistory(), new Random(3));
                ShotPlanner.Plan found = null;
                while (!search.exhausted() && found == null) found = search.next(narrow);
                assertNotNull(found, kind + " " + type);
                assertEquals(0, found.shot().start().distance(found.shot().sample(10).position()), 1e-10);
                assertEquals(type, found.shot().type());
            }
        }
    }

    @Test void minecartTrailFitsAStraightRailTunnelWithoutChangingOpenViews() {
        Geometry tunnel = new Geometry() {
            private boolean inside(Vec point, double margin) {
                return Math.abs(point.x()) + margin < .5 && point.y() - margin > -1.2 && point.y() + margin < .8;
            }
            public boolean clear(Vec a, Vec b, double margin) { return inside(a, .25 + margin) && inside(b, .25 + margin); }
            public boolean visible(Vec a, Vec b, double margin) { return inside(a, margin) && inside(b, margin); }
        };
        var config = new CinematicConfig();
        config.shots = EnumSet.of(Shot.Type.TRAIL);
        var search = new TravelSearch(ZERO, Scene.Kind.MINECART, config, new ShotHistory(), new Random(3));
        ShotPlanner.Plan found = null;
        while (!search.exhausted() && found == null) found = search.next(tunnel);
        assertNotNull(found, "A straight, one-block-wide rail tunnel needs a centered trailing fallback");
        assertEquals(0, found.shot().start().x(), 1e-10);
        assertEquals(0, found.shot().start().y(), 1e-10);
        assertEquals(5, found.shot().start().distance(ZERO), 1e-10);
        var open = new TravelSearch(ZERO, Scene.Kind.MINECART, config, new ShotHistory(), new Random(3)).next(OPEN);
        assertNotNull(open);
        assertTrue(Math.abs(open.shot().start().x()) > 3, "Open journeys still prefer the wide angled view");
    }

    @Test void centeredMinecartViewDoesNotAimThroughTheNextTunnelWall() {
        Geometry corner = new Geometry() {
            private boolean inside(Vec point, double margin) {
                return Math.abs(point.x()) + margin < .5 && point.y() - margin > -1.2
                    && point.y() + margin < .8 && point.z() + margin < 1;
            }
            public boolean clear(Vec a, Vec b, double margin) { return inside(a, .25 + margin) && inside(b, .25 + margin); }
            public boolean visible(Vec a, Vec b, double margin) { return inside(a, margin) && inside(b, margin); }
        };
        var config = new CinematicConfig();
        config.shots = EnumSet.of(Shot.Type.TRAIL);
        var search = new TravelSearch(ZERO, Scene.Kind.MINECART, config, new ShotHistory(), new Random(3));
        ShotPlanner.Plan found = null;
        while (!search.exhausted() && found == null) found = search.next(corner);
        assertNotNull(found, "The rider and camera are visible before the bend; an imaginary lead point must not reject them");
        assertEquals(ZERO, found.shot().focusStart());
    }

    @Test void highFlightFramingLeavesRoomForFollowingLag() {
        Geometry range = new Geometry() {
            public boolean clear(Vec a, Vec b, double margin) { return true; }
            public boolean visible(Vec a, Vec b, double margin) { return a.distance(b) + 2 * margin <= 32; }
        };
        var config = new CinematicConfig();
        config.shots = EnumSet.of(Shot.Type.HIGH_TRAIL);
        var moving = new MovingGeometry(range, ZERO, 0);
        moving.course(0);
        var search = new TravelSearch(ZERO, Scene.Kind.FLIGHT, config, new ShotHistory(), new Random(3));
        var plan = search.next(moving);
        assertNotNull(plan);
        assertTrue(moving.follow(new Vec(0, 0, 2), 1, false, false));
        assertNotNull(moving.apply(plan.shot().sample(0), plan.shot().focus(0), 1, false),
            "Acceleration in open air must not immediately exhaust the sightline range");
    }

    @Test void distinctCutsPreserveScreenDirectionAndRepeatsUseAnotherAngle() {
        for (int seed = 0; seed < 10; seed++) {
            var history = new ShotHistory();
            var random = new Random(seed);
            var config = new CinematicConfig();
            Pose previous = null;
            for (var type : new Shot.Type[]{Shot.Type.TRAIL, Shot.Type.BROADSIDE, Shot.Type.HIGH_TRAIL,
                Shot.Type.LEAD, Shot.Type.ESCORT, Shot.Type.ESCORT}) {
                config.shots = EnumSet.of(type);
                var search = new TravelSearch(ZERO, Scene.Kind.BOAT, config, history, random);
                var plan = search.next(OPEN);
                assertNotNull(plan);
                Vec start = plan.shot().start();
                if (previous != null) {
                    boolean sameSide = previous.position().x() * start.x() > 0;
                    assertEquals(history.lastType() != type, sameSide, history.lastType() + " to " + type);
                }
                history.add(plan.scene(), plan.shot());
                previous = plan.shot().sample(0);
            }
        }
    }

    @Test void theOppositeSideRemainsAvailableWhenThePreferredViewIsBlocked() {
        var config = new CinematicConfig();
        config.shots = EnumSet.of(Shot.Type.ESCORT);
        var history = new ShotHistory();
        var random = new Random(9);
        var first = new TravelSearch(ZERO, Scene.Kind.BOAT, config, history, random).next(OPEN);
        history.add(first.scene(), first.shot());
        var wall = new Geometry() {
            public boolean clear(Vec from, Vec to, double margin) { return to.x() * first.shot().start().x() > 0; }
            public boolean visible(Vec from, Vec to, double margin) { return true; }
        };
        var search = new TravelSearch(ZERO, Scene.Kind.BOAT, config, history, random);
        assertNull(search.next(wall));
        assertEquals(first.shot().start(), search.next(wall).shot().start());
    }
}
