package dev.ohneb.afkcinematics.core.travel;

import dev.ohneb.afkcinematics.core.Geometry;
import dev.ohneb.afkcinematics.core.Scene;
import dev.ohneb.afkcinematics.core.Vec;

/** World-space constraints for a single render frame. The target is always the live rider. */
record TravelRoute(Geometry world, Vec target, Vec origin, Vec from, double bearing,
                   Scene.Kind activity, boolean frontViews) {
    static final double MINIMUM_REACH = .8;
    private static final int[] RECOVERY_ANGLES = {0, 180, 90, -90};
    private static final double[] LIFTS = {0, .75, 1.5, 3, 4.5, 6};

    boolean inFront(Vec point, Vec center) {
        if (frontViews || !activity.travel()) return false;
        double radians = Math.toRadians(bearing);
        Vec offset = point.subtract(center);
        return -Math.sin(radians) * offset.x() + Math.cos(radians) * offset.z() > .05;
    }

    /** Keep a side view a little behind the rider. During a turn leave more room
     * for the arm to follow before the next change of bearing reaches it. */
    Vec rearView(Vec desired, double heading) {
        if (frontViews) return desired;
        double lag = Math.abs(Math.IEEEremainder(bearing - heading, 360));
        double span = Math.max(0, 80 - .75 * lag);
        Vec arm = desired.subtract(origin);
        Vec local = arm.rotateY(-bearing);
        double angle = Math.toDegrees(Math.atan2(local.x(), -local.z()));
        if (Math.abs(angle) <= span) return desired;
        return origin.add(arm.rotateY(Math.clamp(angle, -span, span) - angle));
    }

    boolean usable(Vec point, double margin) {
        return !inFront(point, target) && Scene.inRange(point, target) && world.clear(point, point, margin)
            && world.visible(point, target, activity.walking() ? 0 : margin);
    }

    // Called after usable() has already tested the sightline to the live target.
    boolean bodyVisible(Vec point, Vec body) { return body.equals(target) || world.visible(point, body); }

    boolean connected(Vec point) { return from == null || world.clear(from, point); }

    boolean forecast(Vec point, Vec ahead) {
        // A trunk can miss the camera yet cross the view. These are preferences for steering.
        if (ahead.length() == 0) return world.clear(point, point, .15) && world.visible(point, target, .15);
        Vec halfway = ahead.scale(.5);
        return world.clear(point, point.add(ahead), .15)
            && world.visible(point.add(halfway), target.add(halfway), .15)
            && world.visible(point.add(ahead), target.add(ahead), .15);
    }

    Vec trailingArm(Vec offset) {
        return new Vec(0, offset.y(), -Math.hypot(offset.x(), offset.z())).rotateY(bearing);
    }

    Vec lowerBody() {
        if (!activity.walking()) return target;
        Vec body = new Vec(target.x(), Math.min(target.y(), origin.y()) - .65, target.z());
        return world.visible(target, body) ? body : target.add(new Vec(0, -.65, 0));
    }

    Vec avoid(Vec desired, Vec carried, Vec ahead, Vec body) {
        // Retaining a roomy route prevents oscillations beside steps and trunks.
        Vec best = null;
        double bestScore = Double.POSITIVE_INFINITY;
        if (carried.distance(target) >= Math.min(3.5, desired.distance(target) * .7)) {
            bestScore = score(carried, desired, carried, ahead, body, bestScore);
            if (Double.isFinite(bestScore)) best = carried;
        }
        Vec offset = desired.subtract(origin);
        Vec[] arms = {offset, offset.rotateY(-20), offset.rotateY(20), offset.rotateY(-40), offset.rotateY(40),
            trailingArm(offset)};
        int count = LIFTS.length + (activity.walking() ? 2 : 0);
        for (int i = 0; i < count; i++) {
            // Try two low, full-length alternatives under cover before shortening.
            double lift = i < LIFTS.length ? LIFTS[i] : (i == LIFTS.length ? .75 : .25) - offset.y();
            for (Vec arm : arms) {
                Vec candidate = origin.add(arm).add(new Vec(0, lift, 0));
                double score = score(candidate, desired, carried, ahead, body, bestScore);
                if (score < bestScore) {
                    best = candidate;
                    bestScore = score;
                }
            }
        }
        return best;
    }

    private double score(Vec point, Vec desired, Vec carried, Vec ahead, Vec body, double best) {
        double deviation = point.distance(desired), change = point.distance(carried);
        double score = deviation * deviation + change * change * .5;
        if (score >= best || !usable(point, .15)) return Double.POSITIVE_INFINITY;
        if (!bodyVisible(point, body)) score += 64;
        if (score < best && !forecast(point, ahead)) score += 256;
        if (score < best && !connected(point)) score += 256;
        return score;
    }

    double clearance() { return activity.walking() ? .15 : .3; }

    Vec closestClear(Vec direction, double maximum) {
        Vec point = nearby(direction, maximum, clearance());
        // The extra margin is optional at a corner. Camera clearance is always required.
        return point != null ? point : nearby(direction, maximum, 0);
    }

    private Vec nearby(Vec direction, double maximum, double margin) {
        Vec far = target.add(direction.scale(maximum));
        if (usable(far, margin)) return far;
        double minimum = Math.min(MINIMUM_REACH, maximum);
        Vec near = target.add(direction.scale(minimum));
        if (!usable(near, margin)) {
            for (int side : RECOVERY_ANGLES) {
                Vec candidate = new Vec(0, .2, -1.25).rotateY(bearing + side).add(target);
                if (usable(candidate, margin)) return candidate;
            }
            return null;
        }
        for (int i = 0; i < 10 && maximum - minimum > .01; i++) {
            double middle = (minimum + maximum) * .5;
            Vec candidate = target.add(direction.scale(middle));
            if (usable(candidate, margin)) {
                minimum = middle;
                near = candidate;
            } else maximum = middle;
        }
        return near;
    }
}
