package dev.ohneb.afkcinematics.core;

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
    private static final double CLOSE_DISTANCE = 5.5;

    private final Scene scene;
    private final CinematicConfig.Motion motion;
    private final CinematicConfig.Pace pace;
    private final List<Shot.Type> types;
    private final List<Vec> offsets = new ArrayList<>();
    private final Random random;
    private final double distanceScale;
    private int attempt;

    public ShotSearch(Scene scene, double bearing, CinematicConfig config, Shot.Type last, Random random) {
        this(scene, bearing, config, last, random, 70);
    }

    ShotSearch(Scene scene, double bearing, CinematicConfig config, Shot.Type last, Random random, double baseFov) {
        this.scene = scene;
        distanceScale = scene.scenery() ? 1 : Projection.distanceScale(config.fieldOfView(baseFov));
        this.motion = config.motion;
        this.pace = config.pace;
        this.random = random;
        if (scene.scenery()) {
            Vec offset = scene.vantage().subtract(scene.focus());
            for (double angle : SCENERY_ANGLES) offsets.add(offset.rotateY(angle));
        } else {
            var angles = new ArrayList<>(PLAYER_ANGLES);
            var distances = new ArrayList<>(PLAYER_DISTANCES);
            Collections.shuffle(angles, random);
            Collections.shuffle(distances, random);
            distances.add(CLOSE_DISTANCE);
            for (double radius : distances) {
                for (double angle : angles) offsets.add(new Vec(0, .55, -radius).rotateY(bearing + angle));
            }
        }
        types = stylesFor(scene, config);
        Collections.shuffle(types, random);
        if (types.size() > 1 && types.remove(last)) types.add(last);
    }

    static List<Shot.Type> stylesFor(Scene scene, CinematicConfig config) {
        var styles = new ArrayList<>(config.shots);
        if (config.motion == CinematicConfig.Motion.STILL || styles.isEmpty()) {
            styles.clear();
            styles.add(Shot.Type.STILL);
        }
        styles.removeIf(type -> type.travelOnly() || type.fishingOnly() || !scene.scenery() && type.sceneryOnly());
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
        if (scene.scenery()) return;
        // Compare whole compositions. Keep the last ring in reserve for cramped rooms.
        var wide = offsets.subList(0, offsets.size() - PLAYER_ANGLES.size());
        // Open on a readable full-body view, then vary both angle and distance.
        if (history.empty()) wide.sort(Comparator.comparingLong(offset -> Math.round(offset.length())));
        // Group the 0–10 similarity penalty into five ranks so close alternatives stay shuffled.
        else wide.sort(Comparator.comparingLong(offset -> {
            Vec eye = scene.focus().add(offset.scale(distanceScale));
            return Math.round(history.viewPenalty(Pose.lookingAt(eye, scene.focus()), false) / 2.5);
        }));
    }

    static int playerAttempts(CinematicConfig config) {
        int styles = config.motion == CinematicConfig.Motion.STILL || config.shots.isEmpty() ? 1
            : (int)config.shots.stream().filter(type -> !type.sceneryOnly() && !type.travelOnly() && !type.fishingOnly()).count();
        return PLAYER_ANGLES.size() * (PLAYER_DISTANCES.size() + 1) * styles;
    }

    /** Each call validates at most one candidate, keeping terrain work spread over client ticks. */
    public Shot next(Geometry geometry) {
        if (exhausted()) return null;
        int index = attempt++;
        Shot.Type type = types.get(index % types.size());
        Vec offset = offsets.get(index / types.size());
        Shot candidate = CameraMove.compose(scene, type, offset, motion, pace, random);
        if (candidate == null) return null;
        candidate = candidate.scaleAbout(scene.focus(), distanceScale);
        boolean clear = scene.scenery()
            ? geometry.valid(candidate, candidate.start())
            : geometry.valid(candidate, candidate.start(), scene.focus());
        return clear ? candidate : null;
    }
}
