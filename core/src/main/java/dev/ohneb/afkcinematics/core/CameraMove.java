package dev.ohneb.afkcinematics.core;

import java.util.Random;

/** Build a path in coordinates relative to the subject. Only the finished shot uses world coordinates. */
final class CameraMove {
    private static final double FULL_LENGTH = CinematicConfig.Pace.LONG.maximumSeconds;

    private final Shot.Type type;
    private final Vec subject, start, forward, lateral;
    private final boolean scenery, aerial, water;
    private final double amount, side, radius, maxRadius;

    static Shot compose(Scene scene, Shot.Type type, Vec offset, CinematicConfig.Motion motion,
                        CinematicConfig.Pace pace, Random random) {
        if (Math.hypot(offset.x(), offset.z()) < (scene.scenery() ? .3 : 1.25)) return null;
        double amount = motion == CinematicConfig.Motion.REDUCED ? .3 : 1;
        var move = new CameraMove(scene, type, offset, amount, random.nextBoolean() ? 1 : -1);
        double sweep = type == Shot.Type.ARC ? (20 + random.nextDouble() * 15) * amount : 0;
        double duration = pace.minimumSeconds + random.nextDouble() * (pace.maximumSeconds - pace.minimumSeconds);
        if (type == Shot.Type.PAN) return move.pan(duration);
        Shot take = move.path(sweep).cutAfter(duration);
        if (type != Shot.Type.STILL && take.start().distance(take.end()) < .01) return null;
        return take;
    }

    private CameraMove(Scene scene, Shot.Type type, Vec offset, double amount, double side) {
        this.type = type;
        this.subject = scene.focus();
        this.scenery = scene.scenery();
        this.aerial = scene.kind() == Scene.Kind.AERIAL;
        this.water = scene.kind() == Scene.Kind.WATER;
        this.amount = amount;
        this.side = side;
        maxRadius = aerial ? 24 : scenery ? 12 : 14;
        start = opening(limit(offset));
        radius = Math.hypot(start.x(), start.z());
        forward = new Vec(-start.x() / radius, 0, -start.z() / radius);
        lateral = new Vec(forward.z(), 0, -forward.x()).scale(side);
    }

    private Vec opening(Vec offset) {
        return switch (type) {
            case PULL_AWAY -> new Vec(offset.x() * .65, offset.y(), offset.z() * .65);
            case LOW_PASS -> new Vec(offset.x(), scenery ? .25 : -.6, offset.z());
            case DESCENDING_PASS, FLYOVER -> water ? offset
                : new Vec(offset.x(), Math.max(offset.y(), scenery ? 6 : 4), offset.z());
            case REVEAL -> {
                double scale = Math.min(1, 7 / Math.hypot(offset.x(), offset.z()));
                yield new Vec(offset.x() * scale, Math.min(offset.y(), 1.2), offset.z() * scale);
            }
            default -> offset;
        };
    }

    private Shot path(double sweep) {
        return switch (type) {
            case ARC -> arc(sweep);
            case DOLLY -> dolly();
            case DRIFT, LOW_PASS -> {
                double tracking = type == Shot.Type.LOW_PASS ? .5 : .35;
                yield slide(lateral.scale(scenery ? 6 : 4.5), scenery ? tracking : 0);
            }
            case CRANE -> crane();
            case OVERHEAD -> {
                Vec above = forward.scale(-3).rotateY(15 * side).add(new Vec(0, water ? 2.2 : 8, 0));
                yield slide(above.subtract(start), 0);
            }
            case FLYOVER -> {
                double distance = Math.min(aerial ? 12 : scenery ? 7.5 : 4.5, Math.max(0, radius - (scenery ? 1.25 : 5.5)));
                yield slide(forward.scale(distance), scenery ? 1 : 0);
            }
            case FLY_THROUGH, TRAVERSE -> {
                Vec direction = type == Shot.Type.TRAVERSE ? lateral : forward;
                yield slide(direction.scale(aerial ? 14 : water ? 7 : 10), 1);
            }
            case DIAGONAL_GLIDE -> slide(forward.scale(.8).add(lateral.scale(.6)).scale(driveDistance()), 1);
            case RISING_PASS, DESCENDING_PASS -> {
                double lift = (water ? 1 : 4) * (type == Shot.Type.RISING_PASS ? 1 : -1);
                yield slide(forward.scale(driveDistance()).add(new Vec(0, lift, 0)), 1);
            }
            case PULL_AWAY -> slide(forward.scale(-driveDistance()), 1);
            case REVEAL -> slide(forward.scale(-4).add(new Vec(0, water ? 1 : scenery ? 3.5 : 2.5, 0)), 0);
            case STILL -> fixedFocus(start, start, start);
            default -> throw new IllegalArgumentException("Unsupported camera move " + type);
        };
    }

