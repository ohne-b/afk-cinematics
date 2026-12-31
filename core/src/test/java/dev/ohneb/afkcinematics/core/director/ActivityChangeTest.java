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
import static org.junit.jupiter.api.Assertions.*;

class ActivityChangeTest {
    private static final Pose ENTRY = new Pose(new Vec(0, 1, -3), 0, 0);
    private static final Vec CAST = new Vec(0, 0, 8);
    private static final long TICK = 50_000_000L;

    private static class World implements Geometry {
        Vec blocked;
        double range = 32;

        public boolean clear(Vec from, Vec to, double margin) { return to.length() <= range; }
        public boolean visible(Vec from, Vec to, double margin) { return !to.equals(blocked); }
    }

    private static CinematicSession session(Geometry geometry, Scene.Kind kind) {
        var config = new CinematicConfig();
        config.pace = CinematicConfig.Pace.LONG;
        config.shots = EnumSet.of(Shot.Type.ANGLER, Shot.Type.TRAIL);
        return new CinematicSession(Vec.ZERO, ENTRY, 0, config, geometry, new Random(2), kind,
            kind == Scene.Kind.FISHING ? CAST : null);
    }

    private static CinematicSession preparedCast(World world) {
        var session = session(world, Scene.Kind.FISHING);
        for (int tick = 0; tick < 3; tick++) session.tick(tick * TICK);
        assertEquals(0, session.take());
        return session;
    }

    @Test void retrievingBeforeTheFirstFrameDiscardsThePreparedCast() {
        var world = new World();
        var session = preparedCast(world);
        session.activity(Scene.Kind.FOLLOW, null);
        world.blocked = CAST;
        assertNull(session.frame(3 * TICK));
        assertFalse(session.ended());
        assertEquals(ENTRY, session.current());
        session.tick(4 * TICK);
        assertNotNull(session.frame(4 * TICK));
        assertEquals(1, session.take());
        assertEquals(Shot.Type.TRAIL, session.type());
    }

    @Test void firstRenderedCastRevalidatesTheLatestLiveHookPosition() {
        var world = new World();
        var session = preparedCast(world);
        world.blocked = CAST.add(new Vec(.5, 0, 0));
        session.fishing(world.blocked);
        assertNull(session.frame(3 * TICK));
        assertTrue(session.ended());
        assertEquals(0, session.take());
    }

    @Test void recastingDuringEntryReplansEvenForTheSameKindOfActivity() {
        var world = new World();
        var session = preparedCast(world);
        Vec recast = new Vec(9, 0, 0);
        session.activity(Scene.Kind.FISHING, recast);
        world.blocked = CAST;
        assertNull(session.frame(3 * TICK));
        assertFalse(session.ended());
        for (int tick = 4; tick <= 6; tick++) session.tick(tick * TICK);
        assertNotNull(session.frame(6 * TICK));
        assertTrue(session.fishingView());
        assertEquals(recast.x() * FishingSearch.weight(Shot.Type.ANGLER), session.focus().x(), 1e-10);
        assertEquals(0, session.focus().z(), 1e-10);
    }

    @Test void identicalCoordinatesStillRepresentANewCastWhenTheOwnerReportsAReplacement() {
        var session = preparedCast(new World());
        assertNotNull(session.frame(3 * TICK));
        session.activity(Scene.Kind.FISHING, CAST);
        assertFalse(session.fishingView());
        for (int tick = 4; tick <= 6; tick++) {
            session.tick(tick * TICK);
            assertNotNull(session.frame(tick * TICK));
        }
        assertTrue(session.fishingView());
        assertEquals(2, session.take());
    }

