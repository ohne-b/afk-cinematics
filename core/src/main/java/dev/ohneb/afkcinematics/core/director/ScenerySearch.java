package dev.ohneb.afkcinematics.core.director;

import dev.ohneb.afkcinematics.core.Geometry;
import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Scene;
import dev.ohneb.afkcinematics.core.Shot;
import dev.ohneb.afkcinematics.core.Vec;
import dev.ohneb.afkcinematics.core.config.CinematicConfig;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Random;

/** Rank loaded viewpoints first, then check what the chosen camera actually sees as it moves. */
final class ScenerySearch {
    private static final int VIEWPOINTS = 4;
    private static final int EARLY_ATTEMPTS = 4;
    private static final int ATTEMPTS = 25;
    private static final int CLEAR_MOVES = 3;
    private static final double STRONG_VIEW = 4.5;
    static final int STEPS = Scene.PROBES + EARLY_ATTEMPTS + VIEWPOINTS * ATTEMPTS;

    private record Candidate(Scene scene, double score) { }

    private final Vec anchor;
    private final Pose original;
    private final double bearing;
    private final CinematicConfig config;
    private final ShotHistory history;
    private final Random random;
    private final List<Candidate> candidates = new ArrayList<>();
    private final EnumMap<Scene.Kind, Boolean> supported = new EnumMap<>(Scene.Kind.class);
    private int probe, index, attempts, clear;
    private int earlyAttempts;
    private ShotSearch moves;
    private ShotPlanner.Plan best;
    private double bestScore = Double.NEGATIVE_INFINITY;

    ScenerySearch(Vec anchor, Pose original, double bearing, CinematicConfig config, ShotHistory history, Random random) {
        this.anchor = anchor;
        this.original = original;
        this.bearing = bearing;
        this.config = config;
        this.history = history;
        this.random = random;
    }

    ShotPlanner.Plan bestClearView() { return best; }

    boolean exhausted() { return probe == Scene.PROBES && index >= Math.min(VIEWPOINTS, candidates.size()); }

    ShotPlanner.Plan next(Geometry geometry, boolean dryOnly, boolean shortOnTime) {
        if (probe < Scene.PROBES) {
            if (moves != null || shortOnTime && earlyAttempts == 0 && probe >= Scene.PROBES / 2)
                return earlyMove(geometry, dryOnly);
            Scene scene = geometry.scenery(anchor, original, bearing, probe++);
            if (scene != null && (!dryOnly || scene.kind() != Scene.Kind.WATER)) consider(scene);
            if (probe == Scene.PROBES) candidates.sort(Comparator.comparingDouble(Candidate::score).reversed());
            return null;
        }
        if (exhausted()) return null;

        Scene scene = candidates.get(index).scene();
        if (moves == null) {
            moves = new ShotSearch(scene, bearing, config, history.lastType(), random);
            moves.prioritize(history);
            attempts = clear = 0;
        }
        Geometry environment = geometry.forScene(scene);
        Shot shot = moves.nextScenery(environment, ATTEMPTS - attempts);
        attempts++;
        if (inRange(shot, geometry)) {
            clear++;
            if (rank(shot, scene, environment)) return best;
        }
        if (moves.exhausted() || attempts == ATTEMPTS || clear == CLEAR_MOVES) {
            index++;
            moves = null;
        }
        return exhausted() ? best : null;
    }

    /** Try a few openings before a short take runs out. Each still costs one
     * search step. If no landmark has appeared yet, try the last one again. */
    private ShotPlanner.Plan earlyMove(Geometry geometry, boolean dryOnly) {
        Scene scene = candidates.stream().max(Comparator.comparingDouble(Candidate::score))
            .map(Candidate::scene).orElseGet(history::lastLandscape);
        if (scene == null || !scene.near(anchor) || dryOnly && scene.kind() == Scene.Kind.WATER) {
            earlyAttempts = EARLY_ATTEMPTS;
            return null;
        }
        if (earlyAttempts == 0) {
            moves = new ShotSearch(scene, bearing, config, history.lastType(), random);
            moves.prioritize(history);
        }
        Geometry environment = geometry.forScene(scene);
        Shot shot = moves.nextScenery(environment, EARLY_ATTEMPTS - earlyAttempts);
        earlyAttempts++;
        boolean strong = inRange(shot, geometry) && rank(shot, scene, environment);
        if (best != null || moves.exhausted() || earlyAttempts == EARLY_ATTEMPTS) moves = null;
        return strong ? best : null;
    }

    // Both limits apply during playback. A sleeper or drifting player can be off-center.
    private boolean inRange(Shot shot, Geometry geometry) {
        if (shot == null || !shot.inRange(anchor)) return false;
        Vec player = geometry.playerSubject(anchor);
        return anchor.equals(player) || shot.inRange(player);
    }

    /** Keep a clear move in reserve while looking for a stronger composition. */
    private boolean rank(Shot shot, Scene scene, Geometry environment) {
        double score = score(shot, environment);
        if (score > bestScore) {
            best = new ShotPlanner.Plan(shot, scene);
            bestScore = score;
        }
        return score >= STRONG_VIEW;
    }

    private double score(Shot shot, Geometry geometry) {
        Pose start = shot.sample(0);
        double first = geometry.viewQuality(start);
        if (shot.type() == Shot.Type.STILL) return first;
        // Long drives can pass behind a foreground object before the midpoint.
        // Keep this visual comparison bounded, separate from the swept safety checks.
        int intervals = shot.start().distance(shot.end()) > 4 ? 4 : 2;
        double weakest = first, sum = first;
        for (int i = 1; i <= intervals; i++) {
            double quality = geometry.viewQuality(shot.sample(shot.duration() * i / intervals));
            weakest = Math.min(weakest, quality);
            sum += quality;
        }
        return .7 * weakest + .3 * sum / (intervals + 1);
    }

    private void consider(Scene scene) {
        if (!scene.scenery() || !scene.near(anchor)) return;
        if (!supported.computeIfAbsent(scene.kind(), kind -> !ShotSearch.stylesFor(scene, config).isEmpty())) return;
        // History cannot change during this search. Spread scoring over probe ticks
        // instead of comparing every view to every recent take again during sorting.
        var candidate = new Candidate(scene, history.sceneScore(scene));
        for (int i = 0; i < candidates.size(); i++) {
            Candidate existing = candidates.get(i);
            Scene other = existing.scene();
            if (other.focus().distance(scene.focus()) < 3 && other.vantage().distance(scene.vantage()) < 3) {
                if (candidate.score() > existing.score()) candidates.set(i, candidate);
                return;
            }
        }
        candidates.add(candidate);
    }
}
