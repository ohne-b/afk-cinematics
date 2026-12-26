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
        return fitsAxis(axes.forward, axes.right, horizontal * fill, offset, halfWidth, halfHeight)
            && fitsAxis(axes.forward, axes.up, vertical * fill, offset, halfWidth, halfHeight);
    }

    private static boolean fitsAxis(Vec forward, Vec axis, double slope, Vec offset, double width, double height) {
        Vec depth = forward.scale(slope);
        return inside(depth.add(axis), offset, width, height) && inside(depth.subtract(axis), offset, width, height);
    }

    // Test the furthest world-aligned body corner against the inward plane.
    private static boolean inside(Vec normal, Vec offset, double width, double height) {
        double extent = (Math.abs(normal.x()) + Math.abs(normal.z())) * width + Math.abs(normal.y()) * height;
        return normal.dot(offset) > extent;
    }

    Vec frame(Vec camera, Vec subject, Vec aim, double width, double height) {
        Pose desired = Pose.lookingAt(camera, aim);
        if (fits(desired, subject, width, height, .92)) return aim;
        Vec offset = subject.subtract(camera);
        if (offset.length() <= Math.hypot(width, height)) return subject;
        // Solve pitch separately. A hop through the top of the frame should never cancel lateral lead.
        Pose adjusted = tilt(desired, offset, width, height);
        if (!fitsWidth(adjusted, offset, width, height)) {
            double center = Pose.lookingAt(camera, subject).yaw();
            double turn = Math.IEEEremainder(desired.yaw() - center, 360);
            adjusted = tilt(new Pose(camera, center, desired.pitch()), offset, width, height);
            double low = 0, high = 1;
            for (int i = 0; i < 12; i++) {
                double middle = (low + high) * .5;
                Pose trial = tilt(new Pose(camera, center + turn * middle, desired.pitch()), offset, width, height);
                if (fitsWidth(trial, offset, width, height)) {
                    low = middle;
                    adjusted = trial;
                } else high = middle;
            }
        }
        return adjusted.lookAhead(camera.distance(subject));
    }

    private boolean fitsWidth(Pose pose, Vec offset, double width, double height) {
        Axes axes = Axes.of(pose);
        return fitsAxis(axes.forward, axes.right, horizontal * .92, offset, width, height);
    }

    private Pose tilt(Pose pose, Vec offset, double width, double height) {
        double angle = Math.toRadians(pose.yaw());
        double depth = offset.z() * Math.cos(angle) - offset.x() * Math.sin(angle);
        double radius = width * (Math.abs(Math.cos(angle)) + Math.abs(Math.sin(angle)));
        double top = offset.y() + height, bottom = offset.y() - height;
        // The extremal elevation switches between the near and far edge at eye level.
        double up = Math.atan2(top, top > 0 ? depth - radius : depth + radius);
        double down = Math.atan2(bottom, bottom < 0 ? depth - radius : depth + radius);
        double half = Math.atan(vertical * .92);
        double lower = -down - half, upper = -up + half;
        double pitch = lower <= upper ? Math.clamp(Math.toRadians(pose.pitch()), lower, upper) : (lower + upper) * .5;
        return new Pose(pose.position(), pose.yaw(), Math.toDegrees(pitch));
    }

    Shot pan(Shot shot, Vec subject, double width, double height) {
        // Shorten both ends equally so every pace crosses the player at the midpoint.
        Vec offset = subject.subtract(shot.start());
        double low = 0, high = 1;
        for (int i = 0; i <= 12; i++) {
            double scale = i == 0 ? 1 : (low + high) * .5;
            Pose left = Pose.lookingAt(shot.start(), subject.lerp(shot.focusStart(), scale));
            Pose right = Pose.lookingAt(shot.start(), subject.lerp(shot.focusEnd(), scale));
            if (fitsWidth(left, offset, width, height) && fitsWidth(right, offset, width, height)) {
                if (scale == 1) return shot;
                low = scale;
            } else high = scale;
        }
        return new Shot(shot.type(), shot.start(), shot.control(), shot.end(),
            subject.lerp(shot.focusStart(), low), subject.lerp(shot.focusEnd(), low), shot.duration());
    }
}
