package dev.ohneb.afkcinematics.core.director;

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
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class WildlifeHandoffTest {
    private static final long TICK = 50_000_000L;
    private static final Scene LAND = new Scene(new Vec(-8, 1, 0), new Vec(-8, 3, -8), Scene.Kind.LANDSCAPE, 8);
    private static final Scene FOX = new Scene(new Vec(8, 1, 0), new Vec(8, 3, -8), Scene.Kind.WILDLIFE, 8,
        new Scene.Animal(1, new UUID(0, 1), "minecraft:fox"));

    private static class World implements Geometry {
        boolean live = true;
        Scene blocked;
        Vec target = FOX.focus(), checkedCenter;
        int encounters, searches;
        public boolean clear(Vec a, Vec b, double margin) { return true; }
        public boolean visible(Vec a, Vec b, double margin) { return true; }
        public boolean valid(Shot shot, Vec entry, Vec... subjects) {
            if (subjects.length == 1) checkedCenter = subjects[0];
            return blocked == null || !shot.focusStart().equals(blocked.focus());
        }
        public Scene scenery(Vec anchor, Pose original, double bearing, int probe) {
            if (probe == 0) searches++;
            return probe == 0 ? LAND : null;
        }
        public Scene wildlife(Vec anchor, double bearing, String excluded, int probe) { encounters++; return FOX; }
        public boolean available(Scene scene, Vec camera) { return scene.animal() == null || live; }
        public WildlifeTarget wildlifeTarget(Scene scene, Vec camera) {
            return live ? new WildlifeTarget(target.subtract(new Vec(0, .05, 0)), .9, 1) : null;
        }
    }

    private static CinematicSession session(World world) {
        return session(world, CinematicConfig.Transition.CUT);
    }

    private static CinematicSession session(World world, CinematicConfig.Transition transition) {
        return session(world, transition, Shot.Type.STILL);
    }

    private static CinematicSession tracking(World world) {
        return session(world, CinematicConfig.Transition.CUT, Shot.Type.DRIFT);
    }

    private static CinematicSession session(World world, CinematicConfig.Transition transition, Shot.Type style) {
        var config = new CinematicConfig();
        config.transition = transition;
        config.subject = CinematicConfig.Subject.SCENERY;
        config.pace = CinematicConfig.Pace.QUICK;
        config.shots = EnumSet.of(style);
        // Force the occasional wildlife branch and the minimum six-second duration.
        var random = new Random(2) {
            @Override public double nextDouble() { return 0; }
        };
        var session = new CinematicSession(Vec.ZERO, new Pose(Vec.ZERO, 0, 0), 0, config, world, random);
        session.viewport(70, 16.0 / 9, true, .4, 1.3);
        return session;
    }

    @Test void wildlifeCannotReplaceASelectedPlayerViewInMixedMode() {
        var config = new CinematicConfig();
        config.shots = EnumSet.of(Shot.Type.STILL);
        config.playerShare = 99;
        var world = new World();
        var history = new ShotHistory();
        Scene player = new Scene(Vec.ZERO, LAND.vantage(), Scene.Kind.PLAYER, 0);
        Shot still = new Shot(Shot.Type.STILL, LAND.vantage(), LAND.vantage(), LAND.vantage(), Vec.ZERO, Vec.ZERO, 6);
        for (int i = 0; i < 3; i++) history.add(player, still);
        assertTrue(history.wildlifeReady());
        var random = new Random(2) {
            @Override public double nextDouble() { return 0; }
        };
        var planner = new ShotPlanner(Vec.ZERO, new Pose(Vec.ZERO, 0, 0), 0, config, history, random);
        assertEquals(Scene.Kind.PLAYER, planner.next(world).scene().kind());
        assertEquals(0, world.encounters);
    }

    @Test void onlyDriftCanReacquireAnAnimalThatMovedOutsideThePreparedComposition() {
        var lens = Projection.perspective(30, .5, true);
        var close = new Scene(FOX.focus(), new Vec(8, 1.7, -5), FOX.kind(), FOX.interest(), FOX.animal());
        for (var style : new Shot.Type[]{Shot.Type.DRIFT, Shot.Type.STILL}) {
            var world = new World() {
                @Override public Scene wildlife(Vec anchor, double bearing, String excluded, int probe) {
                    encounters++;
                    return close;
                }

                @Override public boolean available(Scene scene, Vec eye) {
                    if (scene.animal() == null) return true;
                    var animal = wildlifeTarget(scene, eye);
                    return animal != null && lens.fits(Pose.lookingAt(eye, scene.focus()), animal.center(),
                        animal.width() * .5, animal.height() * .5, .95);
                }
            };
            var session = session(world, CinematicConfig.Transition.CUT, style);
            session.viewport(30, .5, true, .4, 1.3);
            long now = advanceTo(session, 3, 0);
            for (int i = 0; i < 119; i++) {
                session.tick(now += TICK);
                assertNotNull(session.frame(now));
            }
            assertEquals(1, world.encounters);
            world.target = close.focus().add(new Vec(.5, 0, 0));
            assertFalse(world.available(close, close.vantage()), "The old aim must crop the animal");
            session.tick(now += TICK);
            assertNotNull(session.frame(now));
            assertEquals(4, session.take());
            assertEquals(style == Shot.Type.DRIFT ? world.target : LAND.focus(), session.focus(), style.name());
        }
    }

    @Test void theFirstFrameReacquiresTheAnimalAndLaterFramesEaseTowardIt() {
        var world = new World();
        var session = tracking(world);
        long now = advanceTo(session, 3, 0);
        for (int i = 0; i < 110; i++) {
            session.tick(now += TICK);
            assertNotNull(session.frame(now));
        }
        assertEquals(1, world.encounters);
        world.target = FOX.focus().add(new Vec(.5, 0, 0));
        now = advanceTo(session, 4, now);
        Vec opening = session.focus();
        assertEquals(world.target, opening);
        assertEquals(world.target.subtract(new Vec(0, .05, 0)), world.checkedCenter);
        world.target = opening.add(new Vec(1, 0, 0));
        double moved = 0;
        for (int i = 0; i < 20; i++) {
            session.tick(now += TICK);
            assertNotNull(session.frame(now));
            double next = session.focus().distance(opening);
            assertTrue(moved < next && next < 1 && next - moved < .12);
            moved = next;
        }
        assertTrue(moved > .97);
        assertEquals(4, session.take());
    }

    @Test void stillAndHeldViewsDoNotFollowAnAnimal() {
        var world = new World();
        var still = session(world);
        long now = advanceTo(still, 4, 0);
        Pose fixed = still.current();
        world.target = FOX.focus().add(new Vec(.5, 0, 0));
        assertEquals(fixed, still.frame(now + 12 * TICK));

        var moving = tracking(world);
        now = advanceTo(moving, 4, 0);
        Pose held = moving.current();
        Vec focus = moving.focus();
        moving.beginCapture(now);
        world.target = world.target.add(new Vec(1, 0, 0));
        assertEquals(held, moving.frame(now += 15 * TICK));
        moving.endCapture(now);
        assertEquals(held, moving.frame(now));
        assertNotNull(moving.frame(now + TICK));
        double moved = moving.focus().distance(focus);
        assertTrue(moved > 0 && moved < .08, "Capture time leaked into the pan");
    }

    @Test void aCroppedAnimalUsesThePreparedSuccessorWithoutRestartingTheSearch() {
        var world = new World();
        var session = tracking(world);
        long now = advanceTo(session, 4, 0);
        for (int i = 0; i < 90; i++) {
            session.tick(now += TICK);
            assertNotNull(session.frame(now));
        }
        int searches = world.searches;
        session.viewport(30, .5, true, .4, 1.3);
        world.target = FOX.focus().add(new Vec(2, 0, 0));
        assertNotNull(session.frame(now += TICK));
        assertEquals(FOX.focus(), session.focus());
        session.tick(now += TICK);
        assertNotNull(session.frame(now));
        assertEquals(5, session.take());
        assertEquals(searches, world.searches);
    }

    @Test void losingAnAnimalDuringCaptureKeepsThePoseUntilRelease() {
        var world = new World();
        var session = tracking(world);
        long now = advanceTo(session, 4, 0);
        Pose held = session.current();
        session.beginCapture(now);
        world.live = false;
        session.tick(now += TICK);
        assertEquals(held, session.frame(now));
        assertEquals(4, session.take());
        session.endCapture(now += TICK);
        assertTrue(advanceTo(session, 5, now) - now < 2_000_000_000L);
    }

    @Test void aLostAnimalRequestsOnlyOneReplacement() {
        var world = new World();
        var session = session(world);
        long now = advanceTo(session, 4, 0);
        assertEquals(FOX.focus(), session.focus());
        world.live = false;
        now = advanceTo(session, 5, now);
        assertEquals(LAND.focus(), session.focus());
        for (int tick = 0; tick < 80; tick++) {
            session.tick(now += TICK);
            assertNotNull(session.frame(now));
            assertEquals(5, session.take(), "Loss of the previous animal advanced the new take too");
        }
    }

    @Test void aDisappearingDriftTargetHasAnOrdinaryViewReadyAtTheDeadline() {
        var world = new World();
        var session = tracking(world);
        long started = advanceTo(session, 3, 0);
        for (long now = started + TICK; now < started + 6_000_000_000L; now += TICK) {
            session.tick(now);
            assertNotNull(session.frame(now));
            assertEquals(3, session.take());
        }
        assertEquals(1, world.encounters);
        world.live = false;
        long deadline = started + 6_000_000_000L;
        session.tick(deadline);
        assertNotNull(session.frame(deadline));
        assertEquals(4, session.take());
        assertEquals(LAND.focus(), session.focus());
    }

    @Test void aWildlifePathBlockedAfterTheOpaqueFrameUsesTheBackupWithoutAnotherFade() {
        var world = new World();
        var session = session(world, CinematicConfig.Transition.FADE);
        long now = advanceTo(session, 3, 0);
        for (int i = 0; i < 150 && session.fadeOpacity() > 0; i++) {
            session.tick(now += TICK);
            assertNotNull(session.frame(now));
        }
        for (int i = 0; i < 150 && session.fadeOpacity() < 1; i++) {
            session.tick(now += TICK);
            assertNotNull(session.frame(now));
        }
        assertEquals(1, world.encounters);
        assertEquals(1, session.fadeOpacity());
        assertEquals(3, session.take());
        session.coveredFrame();
        world.blocked = FOX;
        assertNotNull(session.frame(now + TICK));
        assertEquals(4, session.take());
        assertEquals(1, session.fadeOpacity());
        assertEquals(LAND.focus(), session.focus());
    }

    @Test void aStaleAnimalDoesNotBypassDestinationValidationOfTheBackup() {
        var world = new World();
        var session = session(world);
        long now = advanceTo(session, 3, 0);
        for (int i = 0; i < 119; i++) {
            session.tick(now += TICK);
            assertNotNull(session.frame(now));
        }
        world.live = false;
        world.blocked = LAND;
        assertNull(session.frame(now + TICK));
        assertEquals(3, session.take());
        assertTrue(session.ended());
    }

    private static long advanceTo(CinematicSession session, int take, long now) {
        for (int tick = 0; tick < 500 && session.take() < take; tick++) {
            session.tick(now += TICK);
            session.frame(now);
            session.coveredFrame();
            assertFalse(session.ended());
        }
        assertEquals(take, session.take());
        return now;
    }
}
