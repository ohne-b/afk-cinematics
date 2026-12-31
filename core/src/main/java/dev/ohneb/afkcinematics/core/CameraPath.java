package dev.ohneb.afkcinematics.core;

/** A cubic Bézier in world or subject coordinates. Its four points bound the entire move. */
public record CameraPath(Vec start, Vec first, Vec second, Vec end) {
    public CameraPath {
        if (start == null || first == null || second == null || end == null)
            throw new IllegalArgumentException("Invalid camera path");
    }

    public static CameraPath line(Vec start, Vec end) {
        return new CameraPath(start, start.lerp(end, 1.0 / 3), end.lerp(start, 1.0 / 3), end);
    }

    /** Elevate a quadratic to a cubic without changing its shape or speed. */
    static CameraPath quadratic(Vec start, Vec control, Vec end) {
        if (start == null || control == null || end == null) throw new IllegalArgumentException("Invalid camera path");
        return new CameraPath(start, start.lerp(control, 2.0 / 3), end.lerp(control, 2.0 / 3), end);
    }

    public Vec at(double t) {
        if (t <= 0) return start;
        if (t >= 1) return end;
        // Work in offsets to retain precision at distant world coordinates.
        double u = 1 - t;
        return start.add(first.subtract(start).scale(3 * u * u * t)
            .add(second.subtract(start).scale(3 * u * t * t))
            .add(end.subtract(start).scale(t * t * t)));
    }

    record Split(CameraPath left, CameraPath right) { }

    /** De Casteljau subdivision is shared by editorial cuts and terrain validation. */
    Split split(double t) {
        Vec a = start.lerp(first, t), b = first.lerp(second, t), c = second.lerp(end, t);
        Vec d = a.lerp(b, t), e = b.lerp(c, t);
        Vec middle = d.lerp(e, t);
        return new Split(new CameraPath(start, a, d, middle), new CameraPath(middle, e, c, end));
    }

    public double reachFrom(Vec point) {
        return Math.max(Math.max(point.distance(start), point.distance(end)),
            Math.max(point.distance(first), point.distance(second)));
    }

    /** The difference from the chord is a cubic with zero endpoints. The two
     * interior weights sum to 3t(1-t), at most 3/4, even across an inflection. */
    double chordMargin() {
        double a = first.distance(start.lerp(end, 1.0 / 3));
        double b = second.distance(end.lerp(start, 1.0 / 3));
        return .75 * Math.max(a, b);
    }

    public CameraPath scaleAbout(Vec origin, double scale) {
        return new CameraPath(origin.lerp(start, scale), origin.lerp(first, scale),
            origin.lerp(second, scale), origin.lerp(end, scale));
    }

    boolean inRange(Vec anchor) {
        return Scene.inRange(start, anchor) && Scene.inRange(first, anchor)
            && Scene.inRange(second, anchor) && Scene.inRange(end, anchor);
    }
}
