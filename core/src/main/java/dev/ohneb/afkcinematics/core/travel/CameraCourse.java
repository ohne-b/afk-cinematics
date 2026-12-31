package dev.ohneb.afkcinematics.core.travel;

import dev.ohneb.afkcinematics.core.Vec;

/** Damped heading and boom length. Only an explicit cut can snap to a new course. */
final class CameraCourse {
    private double heading, bearing, turnVelocity, scale = 1, scaleVelocity;
    private boolean active, tightTurn, requested;

    void follow(double degrees) {
        if (!Double.isFinite(degrees)) return;
        bearing = degrees;
        if (!active) {
            active = true;
            snap();
        }
    }

    void hold() {
        bearing = heading;
        turnVelocity = 0;
    }

    void snap() {
        heading = bearing;
        turnVelocity = scaleVelocity = 0;
        scale = 1;
        tightTurn = requested = false;
    }

    boolean active() { return active; }
    double heading() { return heading; }
    double bearing() { return bearing; }
    private double delta() { return Math.IEEEremainder(bearing - heading, 360); }
    boolean turning() { return tightTurn || Math.abs(delta()) >= 20; }

    boolean reversal() {
        if (!active || requested || Math.abs(delta()) < 155) return false;
        requested = true;
        return true;
    }

    Vec offset(Vec local, double minimum, boolean tracking) {
        double radius = Math.hypot(local.x(), local.z());
        if (!tracking) minimum = Math.min(minimum, radius);
        double length = radius == 0 ? 1 : Math.max(scale, minimum / radius);
        return new Vec(local.x() * length, local.y(), local.z() * length).rotateY(heading);
    }

    void update(double seconds, boolean travel, double radius) {
        if (!active || seconds <= 0) return;
        double change = delta();
        if (!travel || Math.abs(change) < 12) tightTurn = false;
        else if (Math.abs(change) > 55) tightTurn = true;
        shorten(seconds);
        double speed = Math.min(22 / (scale * scale), Math.max(22, Math.toDegrees(4 / Math.max(1, radius))));
        double spring = 3.5;
        double correction = (turnVelocity - spring * change) * seconds;
        double decay = Math.exp(-spring * seconds);
        heading += Math.clamp(change + (correction - change) * decay, -speed * seconds, speed * seconds);
        turnVelocity = Math.clamp((turnVelocity - spring * correction) * decay, -speed, speed);
    }

    private void shorten(double seconds) {
        double target = tightTurn ? .6 : 1;
        double spring = tightTurn ? 3 : 1.5;
        double error = scale - target;
        double correction = (scaleVelocity + spring * error) * seconds;
        double decay = Math.exp(-spring * seconds);
        scale = Math.clamp(target + (error + correction) * decay, .6, 1);
        scaleVelocity = (scaleVelocity - spring * correction) * decay;
    }
}
