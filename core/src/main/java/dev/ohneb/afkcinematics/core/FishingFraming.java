package dev.ohneb.afkcinematics.core;

/** Shared composition constraints for the planned cast and its final world-space view. */
public final class FishingFraming {
    private FishingFraming() { }

    // Spend the planning margin on ordinary hook drift before requesting a cut.
    public static boolean fits(Pose pose, Vec subject, Vec bobber, Projection lens) {
        return fits(pose, subject, bobber, lens, 1);
    }

    // Before rotating the shot by the course, reserve both boxes' horizontal
    // diagonals so the world-aligned body and float survive any heading.
    public static boolean fitsLocal(Pose pose, Vec subject, Vec bobber, Projection lens) {
        return fits(pose, subject, bobber, lens, Math.sqrt(2));
    }

    public static boolean fitsLocal(Shot shot, Vec subject, Vec bobber, Projection lens) {
        for (int i = 0; i <= 4; i++) {
            if (!fitsLocal(shot.sample(shot.duration() * i / 4), subject, bobber, lens)) return false;
        }
        return true;
    }

    private static boolean fits(Pose pose, Vec subject, Vec bobber, Projection lens, double widthScale) {
        return lens.fits(pose, subject, .36 * widthScale, 1.26, .98) && lens.fits(pose, bobber, .16 * widthScale, .16, .98)
            && !anglerHidesFloat(pose.position(), subject, bobber);
    }

    // Terrain queries exclude the player. Check the closest horizontal approach
    // of the float's sightline to the standing player's silhouette separately.
    public static boolean anglerHidesFloat(Vec eye, Vec subject, Vec bobber) {
        Vec line = eye.subtract(bobber), cast = subject.subtract(bobber);
        double squared = line.x() * line.x() + line.z() * line.z();
        double along = line.x() * cast.x() + line.z() * cast.z();
        if (along <= 0 || along >= squared) return false;
        double t = along / squared;
        Vec offset = line.scale(t).subtract(cast);
        return Math.hypot(offset.x(), offset.z()) < .42 && offset.y() < .7 && offset.y() > -1.2;
    }
}
