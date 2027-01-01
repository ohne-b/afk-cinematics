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

/** Order eligible moves and viewpoints for one subject or landmark. */
final class ShotSearch {
    private static final double[] SCENERY_ANGLES = {0, 30, -30, 60, -60, 90, -90, 135, -135, 180};
    private static final List<Double> PLAYER_ANGLES = List.of(25.0, -25.0, 65.0, -65.0, 115.0, -115.0, 155.0, -155.0);
    private static final List<Double> PLAYER_DISTANCES = List.of(7.0, 10.0, 14.0);
    private static final List<Double> PORTRAIT_ANGLES = List.of(15.0, -15.0, 32.0, -32.0, 49.0, -49.0, 66.0, -66.0);

    private final Scene scene;
    private final Vec facing;
    private final CinematicConfig config;
    private final List<Shot.Type> types;
    private final List<Vec> offsets = new ArrayList<>();
    private final List<Vec> portraits = new ArrayList<>();
    private final Random random;
    private final double distanceScale, minimumDistance;
    private int attempt;
    private boolean alternateOpening;
    private Shot previousMove;

    ShotSearch(Scene scene, double bearing, CinematicConfig config, Shot.Type last, Random random) {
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
        if (types.contains(Shot.Type.PORTRAIT)) {
            // Rank the real close positions. Reflecting distant views after ranking can
            // turn two apparently different angles into exactly the same portrait.
            Vec arm = new Vec(0, .26, 1.18 * minimumDistance / distanceScale);
            var angles = new ArrayList<>(PORTRAIT_ANGLES);
            Collections.shuffle(angles, random);
            for (double angle : angles) portraits.add(arm.rotateY(bearing + angle));
            // If a wall rules out the face, try a side profile before the back of the head.
            angles.sort(Comparator.comparingDouble(angle -> -Math.abs(angle)));
            for (double angle : angles) portraits.add(arm.rotateY(bearing + angle + 180));
        }
    }

    static List<Shot.Type> stylesFor(Scene scene, CinematicConfig config) {
        var styles = new ArrayList<>(config.afkShots(scene.scenery()));
        if (scene.kind() != Scene.Kind.LANDSCAPE && scene.kind() != Scene.Kind.AERIAL)
            styles.remove(Shot.Type.SWOOP);
        if (scene.kind() == Scene.Kind.GROUND)
            styles.removeIf(type -> type == Shot.Type.FLYOVER || type == Shot.Type.OVERHEAD
                || type == Shot.Type.REVEAL || type == Shot.Type.CRANE
                || type == Shot.Type.RISING_PASS || type == Shot.Type.DESCENDING_PASS);
        if (scene.kind() == Scene.Kind.AERIAL)
            styles.removeIf(type -> type == Shot.Type.LOW_PASS || type == Shot.Type.REVEAL || type == Shot.Type.OVERHEAD);
        return styles;
    }

    boolean exhausted() { return attempt >= offsets.size() * types.size(); }

    void prioritize(ShotHistory history) {
        history.prioritize(types);
        if (scene.scenery()) {
            previousMove = history.lastMoveAt(scene);
            // In a narrow valley the terrain-selected angle may be the only clear
            // one. Pair it with a fresh angle instead of ranking it out of reach.
            Vec terrain = offsets.getFirst();
            if (penalty(terrain, history) >= 5) {
                varyAngles(offsets, history);
                alternateOpening = !offsets.getFirst().equals(terrain);
                if (alternateOpening) {
                    offsets.remove(terrain);
                    offsets.add(1, terrain);
                }
            }
            return;
        }
        // Keep the last ring in reserve for cramped rooms. Prefer a three-quarter view of
        // the face on entry, then vary both angle and distance.
        var wide = offsets.subList(0, offsets.size() - PLAYER_ANGLES.size());
        if (history.empty()) {
            wide.sort(Comparator.comparingLong((Vec offset) -> Math.round(offset.length()))
                .thenComparing(offset -> offset.dot(facing) < 0));
        } else {
            varyAngles(wide, history);
            if (!portraits.isEmpty()) {
                var byAngle = Comparator.comparingDouble((Vec offset) -> penalty(offset, history));
                int front = PORTRAIT_ANGLES.size();
                portraits.subList(0, front).sort(byAngle);
                portraits.subList(front, portraits.size()).sort(byAngle);
            }
        }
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

    /** A clear eye may have no room to move in any direction. Reserve a pan
     * and fixed view there. If fixed views are disabled, the last path at
     * this landmark must still pass the same terrain checks to be reused. */
    Shot nextScenery(Geometry geometry, int remaining) {
        if (remaining <= 2) {
            Shot.Type type = remaining == 2 ? Shot.Type.PAN : Shot.Type.STILL;
            if (types.contains(type)) return validate(geometry, type, scene.vantage().subtract(scene.focus()));
            if (remaining == 1 && previousMove != null && types.contains(previousMove.type()))
                return geometry.valid(previousMove, previousMove.start()) ? previousMove : null;
        }
        return next(geometry);
    }

    /** Each call validates at most one candidate, keeping terrain work spread over client ticks. */
    Shot next(Geometry geometry) {
        if (exhausted()) return null;
        int index = attempt++;
        // Try the same movement at both openings before spending the next style.
        if (alternateOpening && index < 2 * types.size()) index = (index % 2) * types.size() + index / 2;
        Shot.Type type = types.get(index % types.size());
        int view = index / types.size();
        Vec offset = type == Shot.Type.PORTRAIT ? portraits.get(view % portraits.size()) : offsets.get(view);
        return validate(geometry, type, offset);
    }

    private Shot validate(Geometry geometry, Shot.Type type, Vec offset) {
        double near = type == Shot.Type.PORTRAIT ? minimumDistance / distanceScale : Math.max(5.5, minimumDistance);
        Shot candidate = CameraMove.compose(scene, type, offset, facing, near, config, random);
        if (candidate == null) return null;
        candidate = candidate.scaleAbout(scene.focus(), distanceScale);
        boolean clear = scene.scenery()
            ? geometry.valid(candidate, candidate.start())
            : PlayerFraming.clear(geometry, candidate, scene.focus());
        return clear ? candidate : null;
    }
}
