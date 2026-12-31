package dev.ohneb.afkcinematics.core.travel;

import dev.ohneb.afkcinematics.core.Scene;
import dev.ohneb.afkcinematics.core.Vec;
import dev.ohneb.afkcinematics.core.config.CinematicConfig;

/** Smooth travel velocity for framing and short predictions, independent of the player's look. */
final class TravelLead {
    private final double strength;
    private Vec velocity = Vec.ZERO, panVelocity;

    TravelLead(CinematicConfig.Motion motion) {
        strength = switch (motion) {
            case GENTLE -> 1;
            case REDUCED -> .3;
            case STILL -> 0;
        };
    }

    void reset() {
        velocity = Vec.ZERO;
        panVelocity = null;
    }

    void measure(Vec movement, double seconds) {
        if (seconds <= 0) return;
        Vec measured = movement.scale(1 / seconds);
        velocity = velocity.lerp(measured, -Math.expm1(-Math.min(.25, seconds) * 5));
    }

    double speed() { return velocity.length(); }
    Vec predict(Vec target, double seconds) { return target.add(velocity.scale(seconds)); }

    /** Relax toward center at rest, then give moving subjects space along the actual path. */
    Vec tracking(TravelRoute route, Vec point, Vec focus) {
        if (strength == 0) return focus;
        Vec offset = focus.subtract(route.origin());
        double length = Math.hypot(offset.x(), offset.z());
        if (length == 0) return focus; // A centered tunnel shot deliberately has no lead.

        // Compensate for the damped tracking point before adding the composition's
        // lead. Normalize gently near rest so tiny movements cannot swing the lens.
        double cruise = switch (route.activity()) {
            case FLIGHT -> 24;
            case RIDE -> 12;
            case BOAT, MINECART -> 8;
            default -> 5;
        };
        Vec motion = new Vec(velocity.x(), 0, velocity.z());
        double lag = FollowMotion.lag(route.activity().walking());
        Vec advance = motion.scale(lag + .75 * length / Math.hypot(motion.length(), cruise));
        Vec lead = new Vec(offset.x(), 0, offset.z()).scale(.25).add(advance);

        double arm = point.distance(route.origin());
        double lift = route.activity() == Scene.Kind.FLIGHT
            ? Math.min(3, arm * .18) * velocity.y() / Math.hypot(velocity.y(), 10) : 0;
        Vec aim = route.origin().add(limit(lead, arm)).add(new Vec(0, offset.y() + lift, 0));
        return focus.lerp(aim, strength);
    }

    // Roll off smoothly between 40% and 60% of the arm as the camera moves in.
    // Even a fast subject approaching the camera must not pull the aim past it.
    private static Vec limit(Vec lead, double arm) {
        double length = lead.length();
        double extra = length - arm * .4;
        if (extra <= 0) return lead;
        double span = arm * .2;
        double reach = arm * .4 + span * extra / Math.hypot(span, extra);
        return lead.scale(reach / length);
    }

    /** After a pan expires, compensate for tracking lag without chasing every stride. */
    Vec recoveredPan(TravelRoute route, double seconds, boolean cut) {
        if (cut || panVelocity == null) panVelocity = velocity;
        else {
            // Catch up quickly on launch, then ease the response at cruising speed.
            double response = Math.min(5, 1.5 + velocity.distance(panVelocity) * .2);
            panVelocity = panVelocity.lerp(velocity, -Math.expm1(-seconds * response));
        }
        double lag = FollowMotion.lag(route.activity().walking());
        return route.origin().add(new Vec(panVelocity.x() * lag, 0, panVelocity.z() * lag));
    }

    Vec planted(TravelRoute route) {
        // The pan already smooths horizontal movement. Keep the filtered height over jumps.
        Vec target = new Vec(route.target().x(), route.origin().y(), route.target().z());
        return target.add(new Vec(velocity.x(), 0, velocity.z()).scale(.15 * strength));
    }
}
