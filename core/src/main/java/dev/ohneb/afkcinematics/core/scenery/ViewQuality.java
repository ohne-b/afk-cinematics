package dev.ohneb.afkcinematics.core.scenery;

import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Projection;
import dev.ohneb.afkcinematics.core.Vec;

/** Ranks a three-by-three depth grid; safety is checked separately. */
public final class ViewQuality {
    public static final double RANGE = 32;
    private ViewQuality() { }

    /** A front-facing wall has one depth even though the outer rays travel farther. */
    public static double forwardDepth(Vec forward, Vec ray, double distance) {
        if (distance <= 0 || distance >= RANGE) return distance;
        return distance * ray.dot(forward);
    }

    public static double score(double[] depth, double pitch, boolean outdoors) {
        if (depth.length != 9) throw new IllegalArgumentException("Expected nine view samples");
        if (!Double.isFinite(pitch) || !Double.isFinite(depth[4]) || depth[4] < 3) return 0;
        int unknown = 0, near = 0, foreground = 0, distant = 0;
        double open = 0, horizon = 0, reach = 0, nearest = RANGE, farthest = 0;
        for (int i = 0; i < depth.length; i++) {
            double distance = depth[i];
            if (!Double.isFinite(distance) || distance < 0) { unknown++; continue; }
            distance = Math.min(distance, RANGE);
            if (distance < 3) {
                near++;
                if (i >= 6) foreground++;
            }
            if (distance == RANGE) distant++;
            if (i >= 3 && i <= 5) {
                horizon += Math.min(1, distance / 20) * (i == 4 ? .5 : .25);
                reach = Math.max(reach, distance);
            }
            open += Math.min(1, distance / 12);
            nearest = Math.min(nearest, distance);
            farthest = Math.max(farthest, distance);
        }
        if (unknown > 2 || near > 4) return 0;
        // A low camera naturally sees close ground below a clear horizon.
        boolean clearHorizon = Double.isFinite(depth[3]) && Double.isFinite(depth[5])
            && depth[3] >= 6 && depth[4] >= 6 && depth[5] >= 6;
        double occlusion = near - (clearHorizon ? .75 * foreground : 0) + unknown;
        // Sky above a bank can span the whole depth range. Reward that contrast
        // in proportion to the opening through the middle of the frame.
        double layers = Math.min(1, (farthest - nearest) / 20) * Math.clamp((reach - 3) / 12, 0, 1);
        double parallax = .5 * lateral(depth, 3) + .25 * (lateral(depth, 0) + lateral(depth, 6));
        double steep = outdoors ? Math.max(0, Math.abs(pitch) - 22) / 25 : 0;
        double empty = Math.max(0, distant - 5) * .65;
        double score = open / 3 + 2 * horizon + 2 * layers + 3 * parallax;
        return Math.max(0, score - occlusion - steep - empty) * Math.min(1, depth[4] / 7);
    }

    // At a given camera speed, the separation of two features on screen changes
    // with the difference in inverse depths. Either side can frame the subject.
    private static double lateral(double[] depth, int row) {
        return Math.max(separation(depth[row], depth[row + 1]), separation(depth[row + 2], depth[row + 1]));
    }

    private static double separation(double a, double b) {
        if (!Double.isFinite(a) || !Double.isFinite(b) || a < 3 || b < 3) return 0;
        return Math.min(1, 10 * Math.abs(1 / Math.min(a, RANGE) - 1 / Math.min(b, RANGE)));
    }

    public static boolean frames(Pose pose, Vec center, double width, double height,
                                 double fov, double aspect, boolean letterbox) {
        return Projection.perspective(fov, aspect, letterbox).fits(pose, center, width * .5, height * .5, .95);
    }

    public static Vec[] directions(Pose pose, double verticalFov, double aspect, boolean letterbox) {
        Projection projection = Projection.perspective(verticalFov, aspect, letterbox);
        Projection.Axes axes = Projection.Axes.of(pose);
        Vec[] rays = new Vec[9];
        for (int row = 0; row < 3; row++) {
            for (int column = 0; column < 3; column++) {
                rays[row * 3 + column] = projection.ray(axes, (column - 1) * .65, (1 - row) * .65);
            }
        }
        return rays;
    }
}
