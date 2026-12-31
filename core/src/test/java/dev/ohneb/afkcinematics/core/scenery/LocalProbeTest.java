package dev.ohneb.afkcinematics.core.scenery;

import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Scene;
import dev.ohneb.afkcinematics.core.Vec;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LocalProbeTest {
    private static final Vec ANCHOR = new Vec(-50, 20, -40);
    private static final Pose ENTRY = new Pose(ANCHOR.add(new Vec(0, .6, 0)), 30, 0);

    @Test void pairedCavernViewsLookBothWaysFromHighAndLowLedges() {
        boolean high = false, low = false, level = false;
        for (int i = SurfaceProbe.COUNT; i < Scene.PROBES; i += 2) {
            LocalProbe first = LocalProbe.at(ANCHOR, ENTRY, 33, i);
            LocalProbe second = LocalProbe.at(ANCHOR, ENTRY, 33, i + 1);
            assertEquals(first.vantage(), second.vantage());
            for (LocalProbe probe : new LocalProbe[]{first, second}) {
                assertEquals(1, probe.direction().length(), 1e-12);
                var scene = new Scene(probe.focus(ViewQuality.RANGE), probe.vantage(), Scene.Kind.LANDSCAPE, 0);
                assertTrue(scene.near(ANCHOR));
            }
            if (first.vantage().equals(ENTRY.position())) continue;
            assertTrue(first.direction().dot(second.direction()) < -.9);
            high |= first.vantage().y() > ANCHOR.y() && first.direction().y() < 0;
            low |= first.vantage().y() < ANCHOR.y() && first.direction().y() > 0;
            level |= first.vantage().y() == ANCHOR.y();
        }
        assertTrue(high && low && level);
    }

    @Test void keepHalfABlockInFrontOfTheWallAndRejectUnknownDepth() {
        LocalProbe probe = LocalProbe.at(ANCHOR, ENTRY, -20, SurfaceProbe.COUNT);
        assertNull(probe.focus(-1));
        assertNull(probe.focus(Double.NaN));
        assertNull(probe.focus(3.49));
        assertEquals(3, probe.vantage().distance(probe.focus(3.5)), 1e-10);
        assertEquals(12, probe.vantage().distance(probe.focus(ViewQuality.RANGE)), 1e-10);
    }
}
