package dev.ohneb.afkcinematics.core.director;

import dev.ohneb.afkcinematics.core.CameraPath;
import dev.ohneb.afkcinematics.core.Geometry;
import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Projection;
import dev.ohneb.afkcinematics.core.Scene;
import dev.ohneb.afkcinematics.core.Shot;
import dev.ohneb.afkcinematics.core.Vec;
import dev.ohneb.afkcinematics.core.config.CinematicConfig;
import dev.ohneb.afkcinematics.core.travel.MovingGeometry;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/** Compare three compositions on both sides of the player's cast. */
final class FishingSearch {
    // Measured from the outward line of the cast, around the subject nearest the lens.
    private record View(double angle, double radius, double lift) { }
    private static final List<View> BANK = List.of(
        new View(86, 6.5, .15), new View(106, 8, 1.3), new View(68, 9.5, 3.2));
    private static final List<View> SHOULDER = List.of(
        new View(137, 4.2, .4), new View(116, 5, 1.55), new View(149, 5.8, 2.2));
    private static final List<View> WATERLINE = List.of(
        new View(48, 2.8, .45), new View(63, 3.6, .75), new View(34, 4.5, 1.15));
    private static final int VIEWS = BANK.size() * 2;
    // Leave space for the moving sightline margin at both ends of a 32-block trace.
    private static final double MAX_SIGHTLINE = 32 - 2 * .1;

    private final Vec subject, bobber;
    private final CinematicConfig config;
    private final List<Shot.Type> types;
    private final ShotHistory history;
    private final int firstSide, firstView, direction;
    private final double angleOffset, duration;
    private Projection lens;
    private double distanceScale;
    private ShotPlanner.Plan best;
    private double bestScore = Double.NEGATIVE_INFINITY;
    private int attempt;

    FishingSearch(Vec subject, Vec bobber, CinematicConfig config, ShotHistory history, Random random) {
        this.subject = subject;
        this.bobber = bobber;
        this.config = config;
        this.history = history;
        firstSide = random.nextBoolean() ? 1 : -1;
        firstView = random.nextInt(BANK.size());
        angleOffset = random.nextDouble(-5, 5);
        duration = random.nextDouble(config.pace.minimumSeconds, config.pace.maximumSeconds);
        direction = random.nextBoolean() ? 1 : -1;
        types = new ArrayList<>(config.shots);
        types.removeIf(type -> !type.fishingOnly());
        if (types.isEmpty()) types.add(Shot.Type.STILL);
        Collections.shuffle(types, random);
        history.prioritize(types);
    }

    boolean exhausted() { return bobber == null || attempt >= types.size() * VIEWS; }

    ShotPlanner.Plan next(Geometry geometry) {
        if (exhausted()) return null;
        if (attempt == 0) {
            double fov = config.fieldOfView(geometry.baseFov());
            lens = geometry instanceof MovingGeometry rig ? rig.projection()
                : Projection.perspective(fov, 16.0 / 9, config.letterbox);
            distanceScale = Math.max(.5, Projection.distanceScale(fov));
        }
        int index = attempt++;
        Shot.Type type = types.get(index / VIEWS);
        int view = index % VIEWS;
        ShotPlanner.Plan candidate = candidate(type, view, geometry);
        if (candidate != null) {
            Pose middle = candidate.shot().sample(duration * .5);
            double score = geometry.viewQuality(middle) - history.viewPenalty(middle, false);
            if (score > bestScore) { best = candidate; bestScore = score; }
        }
        return view == VIEWS - 1 ? best : null;
    }

    /** A resize or large change of cast can invalidate a shot after the last tick.
     * Try both sides of one composition without ranking a full search on the render path. */
    ShotPlanner.Plan recover(Shot.Type type, Geometry geometry, Projection liveLens) {
        lens = liveLens;
        distanceScale = Math.max(.5, Projection.distanceScale(config.fieldOfView(geometry.baseFov())));
        for (int side = 0; side < 2; side++) {
            var plan = candidate(type, side, geometry);
            if (plan != null) return plan;
        }
        return null;
    }

    private ShotPlanner.Plan candidate(Shot.Type type, int index, Geometry geometry) {
        Vec line = bobber.subtract(subject);
        double length = Math.hypot(line.x(), line.z());
        if (length < .5 || length > 24) return null;
        Vec forward = new Vec(line.x() / length, 0, line.z() / length);
        int side = index % 2 == 0 ? firstSide : -firstSide;
        List<View> views = switch (type) {
            case FLOAT -> WATERLINE;
            case CAST_LINE -> SHOULDER;
            default -> BANK;
        };
        View view = views.get((firstView + index / 2) % views.size());
        Vec aim = subject.lerp(bobber, weight(type));
        Vec pivot = switch (type) {
            case FLOAT -> bobber;
            case CAST_LINE -> subject;
            default -> aim;
        };
        Vec center = pivot.add(new Vec(0, view.lift(), 0));
        Vec focus = aim.add(new Vec(0, .12, 0));
        // Compare the visible width at the bank with the line plus room on either side.
        // If backing up would leave the loaded view, look further along the cast.
        double width = type == Shot.Type.CAST_LINE || type == Shot.Type.FLOAT ? lens.horizontal()
            : 2 * view.radius() * lens.horizontal() / (length + 2);
        double axis = view.angle() > 90 ? 180 : 0;
        double scale = Math.min(1, width);
        double offset = (view.angle() + angleOffset - axis) * scale;
        if (type == Shot.Type.CAST_LINE) {
            // As the float comes closer, move out past the shoulder and shorten the
            // sweep so the player's model does not cover the line at either end.
            offset = Math.min(offset, -Math.toDegrees(Math.atan2(1.7, length)));
            // The higher shoulder can see over the head. Tilt down towards the water
            // on a narrow lens to keep the near end of the cast in frame.
            double drop = Math.clamp(focus.y() - bobber.y(), 0, view.lift() * (1 - scale) * .75);
            focus = focus.add(new Vec(0, -drop, 0));
            scale = Math.min(scale, length / 2);
        }
        Shot shot = null;
        for (int i = 0; i < 3 && shot == null; i++) {
            Vec radial = forward.rotateY(side * (axis + offset));
            shot = frame(type, center, focus, radial, side, scale, view.radius() * distanceScale);
            scale *= .35;
            offset *= .35;
        }
        if (shot == null) return null;
        Scene scene = new Scene(bobber, shot.start(), Scene.Kind.FISHING, 0);
        Geometry environment = geometry.forScene(scene);
        return environment.valid(shot, shot.start(), bobber, subject) ? new ShotPlanner.Plan(shot, scene) : null;
    }

