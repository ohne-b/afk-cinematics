package dev.ohneb.afkcinematics.core.scenery;

import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Scene;
import dev.ohneb.afkcinematics.core.Vec;

/** Search in both directions at each viewpoint above, below and alongside the player. */
public record LocalProbe(Vec vantage, Vec direction) {
    private static final int EYE_VIEWS = 8;
    private static final int[] HEIGHTS = {-8, 0, 4, -4, 0, 8};

    public static LocalProbe at(Vec anchor, Pose original, double bearing, int index) {
        int local = index - SurfaceProbe.COUNT;
        if (local < 0 || index >= Scene.PROBES) throw new IllegalArgumentException("Invalid local probe");
        if (local < EYE_VIEWS) {
            double angle = Math.toRadians(bearing + local * 360.0 / EYE_VIEWS);
            return facing(original.position(), angle, local % 2 == 0 ? -.08 : .04);
        }

        int pair = (local - EYE_VIEWS) / 2;
        double angle = Math.toRadians(bearing + pair * 137.5);
        double radius = 6 + pair % 3 * 3;
        int height = HEIGHTS[pair / 3];
        Vec eye = anchor.add(new Vec(Math.sin(angle) * radius, height, Math.cos(angle) * radius));
        boolean reverse = local % 2 != 0;
        // Keep low views level enough to clear the floor. Look back into a chamber from a ledge.
        double slope = height == 0 ? (reverse ? .18 : -.08) : -Math.copySign(reverse ? .12 : .27, height);
        return facing(eye, angle + (reverse ? -Math.PI / 2 : Math.PI / 2), slope);
    }

    private static LocalProbe facing(Vec eye, double angle, double slope) {
        Vec direction = new Vec(Math.sin(angle), slope, Math.cos(angle));
        return new LocalProbe(eye, direction.scale(1 / direction.length()));
    }

    public Vec focus(double depth) {
        if (!Double.isFinite(depth)) return null;
        double distance = Math.min(12, depth - .5);
        return distance < 3 ? null : vantage.add(direction.scale(distance));
    }
}
