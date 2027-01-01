package dev.ohneb.afkcinematics.core.travel;

import dev.ohneb.afkcinematics.core.Vec;

/** A damped tracking point shared by the camera and its aim. */
final class FollowMotion {
    private record Axis(double position, double velocity) { }
    private Vec position, velocity = Vec.ZERO, previous;
    private double groundY, airborne, previousHeight, verticalSpring = 7;
    private boolean landed;

    FollowMotion(Vec start) { reset(start); }

    void reset(Vec start) {
        position = start;
        hold(start, true);
    }

    void hold(Vec next, boolean trackHeight) {
        if (trackHeight) groundY = next.y();
        previous = new Vec(next.x(), groundY, next.z());
        velocity = Vec.ZERO;
        previousHeight = next.y();
        airborne = 0;
        verticalSpring = 7;
        landed = false;
    }

    // A landing can last only one tick and fall entirely between two rendered frames.
    void groundedAt(double height) {
        landed = airborne > 0;
        groundY = height;
        airborne = 0;
    }

    Vec follow(Vec next, double seconds, boolean walking, boolean grounded) {
        if (seconds <= 0) return position;
        if (!walking || grounded) {
            // During the touchdown tick the rendered position can still be above the ground.
            if (!walking || !landed) groundY = next.y();
            airborne = 0;
        } else {
            landed = false;
            airborne += seconds;
            // Let a short hop move within the frame; follow sustained falls and new landings.
            if (airborne > .65 || next.y() < groundY - .7) groundY = next.y();
        }
        Vec destination = new Vec(next.x(), groundY, next.z());
        double horizontalSpring = horizontalSpring(walking);
        Axis x = advance(position.x(), velocity.x(), previous.x(), destination.x(), horizontalSpring, seconds);
        double response = walking ? 7 : 10;
        // Keep airborne tracking lag near 1.5 blocks even during a long fall; landings still ease in.
        if (!walking || !grounded) response = Math.max(response, Math.min(120, Math.abs(next.y() - previousHeight) / seconds * 4 / 3));
        // Retain the faster damping briefly after landing so existing downward velocity cannot overshoot.
        verticalSpring = Math.max(response, verticalSpring * Math.exp(-seconds * 4));
        Axis y = advance(position.y(), velocity.y(), previous.y(), destination.y(), verticalSpring, seconds);
        Axis z = advance(position.z(), velocity.z(), previous.z(), destination.z(), horizontalSpring, seconds);
        position = new Vec(x.position(), y.position(), z.position());
        velocity = new Vec(x.velocity(), y.velocity(), z.velocity());
        previous = destination;
        previousHeight = next.y();
        return position;
    }

    private static double horizontalSpring(boolean walking) { return walking ? 10 : 18; }

    /** At constant speed the two damped stages each lag by one response time. */
    static double lag(boolean walking) { return 2 / horizontalSpring(walking); }

    private static Axis advance(double position, double velocity, double from, double to, double spring, double seconds) {
        // Exact critical damping for a linearly moving target, independent of frame rate.
        double speed = (to - from) / seconds;
        double offset = position - from + 2 * speed / spring;
        double change = (velocity - speed + spring * offset) * seconds;
        double decay = Math.exp(-spring * seconds);
        return new Axis(to - 2 * speed / spring + (offset + change) * decay,
            speed + (velocity - speed - spring * change) * decay);
    }
}
