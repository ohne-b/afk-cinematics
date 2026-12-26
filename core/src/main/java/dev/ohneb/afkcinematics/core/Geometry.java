package dev.ohneb.afkcinematics.core;

public interface Geometry {
    // Margins conservatively include motion between planning samples; runtime queries use zero.
    boolean clear(Vec from, Vec to, double margin);
    boolean visible(Vec camera, Vec subject, double margin);

    default boolean clear(Vec from, Vec to) { return clear(from, to, 0); }
    default boolean visible(Vec camera, Vec subject) { return visible(camera, subject, 0); }
    default Geometry forScene(Scene scene) { return this; }
    default double baseFov() { return 70; }

    default Scene scenery(Vec anchor, Pose original, double bearing, int probe) { return null; }
    default Scene wildlife(Vec anchor, double bearing, String lastSpecies, int probe) { return null; }
    default boolean available(Scene scene, Vec camera) { return true; }
    // A geometry without visual samples ranks all clear shots equally.
    default double viewQuality(Pose view) { return 5; }

    /** Bound both the moving aim and any subjects that must stay visible independently of it. */
    default boolean valid(Shot shot, Vec entry, Vec... subjects) {
        if (entry.distance(shot.start()) > 16) return false;
        if (!entry.equals(shot.start()) && !validCurve(entry, entry.lerp(shot.start(), .5), shot.start(),
            shot.focusStart(), shot.focusStart(), subjects, 5)) return false;
        return validCurve(shot.start(), shot.control(), shot.end(), shot.focusStart(), shot.focusEnd(), subjects, 5);
    }

    private boolean validCurve(Vec start, Vec control, Vec end, Vec focusStart, Vec focusEnd,
                               Vec[] subjects, int splits) {
        Vec left = start.lerp(control, .5), right = control.lerp(end, .5);
        Vec middle = left.lerp(right, .5), focus = focusStart.lerp(focusEnd, .5);

        // A quadratic stays inside its control triangle. A sightline interpolates its
        // endpoints, so padding by the greater endpoint excursion encloses its sweep.
        double cameraMargin = Math.max(middle.distance(control), Math.max(middle.distance(start), middle.distance(end)));
        double margin = Math.max(cameraMargin, Math.max(focus.distance(focusStart), focus.distance(focusEnd)));
        if (margin <= .1 || splits == 0) {
            double bend = middle.distance(start.lerp(end, .5));
            if (clear(start, end, bend) && visible(middle, focus, margin)
                && subjectsVisible(middle, focus, cameraMargin, subjects)) return true;
            // A coarse padded bound can touch an obstacle even on a clear route.
            if (splits == 0 || margin == 0) return false;
        }
        return validCurve(start, left, middle, focusStart, focus, subjects, splits - 1)
            && validCurve(middle, right, end, focus, focusEnd, subjects, splits - 1);
    }

    private boolean subjectsVisible(Vec camera, Vec focus, double margin, Vec[] subjects) {
        for (Vec subject : subjects) {
            if (!subject.equals(focus) && !visible(camera, subject, margin)) return false;
        }
        return true;
    }
}
