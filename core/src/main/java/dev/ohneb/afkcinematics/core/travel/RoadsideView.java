package dev.ohneb.afkcinematics.core.travel;

import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Vec;

/** A planted camera with a damped head and a fixed world position. */
final class RoadsideView {
    private Pose pose, previousAim;

    RoadsideView(Vec position, Vec focus) { pose = previousAim = Pose.lookingAt(position, focus); }

    Vec position() { return pose.position(); }

    Pose sample(Vec focus, double seconds) {
        if (seconds <= 0) return pose;
        Pose aim = Pose.lookingAt(position(), focus);
        // Integrate a linearly changing aim so low frame rates do not shorten the pan lag.
        double blend = -Math.expm1(-6 * seconds);
        double motion = 1 - blend / (6 * seconds);
        double yaw = Math.IEEEremainder(previousAim.yaw() - pose.yaw(), 360) * blend
            + Math.IEEEremainder(aim.yaw() - previousAim.yaw(), 360) * motion;
        double pitch = (previousAim.pitch() - pose.pitch()) * blend
            + (aim.pitch() - previousAim.pitch()) * motion;
        pose = new Pose(position(), pose.yaw() + Math.clamp(yaw, -45 * seconds, 45 * seconds),
            pose.pitch() + Math.clamp(pitch, -30 * seconds, 30 * seconds));
        previousAim = aim;
        return pose;
    }
}
