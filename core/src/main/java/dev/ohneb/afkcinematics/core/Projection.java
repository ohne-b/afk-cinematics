package dev.ohneb.afkcinematics.core;

/** Visible half-width and half-height at unit depth, after the letterbox crop. */
public record Projection(double horizontal, double vertical) {
    /** The subject and padded half-extents are fractions of the rendered player box. */
    public static final double PLAYER_ANCHOR = .65;
    public static final double PLAYER_WIDTH_FACTOR = .6, PLAYER_HEIGHT_FACTOR = .7;

    public static Projection perspective(double fov, double aspect, boolean bars) {
        double slope = Math.tan(Math.toRadians(fov) * .5);
        return new Projection(slope * aspect, slope * (bars ? 1 - 2 * Letterbox.BAR_HEIGHT : 1));
    }

    // Choose a distance once per search, independently of live sprint and water modifiers.
    public static double distanceScale(double fov) {
        return Math.clamp(Math.tan(Math.toRadians(35)) / Math.tan(Math.toRadians(fov) * .5), .4, 1);
    }

    // A centered view must fit the body even at an oblique angle. Bound its vertical
    // projection by the enclosing sphere and its lateral span by the horizontal diagonal.
    public double trackingDistance(double width, double height) {
        double span = Math.sqrt(2) * width;
        double radius = Math.hypot(span, height);
        double across = radius + span / horizontal;
        double upright = radius * Math.hypot(1, 1 / vertical);
        return Math.max(across, upright);
    }

    public record Axes(Vec forward, Vec right, Vec up) {
        public static Axes of(Pose pose) {
            double yaw = Math.toRadians(pose.yaw()), pitch = Math.toRadians(pose.pitch());
            double sy = Math.sin(yaw), cy = Math.cos(yaw), sp = Math.sin(pitch), cp = Math.cos(pitch);
            return new Axes(new Vec(-sy * cp, -sp, cy * cp), new Vec(cy, 0, sy), new Vec(-sy * sp, cp, cy * sp));
        }
    }

    public Vec ray(Axes axes, double x, double y) {
        Vec direction = axes.forward.add(axes.right.scale(horizontal * x)).add(axes.up.scale(vertical * y));
        return direction.scale(1 / direction.length());
    }

    public boolean fits(Pose camera, Vec center, double halfWidth, double halfHeight, double fill) {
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

    public Vec frame(Vec camera, Vec subject, Vec aim, double width, double height) {
        Vec offset = subject.subtract(camera);
        double reach = offset.length();
        double radius = Math.hypot(width, height);
        if (reach <= radius) return subject;
        Pose desired = Pose.lookingAt(camera, aim);
        Pose adjusted = desired;
        if (!fits(desired, subject, width, height, .92)) {
            // Pitch changes the depth available for lead. Refit once after the first correction.
            adjusted = tilt(desired, offset, width, height);
            for (int i = 0; i < 2; i++) {
                double yaw = panAngle(desired.yaw(), adjusted.pitch(), offset, width, height);
                adjusted = tilt(new Pose(camera, yaw, desired.pitch()), offset, width, height);
            }
        } else if (reach >= 2 * radius) return aim;
        // As the boom shortens through a tight gap, smoothly remove both tilt and lead.
        if (reach < 2 * radius) {
            adjusted = Pose.lookingAt(camera, subject).blend(adjusted, (reach - radius) / radius);
        }
        return adjusted.lookAhead(reach);
    }

    private double panAngle(double yaw, double pitch, Vec offset, double width, double height) {
        double angle = Math.toRadians(pitch);
        double slope = horizontal * .92;
        double half = Math.atan(slope * Math.cos(angle));
        // At fixed pitch the same vertical end of every corner is nearest the lens.
        double y = offset.y() + Math.copySign(height, angle);
        double inset = slope * y * Math.sin(angle) * Math.cos(half);
        double center = Math.atan2(-offset.x(), offset.z());
        double lower = center - Math.PI, upper = center + Math.PI;
        for (int i = 0; i < 4; i++) {
            double x = offset.x() + ((i & 1) == 0 ? -width : width);
            double z = offset.z() + ((i & 2) == 0 ? -width : width);
            double bearing = unwrap(Math.atan2(-x, z), center);
            double distance = Math.max(1e-9, Math.hypot(x, z));
            double allowance = half - Math.asin(Math.clamp(inset / distance, -1, 1));
            lower = Math.max(lower, bearing - allowance);
            upper = Math.min(upper, bearing + allowance);
        }
        return Math.toDegrees(fitAngle(unwrap(Math.toRadians(yaw), center), lower, upper));
    }

    private static double unwrap(double angle, double center) {
        return center + Math.IEEEremainder(angle - center, 2 * Math.PI);
    }

    // If even a centered shot is too tight, share the overflow between the edges.
    private static double fitAngle(double angle, double lower, double upper) {
        return lower <= upper ? Math.clamp(angle, lower, upper) : (lower + upper) * .5;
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
        double pitch = fitAngle(Math.toRadians(pose.pitch()), lower, upper);
        return new Pose(pose.position(), pose.yaw(), Math.toDegrees(pitch));
    }

    /** Preserve the chosen yaw and only tilt down if a tight view needs foot room.
     * If even the unpadded box cannot fit, keep the head in frame. */
    public Pose frameStanding(Pose pose, Vec center, double width, double height, double requestedPitch) {
        Vec offset = center.subtract(pose.position());
        Pose desired = tilt(new Pose(pose.position(), pose.yaw(), requestedPitch), offset, width, height);
        if (desired.pitch() <= pose.pitch()) return pose;
        double angle = Math.toRadians(pose.yaw());
        double depth = offset.z() * Math.cos(angle) - offset.x() * Math.sin(angle);
        // Keep the crown just inside the upper plane even at the tightest pitch.
        double limit = Math.toDegrees(Math.atan(vertical) - Math.atan2(offset.y() + height, depth) - 1e-6);
        return new Pose(pose.position(), pose.yaw(), Math.clamp(limit, pose.pitch(), desired.pitch()));
    }

    public Shot pan(Shot shot, Vec subject, double width, double height) {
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
        return new Shot(shot.type(), shot.path(),
            subject.lerp(shot.focusStart(), low), subject.lerp(shot.focusEnd(), low), shot.duration());
    }
}
