package dev.ohneb.afkcinematics.core.travel;

import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Scene;
import dev.ohneb.afkcinematics.core.Shot;
import dev.ohneb.afkcinematics.core.Vec;
import dev.ohneb.afkcinematics.core.config.CinematicConfig;
import dev.ohneb.afkcinematics.core.director.CinematicSession;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.Random;

import static dev.ohneb.afkcinematics.core.GeometryFixtures.OPEN;
import static org.junit.jupiter.api.Assertions.*;

class PlantedTravelTest {
    @Test void aLaunchUsesThePreparedTakeBeforeThePanLosesTheRider() {
        for (var transition : CinematicConfig.Transition.values()) {
            var config = new CinematicConfig();
            config.transition = transition;
            config.shots = EnumSet.of(Shot.Type.PASS_BY);
            var rig = new MovingGeometry(OPEN, Vec.ZERO, 0);
            rig.framing(Scene.Kind.FLIGHT, true);
            rig.course(0);
            var session = new CinematicSession(Vec.ZERO, new Pose(Vec.ZERO, 0, 0), 0,
                config, rig, new Random(3), Scene.Kind.FLIGHT);
            session.viewport(70 * .85, .5, true, .36, .42);
            boolean covered = false;
            for (int tick = 0; tick <= 20; tick++) {
                long now = tick * 50_000_000L;
                session.tick(now);
                Vec rider = new Vec(0, 0, tick * 1.75);
                assertTrue(rig.follow(rider, now, false, false));
                if (session.showing() && rig.needsReframe(Scene.Kind.FLIGHT)) session.handoffSoon(now);
                int previous = session.take();
                Pose local = session.frame(now);
                rig.style(session.type());
                Pose view = rig.apply(local, session.focus(), session.take(), false);
                assertNotNull(view);
                assertTrue(rig.projection().fits(view, rider, .6, 1, 1));
                if (transition == CinematicConfig.Transition.CUT) {
                    assertEquals(session.take(), rig.cuts(), "The camera cut twice for one handoff");
                } else {
                    if (previous == 1 && session.take() == 2) {
                        assertTrue(covered, "The outgoing frame was still visible");
                        assertEquals(1, session.fadeOpacity());
                    }
                    covered = session.fadeOpacity() == 1;
                    if (covered) session.coveredFrame();
                }
            }
            assertEquals(2, session.take());
            assertEquals(0, session.fadeOpacity());
        }
    }

    @Test void narrowPansHoldSteadyAcrossMotionSettingsAndWorldBearings() {
        for (var motion : CinematicConfig.Motion.values()) {
            for (var type : new Shot.Type[]{Shot.Type.PASS_BY, Shot.Type.OVERLOOK}) {
                for (int fps : new int[]{10, 30, 120}) {
                    ride(Scene.Kind.MINECART, type, motion, fps, 0, .6);
                    ride(Scene.Kind.BOAT, type, motion, fps, 45, 1.375 * .6);
                }
            }
        }
    }

    private static void ride(Scene.Kind kind, Shot.Type type, CinematicConfig.Motion motion,
                             int fps, double bearing, double width) {
        var config = new CinematicConfig();
        config.motion = motion;
        config.letterbox = true;
        config.shots = EnumSet.of(type);
        var rig = new MovingGeometry(OPEN, Vec.ZERO, 0, motion);
        rig.framing(kind, true);
        rig.course(bearing);
        var session = new CinematicSession(Vec.ZERO, new Pose(Vec.ZERO, 0, 0), bearing,
            config, rig, new Random(3), kind);
        Vec velocity = new Vec(0, 0, 8).rotateY(bearing);
        Pose previous = null;
        int tick = -1, take = 0, start = 0;
        for (int frame = 0; frame <= 8 * fps; frame++) {
            long now = Math.round(frame * 1e9 / fps);
            // The client reserves another 15% for the possible underwater FOV reduction.
            session.viewport(30 * .85, .5, true, width, 1.26);
            while (tick < frame * 20 / fps) session.tick(++tick * 50_000_000L);
            Vec rider = velocity.scale((double)frame / fps);
            assertTrue(rig.follow(rider, now, false, true));
            if (session.showing() && rig.needsReframe(kind)) session.handoffSoon(now);
            Pose local = session.frame(now);
            rig.style(session.type());
            Pose view = rig.apply(local, session.focus(), session.take(), false);
            rig.worldLens(30);
            assertNotNull(view);
            assertTrue(rig.projection().fits(view, rider, width, 1.26, .92));
            assertEquals(session.take(), rig.cuts(), "The rider escaped the pan");
            if (session.take() != take) {
                if (take > 0) assertTrue(frame - start >= fps, "The view cut away in under a second");
                start = frame;
                take = session.take();
            } else {
                assertEquals(previous.position(), view.position());
                assertTrue(Math.abs(Math.IEEEremainder(view.yaw() - previous.yaw(), 360)) * fps <= 45.001);
            }
            previous = view;
        }
        assertTrue(take > 1, "The camera never handed off at the end of the pan");
    }
}
