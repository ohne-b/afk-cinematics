package dev.ohneb.afkcinematics.core.travel;

import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Vec;

/** A planted camera with a damped head and a fixed world position. */
final class RoadsideView {
    private Pose pose, previousAim;
    private double riderYaw;

    RoadsideView(Vec position, Vec focus, Vec rider) {
        pose = previousAim = Pose.lookingAt(position, focus);
        riderYaw = Pose.lookingAt(position, rider).yaw();
    }

    Vec position() { return pose.position(); }

    Pose sample(Vec focus, Vec rider, double seconds) {
        if (seconds <= 0) return pose;
        Pose aim = Pose.lookingAt(position(), focus);
        double bearing = Pose.lookingAt(position(), rider).yaw();
        pose = pan(aim, bearing, seconds);
        previousAim = aim;
        riderYaw = bearing;
        return pose;
    }

    Pose preview(Vec focus, Vec rider, double seconds) {
        return pan(Pose.lookingAt(position(), focus), Pose.lookingAt(position(), rider).yaw(), seconds);
    }

    private Pose pan(Pose aim, double bearing, double seconds) {
        // Carry most of the rider's horizontal motion directly. Damping the entire
        // turn would put a fast rider outside a narrow frame even with no look room.
        double follow = .9 * Math.IEEEremainder(bearing - riderYaw, 360);
        // Integrate the remaining change in aim at a consistent rate across frame rates.
        double blend = -Math.expm1(-6 * seconds);
        double motion = 1 - blend / (6 * seconds);
        double yaw = Math.IEEEremainder(previousAim.yaw() - pose.yaw(), 360) * blend
            + Math.IEEEremainder(aim.yaw() - previousAim.yaw(), 360) * motion + follow * (1 - motion);
        double pitch = (previousAim.pitch() - pose.pitch()) * blend
            + (aim.pitch() - previousAim.pitch()) * motion;
        return new Pose(position(), pose.yaw() + Math.clamp(yaw, -45 * seconds, 45 * seconds),
            pose.pitch() + Math.clamp(pitch, -30 * seconds, 30 * seconds));
    }
}