    @Test void theOutgoingViewReturnsToThePlayerIfTheHookDisappearsBeforeAnotherTick() {
        var session = preparedCast(new World());
        assertNotNull(session.frame(3 * TICK));
        Vec aim = session.focus();
        session.activity(Scene.Kind.FOLLOW, null);
        assertNotNull(session.frame(3 * TICK));
        assertEquals(aim, session.focus());
        assertFalse(session.fishingView());
        assertNotNull(session.frame(6 * TICK));
        assertEquals(aim.scale(.5), session.focus());
        assertNotNull(session.frame(9 * TICK));
        assertEquals(Vec.ZERO, session.focus());
        assertEquals(1, session.take());
    }

    @Test void recastDiscardsAPreparedReplacementAndReleasesTheOldAimAfterCapture() {
        var world = new World();
        var session = preparedCast(world);
        assertNotNull(session.frame(3 * TICK));
        session.nextShot();
        for (int tick = 4; tick <= 6; tick++) session.tick(tick * TICK);
        Pose captured = session.frame(6 * TICK);
        assertEquals(2, session.take());
        session.nextShot();
        for (int tick = 7; tick <= 9; tick++) session.tick(tick * TICK);
        session.beginCapture(9 * TICK);
        Vec previous = session.focus();
        assertEquals(captured, session.frame(10 * TICK));
        session.endCapture(11 * TICK);
        session.activity(Scene.Kind.FISHING, new Vec(9, 0, 0));
        world.blocked = CAST;
        assertFalse(session.fishingView());
        assertNotNull(session.frame(12 * TICK));
        assertEquals(2, session.take());
        assertTrue(session.focus().z() < previous.z());
        for (int tick = 13; tick <= 15; tick++) {
            session.tick(tick * TICK);
            assertNotNull(session.frame(tick * TICK));
        }
        assertEquals(3, session.take());
        assertTrue(session.fishingView());
        assertEquals(0, session.focus().z(), 1e-10);
    }

    @Test void reversalDuringSearchBackoffStillCutsWhileTurning() {
        var world = new World() {
            int rejected;
            @Override public boolean clear(Vec from, Vec to, double margin) {
                if (range == 0) rejected++;
                return super.clear(from, to, margin);
            }
        };
        var rig = new MovingGeometry(world, Vec.ZERO, 0);
        rig.course(0);
        rig.framing(Scene.Kind.FOLLOW, true);
        var session = session(rig, Scene.Kind.FOLLOW);
        session.tick(0);
        assertNotNull(session.frame(0));

        // Exhaust all six travel candidates while the existing shot can still render.
        world.range = 0;
        long now = 0;
        while (world.rejected < 6 && now < 50_000_000_000L) {
            now += TICK;
            session.tick(now);
            assertNotNull(session.frame(now));
        }
        assertEquals(6, world.rejected);
        world.range = 32;
        rig.course(180);
        assertTrue(rig.needsReframe(Scene.Kind.FOLLOW));
        session.handoffSoon(now);
        assertFalse(rig.needsReframe(Scene.Kind.FOLLOW));
        for (int tick = 1; tick <= 40; tick++) {
            now += TICK;
            session.tick(now);
            assertNotNull(session.frame(now));
            assertTrue(rig.turning());
            assertEquals(tick < 40 ? 1 : 2, session.take());
        }
    }

    @Test void aTemporarilyBlockedActivityRetriesBeforeTheLongTakeExpires() {
        var world = new World();
        var moving = new MovingGeometry(world, Vec.ZERO, 0);
        moving.course(0);
        moving.framing(Scene.Kind.FOLLOW, true);
        var session = session(moving, Scene.Kind.FOLLOW);
        session.tick(0);
        assertNotNull(session.frame(0));
        assertTrue(session.current().position().length() < 7.2);
        moving.framing(Scene.Kind.FLIGHT, true);
        session.activity(Scene.Kind.FLIGHT, null);
        world.range = 7.2;
        for (int tick = 1; tick <= 60; tick++) {
            if (tick == 6) world.range = 32;
            session.tick(tick * TICK);
            assertNotNull(session.frame(tick * TICK));
            if (tick < 40) assertEquals(1, session.take());
        }
        assertEquals(2, session.take());
        assertTrue(session.current().position().length() > 7.2);
    }
}
