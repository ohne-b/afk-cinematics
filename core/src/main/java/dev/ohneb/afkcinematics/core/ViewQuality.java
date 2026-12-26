package dev.ohneb.afkcinematics.core;

/** Ranks a three-by-three depth grid; safety is checked separately. */
public final class ViewQuality {
    public static final double RANGE = 32;
    private ViewQuality() { }

    public static double score(double[] depth, double pitch, boolean outdoors) {
        if (depth.length != 9) throw new IllegalArgumentException("Expected nine view samples");
        if (!Double.isFinite(pitch)) return 0;
        int unknown = 0, near = 0, foreground = 0, distant = 0;
        double open = 0, middle = 0, nearest = RANGE, farthest = 0;
        for (int i = 0; i < depth.length; i++) {
            double distance = depth[i];
            if (!Double.isFinite(distance) || distance < 0) { unknown++; continue; }
            distance = Math.min(distance, RANGE);
            if (distance < 3) {
                near++;
                if (i >= 6) foreground++;
            }
            if (distance == RANGE) distant++;
            if (i >= 3 && i <= 5) middle += distance / (3 * RANGE);
            open += Math.log1p(distance) / Math.log1p(RANGE);
            nearest = Math.min(nearest, distance);
            farthest = Math.max(farthest, distance);
        }
        if (unknown > 2 || depth[4] < 3 || !Double.isFinite(depth[4]) || near > 4) return 0;
        // A low camera naturally sees close ground below a clear horizon.
        double relief = depth[3] >= 6 && depth[4] >= 6 && depth[5] >= 6 ? .75 * foreground : 0;
        double layers = Math.min(1, (farthest - nearest) / 20);
        double steep = outdoors ? Math.max(0, Math.abs(pitch) - 22) / 25 : 0;
        return Math.max(0, open * 5 / 9 + middle * 3 + layers * 2 - near + relief - unknown - steep
            - Math.max(0, distant - 5) * 0.75);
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
