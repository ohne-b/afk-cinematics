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
        double sweep = type == Shot.Type.ARC ? 58 + random.nextDouble() * 18 : 0;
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
            case STILL -> fixedFocus(start, start, start, start);
            default -> throw new IllegalArgumentException("Unsupported camera move " + type);
        };
    }

    private double driveDistance() { return aerial ? 12 : water ? 5 : 8; }

    /** Scale the pan to the working distance so distant panoramas still turn visibly. */
    private Shot pan(double duration) {
        double span = radius * (scenery ? .42 : .29);
        Vec offset = lateral.scale(span * amount * duration / FULL_LENGTH);
        Vec camera = subject.add(start);
        return new Shot(type, CameraPath.line(camera, camera), subject.subtract(offset), subject.add(offset), duration);
    }

    private Shot arc(double sweep) {
        // Match both circle tangents. Fit the entire control hull, rather than clipping
        // individual tangents and introducing a dolly halfway around the subject.
        double angle = Math.min(sweep, Math.toDegrees(18 / radius)) * amount;
        double tangent = 4.0 / 3 * Math.tan(Math.toRadians(angle) / 4);
        double distance = Math.min(radius, maxRadius / Math.hypot(1, tangent));
        Vec first = start.add(forward.scale(radius - distance));
        Vec handle = lateral.scale(tangent * distance);
        return fixedFocus(first, first.add(handle), first.subtract(handle).rotateY(side * angle),
            first.rotateY(side * angle));
    }

    private Shot dolly() {
        double minimum = scenery ? 1.5 : 5.5;
        double travel = (scenery ? 7 : 5.5) * side;
        if (radius + travel < minimum || radius + travel > maxRadius) travel = -travel;
        double end = Math.clamp(radius + travel, minimum, maxRadius);
        Vec delta = forward.scale((radius - end) * amount);
        // Slow the dolly at the near end, where a block of movement fills more of the frame.
        double bias = end < radius ? .08 : -.08;
        return fixedFocus(start, start.add(delta.scale(1.0 / 3 + bias)),
            start.add(delta.scale(2.0 / 3 + bias)), start.add(delta));
    }

    private Shot crane() {
        double distance = (water ? 1.2 : scenery ? 5 : 3.6) * amount;
        double lift = start.y() > distance + .5 ? -distance : distance;
        // The boom rises first and swings out as it levels. Keep moving through the cut.
        Vec up = new Vec(0, lift, 0), swing = lateral.scale((water ? 1 : 3) * amount);
        Vec first = start.add(up.scale(.43)).add(swing.scale(.12));
        Vec second = start.add(up.scale(.85)).add(swing.scale(.5));
        return fixedFocus(start, limit(first), limit(second), limit(start.add(up).add(swing)));
    }

    private Shot fixedFocus(Vec from, Vec first, Vec second, Vec end) {
        var path = new CameraPath(subject.add(from), subject.add(first), subject.add(second), subject.add(end));
        return new Shot(type, path, subject, subject, FULL_LENGTH);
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
