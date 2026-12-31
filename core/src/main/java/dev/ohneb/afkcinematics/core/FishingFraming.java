package dev.ohneb.afkcinematics.core;

/** Shared composition constraints for the planned cast and its final world-space view. */
public final class FishingFraming {
    private FishingFraming() { }

    // Spend the planning margin on ordinary hook drift before requesting a cut.
    public static boolean fits(Pose pose, Vec subject, Vec bobber, Projection lens) {
        return lens.fits(pose, subject, .36, 1.26, .98) && lens.fits(pose, bobber, .16, .16, .98)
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
