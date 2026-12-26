package dev.ohneb.afkcinematics.core;

import dev.ohneb.afkcinematics.core.CinematicConfig.Subject;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Random;

/** One search for the next take. Each step probes terrain or validates one camera move. */
final class ShotPlanner {
    private static final int SCENERY_CANDIDATES = 4;
    private static final int SCENERY_ATTEMPTS = 25;
    private static final int WILDLIFE_PROBES = 8;
    record Plan(Shot shot, Scene scene) { }

    private final Vec anchor;
    private final Pose original;
    private final double bearing, sceneryBearing;
    private final CinematicConfig config;
    private final ShotHistory history;
    private final Random random;
    private final TravelSearch travel;
    private final FishingSearch fishing;
    private final ArrayDeque<Subject> subjects = new ArrayDeque<>(2);
    private final ArrayDeque<Plan> prepared = new ArrayDeque<>(2);
    private final List<Scene> candidates = new ArrayList<>();
    private int animalProbe, probe, candidate, attempts;
    private Scene selected;
    private ShotSearch search;

    ShotPlanner(Vec anchor, Pose original, double bearing, CinematicConfig config,
                ShotHistory history, Random random) {
        this(anchor, original, bearing, config, history, random, Scene.Kind.PLAYER, null);
    }

    ShotPlanner(Vec anchor, Pose original, double bearing, CinematicConfig config,
                ShotHistory history, Random random, Scene.Kind activity, Vec bobber) {
        this.anchor = anchor;
        this.original = original;
        this.bearing = bearing;
        this.sceneryBearing = bearing + random.nextDouble() * 360;
        this.config = config;
        this.history = history;
        this.random = random;
        travel = activity.travel() || activity == Scene.Kind.FISHING
            ? new TravelSearch(anchor, activity, config, history, random) : null;
        fishing = activity == Scene.Kind.FISHING ? new FishingSearch(anchor, bobber, config, history, random) : null;
        if (travel != null) return;

        if (config.subject == Subject.MIXED) {
            boolean sceneryFirst = history.sceneryFirst(config.playerShare, random);
            subjects.add(sceneryFirst ? Subject.SCENERY : Subject.PLAYER);
            subjects.add(sceneryFirst ? Subject.PLAYER : Subject.SCENERY);
        } else {
            subjects.add(config.subject);
        }
        if (!chooseWildlife(activity)) animalProbe = WILDLIFE_PROBES;
    }

    private boolean chooseWildlife(Scene.Kind activity) {
        if (activity != Scene.Kind.PLAYER || subjects.getFirst() != Subject.SCENERY || !config.wildlife) return false;
        if (config.subject == Subject.MIXED && config.playerShare >= 100) return false;
        boolean supported = config.shots.contains(Shot.Type.DRIFT) || config.shots.contains(Shot.Type.STILL);
        return supported && history.wildlifeReady() && random.nextDouble() < .15;
    }

    static double preparationSeconds(CinematicConfig config) {
        int player = config.subject == Subject.SCENERY ? 0 : ShotSearch.playerAttempts(config);
        int scenery = config.subject == Subject.PLAYER ? 0
            : Scene.PROBES + SCENERY_CANDIDATES * (SCENERY_ATTEMPTS + 1);
        return Math.max(4, (player + scenery + WILDLIFE_PROBES + 2) / (20.0 * stepsPerTick(config)) + .5);
    }

    static int stepsPerTick(CinematicConfig config) {
        // Quick takes must fit a complete rejected-player/scenery search before their deadline.
        return config.pace == CinematicConfig.Pace.QUICK ? 5 : 2;
    }

    /** A live animal can leave between preparation and rendering. Budget a normal view as a backup. */
    void prepare(Geometry geometry) {
        if (ready() && prepared.getLast().scene().animal() == null) return;
        for (int step = 0; step < stepsPerTick(config) && !exhausted(); step++) {
            Plan plan = next(geometry);
            if (plan == null) continue;
            prepared.add(plan);
            if (plan.scene().animal() == null) return;
        }
    }

    boolean ready() { return !prepared.isEmpty(); }
    Plan takePrepared() { return prepared.remove(); }

    boolean exhausted() {
        if (travel != null) return (fishing == null || fishing.exhausted()) && travel.exhausted();
        return search == null && subjects.isEmpty();
    }

    Plan next(Geometry geometry) {
        if (fishing != null && !fishing.exhausted()) return fishing.next(geometry);
        if (travel != null) return travel.next(geometry);
        if (animalProbe < WILDLIFE_PROBES) return wildlife(geometry);
        if (search == null) {
            selected = nextScene(geometry);
            if (selected == null) return null;
            search = new ShotSearch(selected, bearing, config, history.lastType(), random, geometry.baseFov());
            search.prioritize(history);
            attempts = 0;
        }
        Shot shot = search.next(geometry.forScene(selected));
        if (search.exhausted() || selected.scenery() && ++attempts >= SCENERY_ATTEMPTS) search = null;
        if (shot == null || !Scene.inRange(shot.start(), anchor) || !Scene.inRange(shot.control(), anchor)
            || !Scene.inRange(shot.end(), anchor)) return null;
        return new Plan(shot, selected);
    }

    private Scene nextScene(Geometry geometry) {
        if (subjects.isEmpty()) return null;
        if (subjects.peek() == Subject.PLAYER) {
            subjects.remove();
            return new Scene(anchor, original.position(), Scene.Kind.PLAYER, 0);
        }
        if (probe < Scene.PROBES) {
            consider(geometry.scenery(anchor, original, sceneryBearing, probe++));
            if (probe == Scene.PROBES) candidates.sort(Comparator.comparingDouble(history::sceneScore).reversed());
            return null;
        }
        if (candidate < Math.min(SCENERY_CANDIDATES, candidates.size())) return candidates.get(candidate++);
        subjects.remove();
        return null;
    }

    private void consider(Scene scene) {
        if (scene == null || !scene.scenery() || !scene.near(anchor) || ShotSearch.stylesFor(scene, config).isEmpty()) return;
        for (Scene other : candidates) {
            if (other.focus().distance(scene.focus()) < 3 && other.vantage().distance(scene.vantage()) < 3) return;
        }
        candidates.add(scene);
    }

    private Plan wildlife(Geometry geometry) {
        Scene animal = geometry.wildlife(anchor, sceneryBearing, history.lastSpecies(), animalProbe++);
        if (animal == null || !animal.near(anchor) || !geometry.available(animal, animal.vantage())) return null;
        Vec start = animal.vantage();
        Vec offset = start.subtract(animal.focus());
        boolean still = config.motion == CinematicConfig.Motion.STILL || !config.shots.contains(Shot.Type.DRIFT);
        double drift = config.motion == CinematicConfig.Motion.REDUCED ? .25 : .8;
        Vec end = still ? start : start.add(new Vec(-offset.z(), 0, offset.x()).scale(drift / Math.max(1, offset.length())));
        double seconds = config.pace.minimumSeconds + random.nextDouble() * (config.pace.maximumSeconds - config.pace.minimumSeconds);
        Shot shot = new Shot(still ? Shot.Type.STILL : Shot.Type.DRIFT, start, start.lerp(end, .5), end,
            animal.focus(), animal.focus(), CinematicConfig.Pace.LONG.maximumSeconds).cutAfter(seconds);
        if (!Scene.inRange(end, anchor) || !geometry.forScene(animal).valid(shot, start)) return null;
        animalProbe = WILDLIFE_PROBES;
        return new Plan(shot, animal);
    }
}
