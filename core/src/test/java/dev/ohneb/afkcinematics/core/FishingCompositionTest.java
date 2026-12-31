package dev.ohneb.afkcinematics.core;

import java.util.EnumSet;
import java.util.Random;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FishingCompositionTest {
    private static final Vec PLAYER = new Vec(0, 1.15, 0), BOBBER = new Vec(0, .1, 8);
    private static final EnumSet<Shot.Type> STYLES = EnumSet.of(Shot.Type.ANGLER, Shot.Type.FLOAT, Shot.Type.CAST_LINE);

    private static class Water implements Geometry {
        @Override public boolean clear(Vec from, Vec to, double margin) { return Math.min(from.y(), to.y()) >= .25 + margin; }
        @Override public boolean visible(Vec from, Vec to, double margin) { return true; }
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