    private double driveDistance() { return aerial ? 12 : water ? 5 : 8; }

    /** A short pan still crosses the subject halfway through, at the same speed as a long one. */
    private Shot pan(double duration) {
        Vec offset = lateral.scale(1.2 * amount * duration / FULL_LENGTH);
        Vec camera = subject.add(start);
        return new Shot(type, camera, camera, camera, subject.subtract(offset), subject.add(offset), duration);
    }

    private Shot arc(double sweep) {
        // Fit the intersection of the end tangents inside the allowed radius. Clipping
        // just the control point would pull the camera towards the subject mid-orbit.
        double half = Math.toRadians(sweep / 2);
        double distance = Math.min(radius, maxRadius * Math.cos(half));
        Vec first = start.add(forward.scale(radius - distance));
        Vec control = first.add(lateral.scale(distance * Math.tan(half)));
        return fixedFocus(first, control, first.rotateY(side * sweep));
    }

    private Shot dolly() {
        double minimum = scenery ? 1.5 : 5.5;
        double travel = (scenery ? 4 : 3.5) * side;
        if (radius + travel < minimum || radius + travel > maxRadius) travel = -travel;
        double end = Math.clamp(radius + travel, minimum, maxRadius);
        return slide(forward.scale(radius - end), 0);
    }

    private Shot crane() {
        double distance = (water ? 1.2 : scenery ? 3.5 : 2) * amount;
        double lift = start.y() > distance + .5 ? -distance : distance;
        Vec end = limit(start.add(lateral.scale(.8 * amount)).add(new Vec(0, lift, 0)));
        Vec control = start.lerp(end, .5).add(new Vec(0, lift * .2, 0));
        return fixedFocus(start, limit(control), end);
    }

    private Shot fixedFocus(Vec first, Vec control, Vec end) {
        return new Shot(type, subject.add(first), subject.add(control), subject.add(end), subject, subject, FULL_LENGTH);
    }

    /** Tracking 0 locks onto the subject. Tracking 1 keeps the camera facing the same direction. */
    private Shot slide(Vec movement, double tracking) {
        Vec delta = limit(start.add(movement)).subtract(start).scale(amount);
        Vec camera = subject.add(start);
        // Keep the aim above the ground throughout a descending pass.
        Vec focus = type == Shot.Type.DESCENDING_PASS ? subject.add(new Vec(0, -delta.y(), 0)) : subject;
        return new Shot(type, camera, camera.add(delta.scale(.5)), camera.add(delta),
            focus, focus.add(delta.scale(tracking)), FULL_LENGTH);
    }

    private Vec limit(Vec offset) {
        double radius = Math.hypot(offset.x(), offset.z());
        double scale = radius > maxRadius ? maxRadius / radius : 1;
        double height = Math.clamp(offset.y(), scenery ? -4 : -.65, aerial ? 22 : scenery ? 12 : 5.5);
        return new Vec(offset.x() * scale, height, offset.z() * scale);
    }
}
