package dev.ohneb.afkcinematics.core.director;

import dev.ohneb.afkcinematics.core.CameraPath;
import dev.ohneb.afkcinematics.core.Scene;
import dev.ohneb.afkcinematics.core.Shot;
import dev.ohneb.afkcinematics.core.Vec;
import dev.ohneb.afkcinematics.core.config.CinematicConfig;

import java.util.Random;

/** Build a path in coordinates relative to the subject. Only the finished shot uses world coordinates. */
final class CameraMove {
    private static final double FULL_LENGTH = CinematicConfig.Pace.LONG.maximumSeconds;

    private final Shot.Type type;
    private final Vec subject, start, forward, lateral;
    private final boolean scenery, aerial, water;
    private final double amount, side, radius, minRadius, maxRadius;

    static Shot compose(Scene scene, Shot.Type type, Vec offset, Vec facing, double closeDistance,
                        CinematicConfig config, Random random) {
        double radius = Math.hypot(offset.x(), offset.z());
        if (radius < (scene.scenery() ? .3 : 1.25)) return null;
        double amount = config.motion == CinematicConfig.Motion.REDUCED ? .3 : 1;
        double side = random.nextBoolean() ? 1 : -1;
        // A long push from a profile can wrap behind the head. Prefer the tangent
        // that brings the eyes into view, keeping both directions for head-on shots.
        if (type == Shot.Type.PORTRAIT && Math.abs(offset.dot(facing)) < radius * .75)
            side = Math.copySign(1, offset.rotateY(90).dot(facing));
        var move = new CameraMove(scene, type, offset, closeDistance, amount, side);
        double sweep = type == Shot.Type.ARC ? 58 + random.nextDouble() * 18 : 0;
        double duration = random.nextDouble(config.pace.minimumSeconds, config.pace.maximumSeconds);
        Shot take = move.path(sweep, duration);
        if (type != Shot.Type.STILL && type != Shot.Type.PAN && take.start().distance(take.end()) < .01) return null;
        return take;
    }

    private CameraMove(Scene scene, Shot.Type type, Vec offset, double closeDistance, double amount, double side) {
        this.type = type;
        this.subject = scene.focus();
        this.scenery = scene.scenery();
        this.aerial = scene.kind() == Scene.Kind.AERIAL;
        this.water = scene.kind() == Scene.Kind.WATER;
        this.amount = amount;
        this.side = side;
        minRadius = scenery ? 1.5 : closeDistance;
        maxRadius = aerial ? 24 : scenery ? 12 : 14;
        start = opening(limit(offset));
        radius = Math.hypot(start.x(), start.z());
        forward = new Vec(-start.x() / radius, 0, -start.z() / radius);
        lateral = new Vec(forward.z(), 0, -forward.x()).scale(side);
    }

    private Vec opening(Vec offset) {
        return switch (type) {
            case PULL_AWAY -> new Vec(offset.x() * .52, offset.y(), offset.z() * .52);
            case LOW_PASS -> new Vec(offset.x(), scenery ? .25 : -.6, offset.z());
            case SWOOP -> {
                double height = Math.min(5, .4 * Math.hypot(offset.x(), offset.z()));
                yield new Vec(offset.x(), Math.max(height, offset.y()), offset.z());
            }
            case DESCENDING_PASS, FLYOVER -> water ? offset
                : new Vec(offset.x(), Math.max(offset.y(), scenery ? 6 : 4), offset.z());
            case REVEAL -> {
                double scale = Math.min(1, (scenery ? 6 : minRadius) / Math.hypot(offset.x(), offset.z()));
                yield new Vec(offset.x() * scale, scenery ? Math.min(offset.y(), .7) : -.35, offset.z() * scale);
            }
            default -> offset;
        };
    }

    private Shot path(double sweep, double duration) {
        return switch (type) {
            case ARC -> arc(sweep).cutAfter(duration);
            case DOLLY -> dolly().cutAfter(duration);
            case CRANE -> crane().cutAfter(duration);
            case PAN -> pan(duration);
            case PORTRAIT -> portrait(duration);
            case STILL -> fixedFocus(start, start, start, start).cutAfter(duration);
            case LOW_PASS, DRIFT -> trackingPass(duration);
            case REVEAL -> reveal(duration);
            case OVERHEAD -> overhead(duration);
            case SWOOP -> swoop(duration);
            case FLYOVER -> scenery ? drive(duration) : flyover(duration);
            case FLY_THROUGH, TRAVERSE, DIAGONAL_GLIDE, RISING_PASS, DESCENDING_PASS, PULL_AWAY -> drive(duration);
            default -> throw new IllegalArgumentException("Unsupported camera move " + type);
        };
    }

    /** Move along the ground without pitching the camera up and down as the foreground crosses. */
    private Shot trackingPass(double duration) {
        boolean low = type == Shot.Type.LOW_PASS;
        Vec across = lateral.scale(water ? 5 : scenery ? 10 : 7);
        double approach = Math.min(radius * .35, low ? 3 : 1.5);
        // Keep a close pass mostly lateral when the lens already needs the working distance.
        if (!scenery) approach = Math.min(approach, Math.max(.4, radius - minRadius));
        Vec push = forward.scale(approach);
        // A low pass approaches the subject diagonally. A drift bows inward and out again.
        Vec first = across.scale(.32).add(push.scale(low ? .6 : .8));
        Vec second = across.scale(.66).add(push);
        Vec end = low ? across.add(push) : across;
        return curve(first, second, end, scenery ? (low ? .6 : .35) : 0, duration);
    }

