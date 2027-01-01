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

class SleepRoomTest {
    private static final Vec BED = new Vec(14.5, 65.8, -8);
    private static final double ASPECT = 16.0 / 9;

    // Bounds are relative to the center of the bed with the pillow against the back wall.
    private record Room(int bearing, double left, double right, double length, double fov) implements Geometry {
        private boolean inside(Vec point, double padding) {
            Vec local = point.subtract(BED).rotateY(-bearing);
            return local.x() > -left + padding && local.x() < right - padding
                && local.z() > -length + padding && local.z() < 1 - padding
                && local.y() > -.8 + padding && local.y() < 1.2 - padding;
        }

        public boolean clear(Vec from, Vec to, double margin) {
            return inside(from, .25 + margin) && inside(to, .25 + margin);
        }

        public boolean visible(Vec from, Vec to, double margin) {
            return inside(from, margin) && inside(to, margin);
        }

        public double baseFov() { return fov; }

        public boolean available(Scene scene, Vec eye) {
            return ViewQuality.frames(Pose.lookingAt(eye, scene.focus()), BED, 1.8, .6, .85 * fov, ASPECT, true);
        }
    }

    @Test void lowCeilingsLeaveRoomBesideTheBedOrAtItsFoot() {
        for (int bearing = 0; bearing < 360; bearing += 90) {
            for (Room room : new Room[] {
                new Room(bearing, .5, 2.5, 1, 70), new Room(bearing, 2.5, .5, 1, 70),
                new Room(bearing, .5, .5, 3, 70), new Room(bearing, 1.5, 1.5, 2, 70)
            }) {
                for (var type : EnumSet.of(Shot.Type.DOLLY, Shot.Type.DRIFT, Shot.Type.STILL)) {
                    var config = new CinematicConfig();
                    config.letterbox = true;
                    config.shots = EnumSet.of(type);
                    var session = new CinematicSession(BED, new Pose(BED, 0, 0), bearing, config, room,
                        new Random(1), Scene.Kind.SLEEP);
                    for (int tick = 0; tick <= 2 && !session.showing(); tick++) {
                        session.tick(tick * 50_000_000L);
                        session.frame(tick * 50_000_000L);
                    }
                    assertTrue(session.showing(), room + " " + type);
                    assertEquals(type, session.type());
                    Vec start = session.current().position();
                    for (int frame = 3; frame <= 155; frame++) {
                        Pose pose = session.frame(frame * 50_000_000L);
                        assertNotNull(pose, room + " " + type + " at frame " + frame);
                        assertEquals(BED, session.focus());
                    }
                    double travel = start.distance(session.current().position());
                    if (type == Shot.Type.STILL) assertEquals(0, travel, 1e-10);
                    else assertTrue(travel > .03);
                }
            }
        }
    }

    @Test void aBedWalledInOnAllSidesCannotStartACamera() {
        var world = new Room(90, .5, .5, 1, 70);
        var session = new CinematicSession(BED, new Pose(BED, 0, 0), 90, new CinematicConfig(), world,
            new Random(1), Scene.Kind.SLEEP);
        for (int tick = 0; tick < 9; tick++) {
            long now = tick * 50_000_000L;
            session.tick(now);
            assertNull(session.frame(now));
        }
        assertTrue(session.ended());
    }

    @Test void portraitFramingFitsTheWholeMoveWithoutExtraTerrainSearches() {
        for (double fov : new double[]{30, 70, 110}) {
            for (double aspect : new double[]{1, 9.0 / 16}) {
                var config = new CinematicConfig();
                config.letterbox = true;
                var world = new Geometry() {
                    int paths;
                    public double baseFov() { return fov; }
                    public boolean clear(Vec from, Vec to, double margin) { return true; }
                    public boolean visible(Vec from, Vec to, double margin) { return true; }
                    public boolean available(Scene scene, Vec eye) {
                        return ViewQuality.frames(Pose.lookingAt(eye, scene.focus()), BED, 1.8, .6, .85 * fov, aspect, true);
                    }
                    public boolean valid(Shot shot, Vec entry, Vec... subjects) {
                        paths++;
                        return Geometry.super.valid(shot, entry, subjects);
                    }
                };
                for (int seed = 0; seed < 10; seed++) {
                    world.paths = 0;
                    var planner = new ShotPlanner(BED, new Pose(BED, 0, 0), 90, config, new ShotHistory(),
                        new Random(seed), Scene.Kind.SLEEP, null);
                    planner.prepare(world, .05, 12);
                    assertTrue(planner.ready());
                    assertTrue(world.paths <= 2);
                    var plan = planner.takePrepared();
                    assertEquals(plan.shot().start(), plan.scene().vantage());
                    for (int frame = 0; frame <= 160; frame++)
                        assertTrue(world.available(plan.scene(), plan.shot().sample(frame * .05).position()));
                }
            }
        }
    }
}
