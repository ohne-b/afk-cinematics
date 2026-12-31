package dev.ohneb.afkcinematics.core.director;

import dev.ohneb.afkcinematics.core.Geometry;
import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Scene;
import dev.ohneb.afkcinematics.core.Shot;
import dev.ohneb.afkcinematics.core.Vec;
import dev.ohneb.afkcinematics.core.config.CinematicConfig;
import dev.ohneb.afkcinematics.core.config.CinematicConfig.Subject;

import java.util.ArrayDeque;
import java.util.Random;

/** One search for the next take. Each step probes terrain or validates one camera move. */
final class ShotPlanner {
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
    private final SleepSearch sleep;
    private final ArrayDeque<Subject> subjects = new ArrayDeque<>(2);
    private final ArrayDeque<Plan> prepared = new ArrayDeque<>(2);
    private int animalProbe;
    private ScenerySearch scenery;
    private Scene player;
    private ShotSearch playerMoves;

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
        sleep = activity == Scene.Kind.SLEEP ? new SleepSearch(anchor, bearing, config, history, random) : null;
        if (travel != null) return;

        if (sleep != null) {
            // Open on the bed. Longer waits can use nearby dry scenery before falling back to the bed.
            if (!history.empty()) subjects.add(Subject.SCENERY);
        } else if (config.subject == Subject.MIXED) {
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

    static double preparationSeconds(CinematicConfig config, double tickSeconds) {
        int player = config.subject == Subject.SCENERY ? 0 : ShotSearch.playerAttempts(config);
        int scenery = config.subject == Subject.PLAYER ? 0 : ScenerySearch.STEPS;
        int attempts = player + scenery + WILDLIFE_PROBES + 2;
        return Math.max(4, attempts * tickSeconds / stepsPerTick(config, tickSeconds) + .5);
    }

    private static int stepsPerTick(CinematicConfig config, double tickSeconds) {
        // Maintain the normal search rate on slow ticks, then start earlier instead of
        // asking a struggling client to process an entire scene in one tick.
        int normal = config.pace == CinematicConfig.Pace.QUICK ? 5 : 2;
        return Math.clamp(Math.round(normal * tickSeconds * 20), normal, 8);
    }

    /** A live animal can leave between preparation and rendering. Budget a normal view as a backup. */
    void prepare(Geometry geometry, double tickSeconds) {
        if (ready() && prepared.getLast().scene().animal() == null) return;
        int budget = stepsPerTick(config, tickSeconds);
        for (int step = 0; step < budget && !exhausted(); step++) {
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
        return subjects.isEmpty() && (sleep == null || sleep.exhausted());
    }

    Plan next(Geometry geometry) {
        if (fishing != null && !fishing.exhausted()) return fishing.next(geometry);
        if (travel != null) return travel.next(geometry);
        if (animalProbe < WILDLIFE_PROBES) return wildlife(geometry);
        if (subjects.isEmpty()) return sleep == null ? null : sleep.next(geometry);
        if (subjects.peek() == Subject.SCENERY) {
            if (scenery == null) scenery = new ScenerySearch(anchor, original, sceneryBearing, config, history, random);
            Plan plan = scenery.next(geometry, sleep != null);
            if (scenery.exhausted()) subjects.remove();
            return plan;
        }
        if (playerMoves == null) {
            player = new Scene(anchor, original.position(), Scene.Kind.PLAYER, 0);
            playerMoves = new ShotSearch(player, bearing, config, history.lastType(), random, geometry.baseFov());
            playerMoves.prioritize(history);
        }
        Shot shot = playerMoves.next(geometry.forScene(player));
        if (playerMoves.exhausted()) subjects.remove();
        return shot != null && shot.inRange(anchor) ? new Plan(shot, player) : null;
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