    private Shot portrait(double duration) {
        // Push toward the face and gently wrap to one side as the push settles.
        Vec push = forward.scale(minRadius);
        Vec slide = lateral.scale(minRadius);
        Vec first = push.scale(.1).add(slide.scale(.13));
        Vec second = push.scale(.21).add(slide.scale(.36)).add(new Vec(0, -.12, 0));
        Vec end = push.scale(.32).add(slide.scale(.54)).add(new Vec(0, -.2, 0));
        return curve(first, second, end, 0, duration);
    }

    private Shot reveal(double duration) {
        // Start near the horizon and clear the foreground before pulling back into the wide.
        Vec rise = new Vec(0, water ? 1 : 5, 0);
        Vec away = forward.scale(-5.5).add(lateral.scale(2.5));
        return curve(rise.scale(.5).add(away.scale(.12)), rise.scale(.9).add(away.scale(.52)),
            rise.add(away), 0, duration);
    }

    private Shot overhead(double duration) {
        // Leave some horizontal separation at the top so yaw never crosses the pole.
        Vec up = new Vec(0, (water ? 2.2 : 10) - start.y(), 0);
        Vec inward = forward.scale(radius - 2.5);
        Vec swing = lateral.scale(1.7);
        return curve(up.scale(.46).add(inward.scale(.22)), up.scale(.9).add(inward.scale(.56)).add(swing),
            up.add(inward).add(swing.scale(.7)), 0, duration);
    }

    private Shot flyover(double duration) {
        Vec push = forward.scale(Math.min(radius * .75, 7));
        Vec across = lateral.scale(7);
        Vec climb = new Vec(0, 1.5, 0);
        return curve(push.scale(.5).add(across.scale(.16)).add(climb.scale(.6)),
            push.scale(.85).add(across.scale(.56)).add(climb), push.add(across).add(climb), 0, duration);
    }

    /** Dip toward the terrain, round the low point and climb out on a diagonal.
     * The gaze leads the turn and lifts toward the horizon before the camera rises. */
    private Shot swoop(double duration) {
        double run = Math.min(20, .84 * radius);
        double dip = Math.min(4.5, Math.min(.55 * start.y(), .22 * radius));
        Vec ahead = forward.scale(run), across = lateral.scale(run);
        Vec first = ahead.scale(.37).add(across.scale(.03)).add(new Vec(0, -dip, 0));
        Vec second = ahead.scale(.8).add(across.scale(.21)).add(new Vec(0, -.88 * dip, 0));
        Vec end = ahead.scale(.92).add(across.scale(.46)).add(new Vec(0, .25 * dip, 0));
        Vec lead = ahead.scale(.84).add(across.scale(.73)).add(new Vec(0, 1.65 * dip + .32 * start.y(), 0));
        Vec aim = subject.add(lead.scale(amount * duration / FULL_LENGTH));
        return new Shot(type, path(first, second, end, duration), subject, aim, duration);
    }

    /** Fit the whole gesture to each pace. Short takes have smaller moves, never faster ones. */
    private CameraPath path(Vec first, Vec second, Vec end, double duration) {
        Vec eye = subject.add(start);
        return new CameraPath(eye, subject.add(limit(start.add(first))), subject.add(limit(start.add(second))),
            subject.add(limit(start.add(end)))).scaleAbout(eye, amount * duration / FULL_LENGTH);
    }

    private Shot curve(Vec first, Vec second, Vec end, double tracking, double duration) {
        CameraPath path = path(first, second, end, duration);
        Vec aim = subject.add(path.end().subtract(path.start()).scale(tracking));
        return new Shot(type, path, subject, aim, duration);
    }

    /** Match camera and aim displacement exactly for a straight drive with a stable horizon. */
    private Shot drive(double duration) {
        double distance = aerial ? 20 : water ? 7 : 14;
        Vec movement = switch (type) {
            case FLYOVER -> forward.scale(Math.min(distance, Math.max(0, radius - 1.25)));
            case FLY_THROUGH -> forward.scale(distance);
            case TRAVERSE -> lateral.scale(distance);
            case DIAGONAL_GLIDE -> forward.scale(.8 * distance).add(lateral.scale(.6 * distance));
            case RISING_PASS, DESCENDING_PASS -> {
                double lift = (water ? 1 : 5) * (type == Shot.Type.RISING_PASS ? 1 : -1);
                yield forward.scale(distance).add(new Vec(0, lift, 0));
            }
            case PULL_AWAY -> forward.scale(-distance);
            default -> throw new IllegalArgumentException("Unsupported drive " + type);
        };
        Vec delta = limit(start.add(movement)).subtract(start).scale(amount);
        Vec eye = subject.add(start);
        // Keep the aim above the ground throughout a descending pass.
        Vec aim = type == Shot.Type.DESCENDING_PASS ? subject.add(new Vec(0, -delta.y(), 0)) : subject;
        var path = CameraPath.line(eye, eye.add(delta));
        return new Shot(type, path, aim, aim.add(delta), FULL_LENGTH).cutAfter(duration);
    }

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
        double travel = (scenery ? 7 : 5.5) * side;
        if (radius + travel < minRadius || radius + travel > maxRadius) travel = -travel;
        double end = Math.clamp(radius + travel, minRadius, maxRadius);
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

    private Vec limit(Vec offset) {
        double radius = Math.hypot(offset.x(), offset.z());
        double scale = radius > maxRadius ? maxRadius / radius : 1;
        double height = Math.clamp(offset.y(), scenery ? -4 : -.65, aerial ? 22 : scenery ? 12 : 5.5);
        return new Vec(offset.x() * scale, height, offset.z() * scale);
    }
}
