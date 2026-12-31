package dev.ohneb.afkcinematics.core;

public interface Geometry {
    // Margins conservatively include motion between planning samples; runtime queries use zero.
    boolean clear(Vec from, Vec to, double margin);
    boolean visible(Vec camera, Vec subject, double margin);

    default boolean clear(Vec from, Vec to) { return clear(from, to, 0); }
    default boolean visible(Vec camera, Vec subject) { return visible(camera, subject, 0); }
    default Geometry forScene(Scene scene) { return this; }
    default double baseFov() { return 70; }

    /** Body anchor at the same interpolation instant as the rendered player. */
    default Vec playerSubject(Vec original) { return original; }

    /** Points on the stationary player that must remain visible independently of the aim. */
    default Vec[] playerTargets(Vec subject, boolean fullBody) { return new Vec[]{subject}; }

    default Scene scenery(Vec anchor, Pose original, double bearing, int probe) { return null; }
    default Scene wildlife(Vec anchor, double bearing, String lastSpecies, int probe) { return null; }
    default boolean available(Scene scene, Vec camera) { return true; }

    /** Snapshot of the selected animal, only while loaded, eligible and visible from this camera. */
    record WildlifeTarget(Vec center, double width, double height) {
        public Vec focus() { return center.add(new Vec(0, .05 * height, 0)); }

        public Vec vantage(double bearing, int probe) {
            double angle = Math.toRadians(bearing + probe * 137.5);
            double radius = Math.clamp(width * 5, 5, 9);
            // Keep the horizon in a close portrait. Try higher ground and a level view on retries.
            double lift = switch (probe % 3) {
                case 0 -> .25;
                case 1 -> .7;
                default -> 0;
            };
            return focus().add(new Vec(Math.sin(angle) * radius, lift, Math.cos(angle) * radius));
        }
    }
    default WildlifeTarget wildlifeTarget(Scene scene, Vec camera) { return null; }

    // A geometry without visual samples ranks all clear shots equally.
    default double viewQuality(Pose view) { return 5; }

    /** Bound both the moving aim and any subjects that must stay visible independently of it. */
    default boolean valid(Shot shot, Vec entry, Vec... subjects) {
        if (entry.distance(shot.start()) > 16) return false;
        if (!entry.equals(shot.start()) && !validCurve(CameraPath.line(entry, shot.start()),
            shot.focusStart(), shot.focusStart(), subjects, 5)) return false;
        return validCurve(shot.path(), shot.focusStart(), shot.focusEnd(), subjects, 5);
    }

    private boolean validCurve(CameraPath path, Vec focusStart, Vec focusEnd, Vec[] subjects, int splits) {
        CameraPath.Split halves = path.split(.5);
        Vec middle = halves.left().end(), focus = focusStart.lerp(focusEnd, .5);

        // A sightline interpolates its endpoints. Bound both excursions, including
        // the entire camera control hull, before testing a single padded sightline.
        double cameraMargin = path.reachFrom(middle);
        double margin = Math.max(cameraMargin, Math.max(focus.distance(focusStart), focus.distance(focusEnd)));
        if (margin <= .1 || splits == 0) {
            if (clear(path.start(), path.end(), path.chordMargin()) && visible(middle, focus, margin)
                && subjectsVisible(middle, focus, cameraMargin, subjects)) return true;
            // A coarse padded bound can touch an obstacle even on a clear route.
            if (splits == 0 || margin == 0) return false;
        }
        return validCurve(halves.left(), focusStart, focus, subjects, splits - 1)
            && validCurve(halves.right(), focus, focusEnd, subjects, splits - 1);
    }

    private boolean subjectsVisible(Vec camera, Vec focus, double margin, Vec[] subjects) {
        for (Vec subject : subjects) {
            if (!subject.equals(focus) && !visible(camera, subject, margin)) return false;
        }
        return true;
    }
}
