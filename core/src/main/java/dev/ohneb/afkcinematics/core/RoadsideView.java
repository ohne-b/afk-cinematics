package dev.ohneb.afkcinematics.core;

/** A planted camera: only its head moves. Framing includes the subject's body and letterbox crop. */
final class RoadsideView {
    private Pose pose;

    RoadsideView(Vec position, Vec focus) { pose = Pose.lookingAt(position, focus); }

    Pose sample(Vec focus, double seconds) {
        Pose aim = Pose.lookingAt(pose.position(), focus);
        double blend = 1 - Math.exp(-seconds * 6);
        double yaw = Math.IEEEremainder(aim.yaw() - pose.yaw(), 360);
        pose = new Pose(pose.position(), pose.yaw() + Math.clamp(yaw * blend, -45 * seconds, 45 * seconds),
            pose.pitch() + Math.clamp((aim.pitch() - pose.pitch()) * blend, -30 * seconds, 30 * seconds));
        return pose;
    }
}
