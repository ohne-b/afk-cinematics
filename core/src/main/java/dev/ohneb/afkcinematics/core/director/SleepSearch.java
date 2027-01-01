package dev.ohneb.afkcinematics.core.director;

import dev.ohneb.afkcinematics.core.CameraPath;
import dev.ohneb.afkcinematics.core.Geometry;
import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Scene;
import dev.ohneb.afkcinematics.core.Shot;
import dev.ohneb.afkcinematics.core.Vec;
import dev.ohneb.afkcinematics.core.config.CinematicConfig;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/** Bed-relative compositions, with a bounded search for the brief opening take. */
final class SleepSearch {
    private static final int VIEWS_PER_MOVE = 6;

    // Bed coordinates are across the mattress, above its center and towards the pillow.
    private record View(Vec eye, Vec dolly, Vec drift) { }
    private static final List<View> OPENINGS = List.of(
        new View(new Vec(2.65, .62, -.28), new Vec(.55, .18, .1), new Vec(.03, .13, .78)),
        new View(new Vec(2.25, .84, -1.48), new Vec(.41, .1, -.34), new Vec(.34, -.13, .66)),
        new View(new Vec(2.95, 1.75, .8), new Vec(-.45, -.26, -.2), new Vec(.07, -.21, -.81)));
    private static final View BEDSIDE = new View(new Vec(2.18, .52, -.3), new Vec(-.18, -.14, .14), new Vec(0, .05, .56));
    private static final View FOOT = new View(new Vec(.18, .82, -2.36), new Vec(-.14, .06, -.3), new Vec(-.36, -.1, .05));
    private static final View CORNER = new View(new Vec(1.21, .12, -1.71), new Vec(-.03, -.05, .05), new Vec(-.1, -.05, 0));

    private final Vec subject;
    private final double bearing;
    private final CinematicConfig config;
    private final ShotHistory history;
    private final List<Shot.Type> types = new ArrayList<>();
    private final int side;
    private final View opening;
    private final double duration;
    private ShotPlanner.Plan first;
    private int attempt;

    SleepSearch(Vec subject, double bearing, CinematicConfig config, ShotHistory history, Random random) {
        this.subject = subject;
        this.bearing = bearing;
        this.config = config;
        this.history = history;
        opening = OPENINGS.get(random.nextInt(OPENINGS.size()));
        side = random.nextBoolean() ? 1 : -1;
        if (config.motion != CinematicConfig.Motion.STILL) {
            for (Shot.Type type : List.of(Shot.Type.DOLLY, Shot.Type.DRIFT))
                if (config.shots.contains(type)) types.add(type);
            Collections.shuffle(types, random);
        }
        if (config.motion == CinematicConfig.Motion.STILL || config.shots.contains(Shot.Type.STILL))
            types.add(Shot.Type.STILL);
        history.prioritize(types);
        duration = history.empty() ? 8 : random.nextDouble(config.pace.minimumSeconds, config.pace.maximumSeconds);
    }

    boolean exhausted() { return attempt >= types.size() * VIEWS_PER_MOVE; }

    ShotPlanner.Plan next(Geometry geometry) {
        if (exhausted()) return null;
        int index = attempt++;
        int view = index % VIEWS_PER_MOVE;
        View placement = switch (view) {
            case 0, 1 -> opening;
            case 2, 3 -> BEDSIDE;
            case 4 -> FOOT;
            default -> CORNER;
        };
        Shot.Type type = types.get(index / VIEWS_PER_MOVE);
        ShotPlanner.Plan plan = candidate(geometry, placement, type, view % 2 == 0 ? side : -side);
        // Compare opposite backgrounds in the opening tick. Keep the low foot views in reserve.
        if (view >= 4) return plan;
        if (view % 2 == 0) {
            first = plan;
            return null;
        }
        if (first == null) return plan;
        return plan != null && score(geometry, plan) > score(geometry, first) ? plan : first;
    }

    private double score(Geometry geometry, ShotPlanner.Plan plan) {
        Pose view = plan.shot().sample(duration * .5);
        return geometry.viewQuality(view) - history.viewPenalty(view, false);
    }

    private ShotPlanner.Plan candidate(Geometry geometry, View view, Shot.Type type, int mirror) {
        // Scale the space around the body with the lens, leaving the body itself at full size.
        double fov = config.fieldOfView(geometry.baseFov());
        double scale = .5 + .5 * Math.tan(Math.toRadians(35)) / Math.tan(Math.toRadians(fov * .5));
        CameraPath path = move(view, type, mirror, scale);
        double length = history.empty() ? duration : CinematicConfig.Pace.LONG.maximumSeconds;
        Shot shot = new Shot(type, path, subject, subject, length).cutAfter(duration);
        // A portrait window can need more distance than the lens alone suggests.
        // Fit against the live screen before spending the single terrain check for this step.
        for (int fit = 0; fit < 6; fit++) {
            if (fit > 0) shot = shot.scaleAbout(subject, 1.2);
            Scene scene = new Scene(subject, shot.start(), Scene.Kind.SLEEP, 0);
            if (!framed(geometry, scene, shot)) continue;
            return clear(geometry, scene, shot, bearing) ? new ShotPlanner.Plan(shot, scene) : null;
        }
        return null;
    }

    private CameraPath move(View view, Shot.Type type, int mirror, double scale) {
        Vec start = world(view.eye(), mirror, scale);
        if (type == Shot.Type.STILL) return CameraPath.line(start, start);
        double amount = config.motion == CinematicConfig.Motion.REDUCED ? .3 : 1;
        // Longer waits have space for a wider move outside the tight room placements.
        if (!history.empty() && view == opening) amount *= 2;
        Vec drive = type == Shot.Type.DOLLY ? view.dolly() : view.drift();
        Vec end = world(view.eye().add(drive.scale(amount)), mirror, scale);
        // Round the slide and let the lift settle earlier than the turn. Mirror both tangents with the bed.
        Vec delta = end.subtract(start);
        Vec turn = new Vec(delta.z(), 0, -delta.x()).scale(mirror * .11);
        Vec lift = new Vec(0, delta.length() * .1, 0);
        return new CameraPath(start, start.lerp(end, .27).add(turn).add(lift),
            start.lerp(end, .72).add(turn).add(lift.scale(.35)), end);
    }

    private Vec world(Vec offset, int mirror, double scale) {
        return subject.add(new Vec(mirror * offset.x(), offset.y(), offset.z()).rotateY(bearing).scale(scale));
    }

    static Vec bodyOffset(double bearing) { return new Vec(0, 0, .65).rotateY(bearing); }

    static boolean valid(Geometry geometry, Scene scene, Shot shot, double bearing) {
        return framed(geometry, scene, shot) && clear(geometry, scene, shot, bearing);
    }

    private static boolean framed(Geometry geometry, Scene scene, Shot shot) {
        // A curved move can lose the body at its closest approach even when both ends fit.
        int samples = shot.type() == Shot.Type.STILL ? 0 : 4;
        for (int sample = 0; sample <= samples; sample++)
            if (!geometry.available(scene, shot.path().at(sample * .25))) return false;
        return true;
    }

    private static boolean clear(Geometry geometry, Scene scene, Shot shot, double bearing) {
        if (!shot.inRange(scene.focus())) return false;
        Vec offset = bodyOffset(bearing);
        return geometry.forScene(scene).valid(shot, shot.start(), scene.focus().add(offset), scene.focus().subtract(offset));
    }
}