    private Shot frame(Shot.Type type, Vec center, Vec focus, Vec radial, int side, double turn, double radius) {
        // Fit in camera space first. Only the chosen curve incurs a terrain query.
        while (radius <= MAX_SIGHTLINE) {
            CameraPath path = move(type, center, radial.scale(radius), side, turn);
            double distance = Math.max(path.reachFrom(subject), path.reachFrom(bobber));
            double room = MAX_SIGHTLINE - distance;
            if (room < 0) return null;
            if (fits(path, focus)) return new Shot(type, path, focus, focus, duration);
            radius += Math.min(radius * .12, Math.max(.1, room));
        }
        return null;
    }

    // Reserve room for small movements of the live hook between planning and rendering.
    private boolean fits(CameraPath path, Vec focus) {
        for (int i = 0; i <= 4; i++) {
            Pose eye = Pose.lookingAt(path.at(i / 4.0), focus);
            if (!lens.fits(eye, subject, .6, 1.3, .88) || !lens.fits(eye, bobber, .45, .35, .88)
                || anglerHidesFloat(eye.position(), subject, bobber)) return false;
        }
        return true;
    }

    static boolean fits(Shot shot, Vec subject, Vec bobber, Projection lens) {
        for (int i = 0; i <= 4; i++) {
            if (!fits(shot.sample(shot.duration() * i / 4), subject, bobber, lens)) return false;
        }
        return true;
    }

    // Spend the planning margin on ordinary hook drift before requesting a cut.
    static boolean fits(Pose pose, Vec subject, Vec bobber, Projection lens) {
        return lens.fits(pose, subject, .36, 1.26, .98) && lens.fits(pose, bobber, .16, .16, .98)
            && !anglerHidesFloat(pose.position(), subject, bobber);
    }

    // Terrain queries exclude the player. Check the closest horizontal approach
    // of the float's sightline to the standing player's silhouette separately.
    private static boolean anglerHidesFloat(Vec eye, Vec subject, Vec bobber) {
        Vec line = eye.subtract(bobber), cast = subject.subtract(bobber);
        double squared = line.x() * line.x() + line.z() * line.z();
        double along = line.x() * cast.x() + line.z() * cast.z();
        if (along <= 0 || along >= squared) return false;
        double t = along / squared;
        Vec offset = line.scale(t).subtract(cast);
        return Math.hypot(offset.x(), offset.z()) < .42 && offset.y() < .7 && offset.y() > -1.2;
    }

    private CameraPath move(Shot.Type type, Vec center, Vec arm, int side, double turn) {
        if (type == Shot.Type.STILL || config.motion == CinematicConfig.Motion.STILL) {
            Vec point = center.add(arm);
            return CameraPath.line(point, point);
        }
        // Each pace gets a complete arc. Limit the distance as well as the turn on wide views.
        double degrees = Math.min(7 + .55 * duration, Math.toDegrees((.9 + .12 * duration) / arm.length()));
        double half = direction * turn * degrees * (config.motion == CinematicConfig.Motion.REDUCED ? .15 : .5);
        Vec a = arm.rotateY(-side * half), b = arm.rotateY(side * half);
        // Keep the float level, rise past the shoulder or ease in from the bank.
        Vec drift = switch (type) {
            case FLOAT -> arm.scale(.15);
            case CAST_LINE -> new Vec(0, 1.15, 0);
            default -> arm.scale(-.3);
        };
        Vec shift = drift.scale(Math.sin(Math.toRadians(half)));
        Vec start = center.add(a).subtract(shift), end = center.add(b).add(shift);
        // Cubic circle approximation with matching tangents at each end.
        double tangent = 4.0 / 3 * Math.tan(Math.toRadians(half) / 2);
        return new CameraPath(start, start.add(a.rotateY(side * 90).scale(tangent)),
            end.subtract(b.rotateY(side * 90).scale(tangent)), end);
    }

    // Favor the near end of the cast to compensate for perspective. Live hook updates
    // use the same coefficient so a stationary line keeps the exact planned framing.
    static double weight(Shot.Type type) {
        return switch (type) {
            case FLOAT -> .72;
            case CAST_LINE -> .26;
            default -> .45;
        };
    }
}
