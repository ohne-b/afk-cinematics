package dev.ohneb.afkcinematics.core;

public record Shot(Type type, CameraPath path, Vec focusStart, Vec focusEnd, double duration) {
    public enum Type {
        ARC, DOLLY, DRIFT, CRANE, OVERHEAD(Use.SCENERY), FLYOVER, LOW_PASS, REVEAL,
        FLY_THROUGH(Use.SCENERY), TRAVERSE(Use.SCENERY), PAN, STILL,
        DIAGONAL_GLIDE(Use.SCENERY), RISING_PASS(Use.SCENERY), DESCENDING_PASS(Use.SCENERY), PULL_AWAY(Use.SCENERY),
        TRAIL(Use.TRAVEL), ESCORT(Use.TRAVEL), LEAD(Use.TRAVEL), WIDE_TRACK(Use.TRAVEL),
        ANGLER(Use.FISHING), CAST_LINE(Use.FISHING), FLOAT(Use.FISHING),
        LOW_ESCORT(Use.TRAVEL), HIGH_TRAIL(Use.TRAVEL), BROADSIDE(Use.TRAVEL), PASS_BY(Use.TRAVEL), OVERLOOK(Use.TRAVEL),
        PORTRAIT(Use.PLAYER), SWOOP(Use.SCENERY);

        private enum Use { SHARED, PLAYER, SCENERY, TRAVEL, FISHING }
        private final Use use;

        Type() { this(Use.SHARED); }
        Type(Use use) { this.use = use; }

        public boolean fixedTravel() { return this == PASS_BY || this == OVERLOOK; }
        public boolean fishingOnly() { return use == Use.FISHING; }
        public boolean travelOnly() { return use == Use.TRAVEL; }
        public boolean sceneryOnly() { return use == Use.SCENERY; }
        public boolean supportsAfk(boolean scenery) { return use == Use.SHARED || use == (scenery ? Use.SCENERY : Use.PLAYER); }
    }

    public Shot {
        if (type == null || path == null || focusStart == null || focusEnd == null
            || !Double.isFinite(duration) || duration <= 0) throw new IllegalArgumentException("Invalid shot");
    }

    public Shot(Type type, Vec start, Vec control, Vec end, Vec focusStart, Vec focusEnd, double duration) {
        this(type, CameraPath.quadratic(start, control, end), focusStart, focusEnd, duration);
    }

    public Vec start() { return path.start(); }
    public Vec end() { return path.end(); }

    public Shot scaleAbout(Vec subject, double scale) {
        if (scale == 1) return this;
        return new Shot(type, path.scaleAbout(subject, scale), subject.lerp(focusStart, scale),
            subject.lerp(focusEnd, scale), duration);
    }

    public boolean inRange(Vec anchor) { return path.inRange(anchor); }

    public Pose sample(double seconds) {
        double t = progress(seconds);
        return Pose.lookingAt(path.at(t), focusStart.lerp(focusEnd, t));
    }

    public Vec focus(double seconds) { return focusStart.lerp(focusEnd, progress(seconds)); }

    /** Keep the original movement speed, but cut before the full path finishes. */
    public Shot cutAfter(double seconds) {
        if (!Double.isFinite(seconds) || seconds <= 0 || seconds > duration)
            throw new IllegalArgumentException("Invalid cut time");
        if (seconds == duration) return this;
        return new Shot(type, path.split(seconds / duration).left(), focusStart, focus(seconds), seconds);
    }

    private double progress(double seconds) {
        return Math.clamp(seconds / duration, 0, 1);
    }
}
