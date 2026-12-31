package dev.ohneb.afkcinematics.core.director;

import dev.ohneb.afkcinematics.core.Geometry;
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

/** Try each course-relative composition on both sides before moving in closer. */
final class TravelSearch {
    private static final double[] SCALES = {1, .75, .5};

    private record Tracking(double angle, double distance, double height, double lead) { }

    private final Vec subject;
    private final Scene.Kind kind;
    private final CinematicConfig config;
    private final Random random;
    private final List<Shot.Type> types;
    private final int firstSide;
    private final Vec previous;
    private double distanceScale, framingDistance;
    private int attempt;

    TravelSearch(Vec subject, Scene.Kind kind, CinematicConfig config, ShotHistory history, Random random) {
        this.subject = subject;
        this.kind = kind == Scene.Kind.FISHING ? Scene.Kind.FOLLOW : kind;
        this.config = config;
        this.random = random;
        firstSide = random.nextBoolean() ? 1 : -1;
        Shot.Type last = history.lastType();
        previous = last != null && last.travelOnly() ? history.lastView().position().subtract(subject) : null;
        types = new ArrayList<>(config.shots);
        types.removeIf(type -> !type.travelOnly() || !config.frontTravel && type == Shot.Type.LEAD);
        boolean following = types.stream().anyMatch(type -> !type.fixedTravel());
        types.removeIf(type -> type.fixedTravel() && (!kind.travel() || following && last != null && last.fixedTravel()));
        if (types.isEmpty()) types.add(Shot.Type.STILL);
        Collections.shuffle(types, random);
        history.prioritize(types);
    }

    boolean exhausted() { return attempt >= types.size() * 2 * SCALES.length; }

    ShotPlanner.Plan next(Geometry geometry) {
        if (exhausted()) return null;
        if (attempt == 0) {
            double fov = config.fieldOfView(geometry.baseFov());
            distanceScale = Math.max(.5, Projection.distanceScale(fov));
            framingDistance = geometry instanceof MovingGeometry moving
                ? moving.trackingDistance()
                : Projection.perspective(fov, 16.0 / 9, config.letterbox).trackingDistance(.6, 1.3) + 1.25;
        }
        int index = attempt++;
        Shot.Type type = types.get(index % types.size());
        int view = index / types.size();
        double scale = SCALES[view / 2];
        return type.fixedTravel() ? planted(geometry, type, view, scale) : tracking(geometry, type, view, scale);
    }

    private ShotPlanner.Plan planted(Geometry geometry, Shot.Type type, int view, double scale) {
        if (!(geometry instanceof MovingGeometry moving)) return null;
        boolean high = type == Shot.Type.OVERLOOK;
        double width = (high ? 17 : 12) * (.65 + .35 * scale);
        if (view < 2) width = Math.max(width, moving.plantedDistance());
        Vec start = viewpoint(new Vec(width, high ? 8 : 2.5, config.frontTravel ? 5 * scale : -2), view);
        if (!moving.fixedWindow(start)) return null;
        double seconds = Math.min(8, config.pace.minimumSeconds);
        Shot shot = new Shot(type, start, start, start, subject, subject, seconds);
        Scene scene = new Scene(subject, start, kind, 0);
        return geometry.valid(shot, start) ? new ShotPlanner.Plan(shot, scene) : null;
    }

    private ShotPlanner.Plan tracking(Geometry geometry, Shot.Type type, int view, double scale) {
        boolean flying = kind == Scene.Kind.FLIGHT;
        boolean close = kind == Scene.Kind.FOLLOW || kind == Scene.Kind.SWIM;
        Tracking tracking = composition(type, flying);
        Vec start, focus;
        if (kind == Scene.Kind.MINECART && type == Shot.Type.TRAIL && view / 2 == SCALES.length - 1) {
            // Keep the eye on the rail and aim at the rider, not through the next tunnel wall.
            start = subject.add(new Vec(0, 0, -tracking.distance * scale));
            focus = subject;
        } else {
            double distance = tracking.distance * (close ? .65 : 1);
            double minimum = flying ? 7.5 : close ? 3.5 : 5;
            if (view < 2) minimum = Math.max(minimum, framingDistance);
            scale *= Math.max(minimum / distance, distanceScale);
            double height = tracking.height * (kind == Scene.Kind.SWIM ? .2 : close ? .65 : 1);
            start = viewpoint(new Vec(0, height, -distance).rotateY(tracking.angle).scale(scale), view);
            focus = subject.add(new Vec(0, .2, tracking.lead * scale * (close ? .5 : 1)));
        }
        double duration = config.pace.minimumSeconds + random.nextDouble() * (config.pace.maximumSeconds - config.pace.minimumSeconds);
        Shot shot = new Shot(type, start, start, start, focus, focus, duration);
        Scene scene = new Scene(subject, start, kind, 0);
        return geometry.forScene(scene).valid(shot, start, subject) ? new ShotPlanner.Plan(shot, scene) : null;
    }

    private Tracking composition(Shot.Type type, boolean flying) {
        double distance = flying ? 15 : 10, height = flying ? 3 : 1.5;
        return switch (type) {
            case TRAIL -> new Tracking(20, distance, kind == Scene.Kind.FOLLOW ? 3.5 : height, 2.5);
            case HIGH_TRAIL -> new Tracking(15, 20, flying ? 11 : 8, 4);
            // Look slightly down across the wings. Leave room for a fast launch on narrow lenses.
            case LOW_ESCORT -> flying
                ? new Tracking(60, Math.clamp(framingDistance * 1.35, 8.5, 12), .6, 2.5)
                : new Tracking(65, 8, .5, 2.5);
            case BROADSIDE -> new Tracking(90, flying ? 20 : 14, flying ? 2 : 1, 3.5);
            case ESCORT -> new Tracking(75, distance, height, 3.5);
            case LEAD -> new Tracking(155, distance, height, 1.5);
            case WIDE_TRACK -> new Tracking(55, flying ? 23 : 19, flying ? 11 : 7, 4);
            case STILL -> new Tracking(55, distance, height, 2.5);
            default -> throw new IllegalArgumentException("Unsupported tracking view " + type);
        };
    }

    private Vec viewpoint(Vec offset, int view) {
        int side = firstSide;
        if (previous != null && Math.abs(previous.x()) > .01) {
            // Preserve screen direction unless it would cut to nearly the same image.
            side = previous.x() > 0 ? 1 : -1;
            var sameSide = new Vec(Math.abs(previous.x()), previous.y(), previous.z());
            double difference = sameSide.distance(offset);
            if (difference < .4 * Math.min(sameSide.length(), offset.length())) side = -side;
        }
        if (view % 2 == 1) side = -side;
        return subject.add(new Vec(side * offset.x(), offset.y(), offset.z()));
    }
}
