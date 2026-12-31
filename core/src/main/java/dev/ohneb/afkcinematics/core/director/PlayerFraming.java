package dev.ohneb.afkcinematics.core.director;

import dev.ohneb.afkcinematics.core.CameraPath;
import dev.ohneb.afkcinematics.core.Geometry;
import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Projection;
import dev.ohneb.afkcinematics.core.Shot;
import dev.ohneb.afkcinematics.core.Vec;
import dev.ohneb.afkcinematics.core.config.CinematicConfig;

/** Compose the standing player once per take or viewport change. */
record PlayerFraming(Projection lens, double halfWidth, double halfHeight) {
    private static final int SAMPLES = 8;

    static boolean clear(Geometry geometry, Shot shot, Vec subject) {
        Vec live = geometry.playerSubject(subject);
        return geometry.valid(shot, shot.start(), geometry.playerTargets(live, shot.type() == Shot.Type.PORTRAIT));
    }

    /** A zoomed-in lens needs extra working distance, including the near corner of the body.
     * Live lens modifiers may narrow the game FOV further when the camera enters water. */
    static double minimumDistance(CinematicConfig config, double normalFov) {
        double fov = config.fieldOfView(normalFov * .85);
        var lens = Projection.perspective(fov, .5, config.letterbox);
        return lens.trackingDistance(.36, 1.26) + .5;
    }

    /** A new window or lens can make even centered framing impossible. Only a
     * validated cut may replace the path. Keep low passes at their original height. */
    Shot fitDistance(Shot shot, Vec subject) {
        double nearest = Double.POSITIVE_INFINITY;
        boolean fits = true;
        for (int i = 0; i <= SAMPLES; i++) {
            Vec eye = shot.path().at((double)i / SAMPLES);
            Vec arm = eye.subtract(subject);
            nearest = Math.min(nearest, Math.hypot(arm.x(), arm.z()));
            if (!lens.fits(Pose.lookingAt(eye, subject), subject, halfWidth, halfHeight, .98)) fits = false;
        }
        if (fits) return shot;
        if (nearest < .01) return null;
        double scale = (lens.trackingDistance(halfWidth, halfHeight) + .5) / nearest;
        if (scale <= 1 || !Double.isFinite(scale)) return null;
        CameraPath path = shot.path();
        var wider = new CameraPath(extend(path.start(), subject, scale), extend(path.first(), subject, scale),
            extend(path.second(), subject, scale), extend(path.end(), subject, scale));
        var result = new Shot(shot.type(), wider, shot.focusStart(), shot.focusEnd(), shot.duration());
        // Compose and check the final aim separately. A pan may still need shortening.
        return result.inRange(subject) ? result : null;
    }

    private static Vec extend(Vec point, Vec subject, double scale) {
        Vec wide = subject.lerp(point, scale);
        return new Vec(wide.x(), point.y(), wide.z());
    }

    Shot compose(Shot shot, Vec subject, double bearing) {
        if (shot.type() == Shot.Type.PAN) {
            Shot pan = lens.pan(shot, subject, halfWidth, halfHeight);
            return fits(pan, subject, .98) ? pan : null;
        }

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
        if (fits(composed, subject, .9)) return composed;

        // A narrow crop can leave less room than the preferred framing. Preserve one
        // smooth linear aim instead of correcting the angle independently each frame.
        double low = 0, high = 1;
        Shot best = fits(shot, subject, .98) ? shot : null;
        for (int i = 0; i < 8; i++) {
            double scale = (low + high) * .5;
            Shot candidate = new Shot(shot.type(), shot.path(), subject.lerp(first, scale),
                subject.lerp(last, scale), shot.duration());
            if (fits(candidate, subject, .9)) {
                low = scale;
                best = candidate;
            } else high = scale;
        }
        return best;
    }

    /** Re-aim around a drifting body without restarting the take. Let the player
     * float vertically in place and follow larger changes of horizontal bearing. */
    Shot follow(Shot shot, Vec original, Vec live) {
        if (original.equals(live)) return shot;
        Vec drift = live.subtract(original);
        // Give small surface ripples room to settle before the camera follows.
        Vec aim = drift.scale(Pose.ease(drift.length() / .25));
        // A close camera can pan sharply when the player drifts past it. Ease
        // into following at about five degrees of drift at the opening distance.
        double slack = shot.start().distance(original) * .085;
        double across = Math.hypot(drift.x(), drift.z());
        double excess = Math.max(0, across - slack);
        Vec move = excess == 0 ? Vec.ZERO
            : new Vec(drift.x(), 0, drift.z()).scale(excess * excess / (across * across));
        Shot aimed = shift(shot, aim, move);
        if (fits(aimed, live, .98)) return aimed;

        // Translating the whole move by the drift gives the original composition
        // exactly. Find the smallest correction that also preserves both ends.
        double low = 0, high = 1;
        Shot best = shift(shot, drift, drift);
        for (int i = 0; i < 8; i++) {
            double scale = (low + high) * .5;
            Shot candidate = shift(shot, aim.lerp(drift, scale), move.lerp(drift, scale));
            if (fits(candidate, live, .98)) {
                best = candidate;
                high = scale;
            } else low = scale;
        }
        return best;
    }

    private static Shot shift(Shot shot, Vec aim, Vec move) {
        CameraPath p = shot.path();
        if (!move.equals(Vec.ZERO)) p = new CameraPath(p.start().add(move), p.first().add(move),
            p.second().add(move), p.end().add(move));
        return new Shot(shot.type(), p, shot.focusStart().add(aim), shot.focusEnd().add(aim), shot.duration());
    }

    private static Vec aim(Vec eye, Vec subject, double room, double lift) {
        var axes = Projection.Axes.of(Pose.lookingAt(eye, subject));
        double depth = eye.distance(subject);
        return subject.add(axes.right().scale(room * depth)).add(axes.up().scale(lift * depth));
    }

    /** Keep a little look room inside the player's block beside a wall. Scale both
     * endpoints together so a curved move retains the same smooth focus travel. */
    Shot compact(Shot shot, Vec subject) {
        double reach = Math.max(subject.distance(shot.focusStart()), subject.distance(shot.focusEnd()));
        if (reach <= .35) return null;
        double scale = .35 / reach;
        Shot compact = new Shot(shot.type(), shot.path(), subject.lerp(shot.focusStart(), scale),
            subject.lerp(shot.focusEnd(), scale), shot.duration());
        return fits(compact, subject, .98) ? compact : null;
    }

    private boolean fits(Shot shot, Vec subject, double fill) {
        for (int i = 0; i <= SAMPLES; i++) {
            Pose eye = shot.sample(shot.duration() * i / SAMPLES);
            if (!lens.fits(eye, subject, halfWidth, halfHeight, fill)) return false;
        }
        return true;
    }
}
