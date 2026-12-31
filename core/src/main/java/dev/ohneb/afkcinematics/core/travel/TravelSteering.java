package dev.ohneb.afkcinematics.core.travel;

import dev.ohneb.afkcinematics.core.Vec;

/** Keeps a clear route between frames and eases the camera arm around corners. */
final class TravelSteering {
    /** Direct goals already passed the full clearance, subject and connecting sweep checks this frame. */
    record Goal(Vec point, boolean direct) { }

    private final CameraCourse course;
    private Vec adjustmentVelocity = Vec.ZERO;
    private Vec avoidance;
    private double clearSeconds, searchSeconds;

    TravelSteering(CameraCourse course) { this.course = course; }

    void reset() {
        hold();
        avoidance = null;
        clearSeconds = searchSeconds = 0;
    }

    void hold() { adjustmentVelocity = Vec.ZERO; }

    void recover(Vec offset) {
        avoidance = offset.rotateY(-course.heading());
        clearSeconds = searchSeconds = 0;
    }

    Goal steer(TravelRoute route, Vec desired, Vec carried, Vec movement, double elapsed) {
        Vec origin = route.origin();
        // Start steering a broadside view before heading lag carries it past the rider.
        if (!course.turning() && route.inFront(desired, origin))
            desired = origin.add(desired.subtract(origin).rotateY(course.bearing() - course.heading()));
        Vec ahead = elapsed <= 0 ? Vec.ZERO : movement.scale(.65 / elapsed);
        ahead = new Vec(ahead.x(), 0, ahead.z());
        if (ahead.length() > 4) ahead = ahead.scale(4 / ahead.length());
        Vec body = route.lowerBody();
        // An unchanged camera arm needs no shortening or spring step. Check its
        // actual destination with the full margin before accepting it directly.
        boolean aligned = adjustmentVelocity.equals(Vec.ZERO) && carried.distance(desired) < 1e-8;
        double margin = aligned ? route.clearance() : .15;
        boolean clear = route.usable(desired, margin);
        boolean preferred = (clear || margin > .15 && route.usable(desired, .15))
            && route.bodyVisible(desired, body) && route.forecast(desired, ahead) && route.connected(desired);
        clearSeconds = preferred ? clearSeconds + elapsed : 0;
        if (preferred && (avoidance == null || clearSeconds >= .65)) {
            avoidance = null;
            return new Goal(desired, aligned && clear);
        }
        if (avoidance != null) {
            Vec retained = origin.add(avoidance.rotateY(course.heading()));
            searchSeconds += elapsed;
            if (route.usable(retained, 0) && route.bodyVisible(retained, body)
                && (searchSeconds < .15 || route.forecast(retained, ahead))) return new Goal(retained, false);
        }
        searchSeconds = 0;
        Vec best = route.avoid(desired, carried, ahead, body);
        if (best != null) avoidance = best.subtract(origin).rotateY(-course.heading());
        return new Goal(best == null ? desired : best, false);
    }

    Vec advance(TravelRoute route, Vec carried, Vec point, double movement, double elapsed) {
        Vec from = route.from();
        double limit = Math.max(.001, route.activity().walking() ? movement + elapsed * 6 : movement * 1.5 + elapsed * 12);
        if (route.activity().travel()) {
            Vec eased = ease(route, carried, steeringPoint(carried, point, route.target()), limit, elapsed);
            if (route.usable(eased, 0) && route.connected(eased)) return eased;
        }
        adjustmentVelocity = Vec.ZERO;
        // A straight shortcut around a sharp turn can run right past the subject.
        if (course.turning() && route.inFront(carried, route.target())) return null;
        double distance = from.distance(point);
        Vec step = distance > limit ? from.lerp(point, limit / distance) : point;
        return route.usable(step, 0) && route.connected(step) ? step : null;
    }

    // Approach a change of side along an arc. Easing straight across the rider
    // can put the camera almost overhead and reverse its yaw in one frame.
    private static Vec steeringPoint(Vec carried, Vec point, Vec target) {
        Vec a = carried.subtract(target), b = point.subtract(target);
        double dot = a.x() * b.x() + a.z() * b.z();
        double cross = a.x() * b.z() - a.z() * b.x();
        if (dot >= Math.abs(cross)) return point;
        double angle = Math.toDegrees(Math.atan2(cross, dot));
        return target.add(b.rotateY(Math.copySign(45, angle) - angle));
    }

    private Vec ease(TravelRoute route, Vec carried, Vec point, double limit, double elapsed) {
        Vec from = route.from(), origin = route.origin();
        // Dampen the change in framing relative to the filtered rig so a hop stays in shot.
        double spring = 6, decay = Math.exp(-spring * elapsed);
        Vec error = carried.subtract(point);
        Vec change = adjustmentVelocity.add(error.scale(spring)).scale(elapsed);
        Vec eased = point.add(error.add(change).scale(decay));
        adjustmentVelocity = adjustmentVelocity.subtract(change.scale(spring)).scale(decay);
        if (eased.distance(point) < .0001) {
            eased = point;
            adjustmentVelocity = Vec.ZERO;
        }
        double widening = eased.distance(origin) - carried.distance(origin);
        if (widening > elapsed * 2) {
            double amount = elapsed * 2 / widening;
            eased = carried.lerp(eased, amount);
            adjustmentVelocity = adjustmentVelocity.scale(amount);
        }
        double step = from.distance(eased);
        if (step > limit) {
            eased = from.lerp(eased, limit / step);
            adjustmentVelocity = adjustmentVelocity.scale(limit / step);
        }
        return eased;
    }
}
