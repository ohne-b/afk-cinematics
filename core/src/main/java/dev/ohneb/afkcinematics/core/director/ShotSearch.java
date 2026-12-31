package dev.ohneb.afkcinematics.core.director;

import dev.ohneb.afkcinematics.core.Geometry;
import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Projection;
import dev.ohneb.afkcinematics.core.Scene;
import dev.ohneb.afkcinematics.core.Shot;
import dev.ohneb.afkcinematics.core.Vec;
import dev.ohneb.afkcinematics.core.config.CinematicConfig;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Random;

/** Try each eligible move at a viewpoint before moving on to another angle. */
public final class ShotSearch {
    private static final double[] SCENERY_ANGLES = {0, 30, -30, 60, -60, 90, -90, 135, -135, 180};
    private static final List<Double> PLAYER_ANGLES = List.of(25.0, -25.0, 65.0, -65.0, 115.0, -115.0, 155.0, -155.0);
    private static final List<Double> PLAYER_DISTANCES = List.of(7.0, 10.0, 14.0);

    private final Scene scene;
    private final Vec facing;
    private final CinematicConfig config;
    private final List<Shot.Type> types;
    private final List<Vec> offsets = new ArrayList<>();
    private final Random random;
    private final double distanceScale, minimumDistance;
    private int attempt;

    public ShotSearch(Scene scene, double bearing, CinematicConfig config, Shot.Type last, Random random) {
        this(scene, bearing, config, last, random, 70);
    }

    ShotSearch(Scene scene, double bearing, CinematicConfig config, Shot.Type last, Random random, double baseFov) {
        this.scene = scene;
        facing = new Vec(0, 0, 1).rotateY(bearing);
        distanceScale = scene.scenery() ? 1 : Projection.distanceScale(config.fieldOfView(baseFov));
        this.config = config;
        minimumDistance = scene.scenery() ? 0 : PlayerFraming.minimumDistance(config, baseFov);
        this.random = random;
        if (scene.scenery()) {
            Vec offset = scene.vantage().subtract(scene.focus());
            for (double angle : SCENERY_ANGLES) offsets.add(offset.rotateY(angle));
        } else {
            var angles = new ArrayList<>(PLAYER_ANGLES);
            var distances = new ArrayList<>(PLAYER_DISTANCES);
            Collections.shuffle(angles, random);
            Collections.shuffle(distances, random);
            double closeDistance = Math.max(5.5, minimumDistance);
            distances.add(closeDistance);
            for (double radius : distances) {
                for (double angle : angles) offsets.add(new Vec(0, .55, -Math.max(closeDistance, radius)).rotateY(bearing + angle));
            }
        }
        types = stylesFor(scene, config);
        Collections.shuffle(types, random);
        if (types.size() > 1 && types.remove(last)) types.add(last);
    }

    static List<Shot.Type> stylesFor(Scene scene, CinematicConfig config) {
        var styles = new ArrayList<>(config.afkShots(scene.scenery()));
        if (scene.kind() == Scene.Kind.GROUND)
            styles.removeIf(type -> type == Shot.Type.FLYOVER || type == Shot.Type.OVERHEAD
                || type == Shot.Type.REVEAL || type == Shot.Type.CRANE
                || type == Shot.Type.RISING_PASS || type == Shot.Type.DESCENDING_PASS);
        if (scene.kind() == Scene.Kind.AERIAL)
            styles.removeIf(type -> type == Shot.Type.LOW_PASS || type == Shot.Type.REVEAL || type == Shot.Type.OVERHEAD);
        return styles;
    }

    public boolean exhausted() { return attempt >= offsets.size() * types.size(); }

    void prioritize(ShotHistory history) {
        history.prioritize(types);
        if (scene.scenery()) {
            // Retain a terrain-selected view unless it looks too much like a recent take.
            // A single usable landmark can still be filmed from more than one direction.
            if (penalty(offsets.getFirst(), history) >= 5) varyAngles(offsets, history);
            return;
        }
        // Keep the last ring in reserve for cramped rooms. Prefer a three-quarter view of
        // the face on entry, then vary both angle and distance.
        var wide = offsets.subList(0, offsets.size() - PLAYER_ANGLES.size());
        if (history.empty()) {
            wide.sort(Comparator.comparingLong((Vec offset) -> Math.round(offset.length()))
                .thenComparing(offset -> offset.dot(facing) < 0));
        } else varyAngles(wide, history);
    }

    private void varyAngles(List<Vec> views, ShotHistory history) {
        // Group the 0–10 similarity penalty so equally good alternatives remain shuffled.
        views.sort(Comparator.comparingLong(offset -> Math.round(penalty(offset, history) / 2.5)));
    }

    private double penalty(Vec offset, ShotHistory history) {
        Vec eye = scene.focus().add(offset.scale(distanceScale));
        return history.viewPenalty(Pose.lookingAt(eye, scene.focus()), scene.scenery());
    }

    static int playerAttempts(CinematicConfig config) {
        return PLAYER_ANGLES.size() * (PLAYER_DISTANCES.size() + 1) * config.afkShots(false).size();
    }

    /** Each call validates at most one candidate, keeping terrain work spread over client ticks. */
    public Shot next(Geometry geometry) {
        if (exhausted()) return null;
        int index = attempt++;
        Shot.Type type = types.get(index % types.size());
        Vec offset = offsets.get(index / types.size());
        double near = Math.max(5.5, minimumDistance);
        if (type == Shot.Type.PORTRAIT) {
            // Try the face first, while keeping rear angles available in tight spaces.
            double behind = offset.dot(facing);
            if (index / types.size() < PLAYER_ANGLES.size() && behind < 0)
                offset = offset.subtract(facing.scale(2 * behind));
            near = minimumDistance / distanceScale;
        }
        Shot candidate = CameraMove.compose(scene, type, offset, near, config, random);
        if (candidate == null) return null;
        candidate = candidate.scaleAbout(scene.focus(), distanceScale);
        boolean clear = scene.scenery()
            ? geometry.valid(candidate, candidate.start())
            : geometry.valid(candidate, candidate.start(), scene.focus());
        return clear ? candidate : null;
    }
}
