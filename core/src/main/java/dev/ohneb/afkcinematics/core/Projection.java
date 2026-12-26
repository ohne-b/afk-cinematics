package dev.ohneb.afkcinematics.core;

/** Visible half-width and half-height at unit depth, after the letterbox crop. */
record Projection(double horizontal, double vertical) {
    static Projection perspective(double fov, double aspect, boolean bars) {
        double slope = Math.tan(Math.toRadians(fov) * .5);
        return new Projection(slope * aspect, slope * (bars ? 1 - 2 * Letterbox.BAR_HEIGHT : 1));
    }

    record Axes(Vec forward, Vec right, Vec up) {
        static Axes of(Pose pose) {
            double yaw = Math.toRadians(pose.yaw()), pitch = Math.toRadians(pose.pitch());
            double sy = Math.sin(yaw), cy = Math.cos(yaw), sp = Math.sin(pitch), cp = Math.cos(pitch);
            return new Axes(new Vec(-sy * cp, -sp, cy * cp), new Vec(cy, 0, sy), new Vec(-sy * sp, cp, cy * sp));
        }
    }

    Vec ray(Axes axes, double x, double y) {
        Vec direction = axes.forward.add(axes.right.scale(horizontal * x)).add(axes.up.scale(vertical * y));
        return direction.scale(1 / direction.length());
    }

    boolean fits(Pose camera, Vec center, double halfWidth, double halfHeight, double fill) {
        Axes axes = Axes.of(camera);
        Vec offset = center.subtract(camera.position());
        Vec x = axes.forward.scale(horizontal * fill);
        Vec y = axes.forward.scale(vertical * fill);
        return inside(x.add(axes.right), offset, halfWidth, halfHeight)
            && inside(x.subtract(axes.right), offset, halfWidth, halfHeight)
            && inside(y.add(axes.up), offset, halfWidth, halfHeight)
            && inside(y.subtract(axes.up), offset, halfWidth, halfHeight);
    }

    // Test the furthest corner of the world-aligned body against each inward plane.
    private static boolean inside(Vec normal, Vec offset, double width, double height) {
        double extent = (Math.abs(normal.x()) + Math.abs(normal.z())) * width + Math.abs(normal.y()) * height;
        return normal.dot(offset) > extent;
    }

    /** Keep as much lead as fits. A close recovery with no room for the body centers the rider. */
    Vec frame(Vec camera, Vec subject, Vec aim, double width, double height) {
        if (fits(Pose.lookingAt(camera, aim), subject, width, height, .92)) return aim;
        if (!fits(Pose.lookingAt(camera, subject), subject, width, height, .92)) return subject;
        double low = 0, high = 1;
        for (int i = 0; i < 12; i++) {
            double middle = (low + high) * .5;
            Pose pose = Pose.lookingAt(camera, subject.lerp(aim, middle));
            if (fits(pose, subject, width, height, .92)) low = middle;
            else high = middle;
        }
        return subject.lerp(aim, low);
    }
}
