package dev.ohneb.afkcinematics.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/** Course-relative compositions let the journey provide the camera motion. */
final class TravelSearch {
    private final Vec subject;
    private final Scene.Kind kind;
    private final CinematicConfig config;
    private final Random random;
    private final List<Shot.Type> types;
    private final int firstSide;
    private double distanceScale, framingDistance;
    private int attempt;

    TravelSearch(Vec subject, Scene.Kind kind, CinematicConfig config, ShotHistory history, Random random) {
        this.subject = subject;
        this.kind = kind == Scene.Kind.FISHING ? Scene.Kind.FOLLOW : kind;
        this.config = config;
        this.random = random;
        firstSide = random.nextBoolean() ? 1 : -1;
        types = new ArrayList<>(config.shots);
        types.removeIf(type -> !type.travelOnly() || !config.frontTravel && type == Shot.Type.LEAD);
        boolean following = types.stream().anyMatch(type -> !type.fixedTravel());
        types.removeIf(type -> type.fixedTravel() && (!kind.travel()
            || following && history.lastType() != null && history.lastType().fixedTravel()));
        if (types.isEmpty()) types.add(Shot.Type.STILL);
        Collections.shuffle(types, random);
        history.prioritize(types);
    }

    boolean exhausted() { return attempt >= types.size() * 6; }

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
        boolean flying = kind == Scene.Kind.FLIGHT;
        boolean close = kind == Scene.Kind.FOLLOW || kind == Scene.Kind.SWIM;
        double side = (view % 2 == 0 ? 1 : -1) * firstSide;
        double scale = switch (view / 2) { case 0 -> 1; case 1 -> 0.75; default -> 0.5; };
        if (type.fixedTravel()) {
            if (!(geometry instanceof MovingGeometry moving)) return null;
            double width = (type == Shot.Type.OVERLOOK ? 17 : 12) * (.65 + .35 * scale);
            Vec start = subject.add(new Vec(side * width, type == Shot.Type.OVERLOOK ? 8 : 2.5,
                config.frontTravel ? 5 * scale : -2));
            if (!moving.fixedWindow(start)) return null;
            double seconds = Math.min(8, config.pace.minimumSeconds);
            Shot shot = new Shot(type, start, start, start, subject, subject, seconds);
            Scene scene = new Scene(subject, start, kind, 0);
            return geometry.valid(shot, start) ? new ShotPlanner.Plan(shot, scene) : null;
        }
        boolean centeredCart = kind == Scene.Kind.MINECART && type == Shot.Type.TRAIL && view >= 4;
        double distance = switch (type) {
            case LOW_ESCORT -> flying ? 12 : 8;
            case HIGH_TRAIL -> 20;
            case BROADSIDE -> flying ? 20 : 14;
            case WIDE_TRACK -> flying ? 23 : 19;
            default -> flying ? 15 : 10;
        } * (close ? .65 : 1);
        // Keep a useful working distance for each style, then try shorter obstacle fallbacks.
        if (!centeredCart) {
            double minimum = flying ? 7.5 : close ? 3.5 : 5;
            if (view < 2) minimum = Math.max(minimum, framingDistance);
            scale *= Math.max(minimum / distance, distanceScale);
        }
        distance *= scale;
        double height = switch (type) {
            case TRAIL -> kind == Scene.Kind.FOLLOW ? 3.5 : flying ? 3 : 1.5;
            case LOW_ESCORT -> flying ? -.4 : .5;
            case HIGH_TRAIL -> flying ? 11 : 8;
            case BROADSIDE -> flying ? 2 : 1;
            case WIDE_TRACK -> flying ? 11 : 7;
            default -> flying ? 3 : 1.5;
        } * scale * (kind == Scene.Kind.SWIM ? .2 : close ? .65 : 1);
        double angle = switch (type) {
            case TRAIL -> 20 * side;
            case HIGH_TRAIL -> 15 * side;
            case LOW_ESCORT -> 65 * side;
            case BROADSIDE -> 90 * side;
            case ESCORT -> 75 * side;
            case LEAD -> 155 * side;
            default -> 55 * side;
        };
        if (centeredCart) {
            // Keep the closest fallback inside a straight rail tunnel.
            angle = 0;
            height = 0;
        }
        double radians = Math.toRadians(angle);
        Vec start = subject.add(new Vec(Math.sin(radians) * distance, height, -Math.cos(radians) * distance));
        double lead = switch (type) {
            case HIGH_TRAIL, WIDE_TRACK -> 4;
            case ESCORT, BROADSIDE -> 3.5;
            case LEAD -> 1.5;
            default -> 2.5;
        };
        // The close tunnel view follows the rider, not a look-ahead point beyond the next corner.
        Vec focus = centeredCart ? subject : subject.add(new Vec(0, .2, lead * scale * (close ? .5 : 1)));
        double duration = config.pace.minimumSeconds + random.nextDouble() * (config.pace.maximumSeconds - config.pace.minimumSeconds);
        Shot shot = new Shot(type, start, start, start, focus, focus, duration);
        Scene scene = new Scene(subject, start, kind, 0);
        Geometry environment = geometry.forScene(scene);
        return environment.valid(shot, start, subject)
            ? new ShotPlanner.Plan(shot, scene) : null;
    }
}
