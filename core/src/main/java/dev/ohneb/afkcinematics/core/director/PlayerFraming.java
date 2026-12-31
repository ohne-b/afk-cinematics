package dev.ohneb.afkcinematics.core.director;

import dev.ohneb.afkcinematics.core.Geometry;
import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Projection;
import dev.ohneb.afkcinematics.core.Shot;
import dev.ohneb.afkcinematics.core.Vec;
import dev.ohneb.afkcinematics.core.config.CinematicConfig;

/** Compose the standing player once per take or viewport change. The camera path stays intact. */
record PlayerFraming(Projection lens, double halfWidth, double halfHeight) {
    private static final int SAMPLES = 8;

    static boolean clear(Geometry geometry, Shot shot, Vec subject) {
        return geometry.valid(shot, shot.start(), geometry.playerTargets(subject, shot.type() == Shot.Type.PORTRAIT));
    }

    /** A zoomed-in lens needs extra working distance, including the near corner of the body.
     * Live lens modifiers may narrow the game FOV further when the camera enters water. */
    static double minimumDistance(CinematicConfig config, double normalFov) {
        double fov = config.fieldOfView(normalFov * .85);
        var lens = Projection.perspective(fov, .5, config.letterbox);
        return lens.trackingDistance(.36, 1.26) + .5;
    }

    Shot compose(Shot shot, Vec subject, double bearing) {
        if (shot.type() == Shot.Type.PAN) return lens.pan(shot, subject, halfWidth, halfHeight);

        // A profile wants space in front of the face. Pick the side at mid-take, so passing
        // through a head-on angle never flips the composition during an orbit.
        Vec facing = new Vec(0, 0, 1).rotateY(bearing);
        Pose middle = shot.sample(shot.duration() * .5);
        double profile = Projection.Axes.of(middle).right().dot(facing);
        double room = Math.clamp(profile * 1.6, -1, 1) * Math.min(.32, lens.horizontal() * .28);
        // In the closer portrait frame, keep the eyes above the horizontal center.
        double lift = shot.type() == Shot.Type.PORTRAIT ? -.035 : Math.min(.055, lens.vertical() * .09);
        Vec first = aim(shot.start(), subject, room, lift);
        Vec last = aim(shot.end(), subject, room, lift);
        Shot composed = new Shot(shot.type(), shot.path(), first, last, shot.duration());
        if (fits(composed, subject)) return composed;

        // A narrow crop can leave less room than the preferred framing. Preserve one
        // smooth linear aim instead of correcting the angle independently each frame.
        double low = 0, high = 1;
        Shot best = shot;
        for (int i = 0; i < 8; i++) {
            double scale = (low + high) * .5;
            Shot candidate = new Shot(shot.type(), shot.path(), subject.lerp(first, scale),
                subject.lerp(last, scale), shot.duration());
            if (fits(candidate, subject)) {
                low = scale;
                best = candidate;
            } else high = scale;
        }
        return best;
    }

    private static Vec aim(Vec eye, Vec subject, double room, double lift) {
        var axes = Projection.Axes.of(Pose.lookingAt(eye, subject));
        double depth = eye.distance(subject);
        return subject.add(axes.right().scale(room * depth)).add(axes.up().scale(lift * depth));
    }

    private boolean fits(Shot shot, Vec subject) {
        for (int i = 0; i <= SAMPLES; i++) {
            Pose eye = shot.sample(shot.duration() * i / SAMPLES);
            if (!lens.fits(eye, subject, halfWidth, halfHeight, .9)) return false;
        }
        return true;
    }
}
