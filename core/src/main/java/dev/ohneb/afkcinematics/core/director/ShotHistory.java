package dev.ohneb.afkcinematics.core.director;

import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Scene;
import dev.ohneb.afkcinematics.core.Shot;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Random;

/** Remembers started takes, so failed candidates never spend the sequence's variety. */
final class ShotHistory {
    private static final int RECENT_VIEWS = 12;
    private record Take(Scene scene, Shot shot, Pose opening, Pose exit) { }
    private enum Movement { LATERAL, DEPTH, HEIGHT, TRIPOD, OTHER }
    private final List<Take> takes = new ArrayList<>();
    private final EnumMap<Shot.Type, Integer> lastRound = new EnumMap<>(Shot.Type.class);
    private int total, round, lastAnimal = -2;
    private String lastSpecies = "";

    void add(Scene scene, Shot shot) {
        total++;
        if (scene.animal() != null) {
            lastAnimal = total;
            lastSpecies = scene.animal().species();
        }
        // A repeat starts a new round. Moves skipped by terrain keep their priority.
        if (lastRound.getOrDefault(shot.type(), -1) == round) round++;
        lastRound.put(shot.type(), round);
        takes.add(new Take(scene, shot, angle(scene, shot.sample(0)), angle(scene, shot.sample(shot.duration()))));
        if (takes.size() > RECENT_VIEWS) takes.removeFirst();
    }

    /** A manual advance can leave halfway through a long move. Replace the predicted
     * exit before ranking a fresh plan, then record the last frame at the actual cut. */
    void departing(Pose pose) {
        if (empty()) return;
        Take take = takes.getLast();
        takes.set(takes.size() - 1, new Take(take.scene(), take.shot(), take.opening(), angle(take.scene(), pose)));
    }

    private static Pose angle(Scene scene, Pose pose) {
        // Player searches compare bearings to the subject, independently of look room.
        return scene.kind() == Scene.Kind.PLAYER ? Pose.lookingAt(pose.position(), scene.focus()) : pose;
    }

    boolean empty() { return takes.isEmpty(); }
    boolean wildlifeReady() { return total >= 3 && total - lastAnimal >= 5; }
    String lastSpecies() { return lastSpecies; }
    Shot.Type lastType() { return empty() ? null : takes.getLast().shot().type(); }
    Pose lastView() { return empty() ? null : takes.getLast().opening(); }

    Scene lastLandscape() {
        if (empty()) return null;
        Scene scene = takes.getLast().scene();
        return scene.scenery() && scene.animal() == null ? scene : null;
    }

    Shot lastMoveAt(Scene scene) {
        return scene.equals(lastLandscape()) ? takes.getLast().shot() : null;
    }

    /** Preserve each move's turn. Between equally fresh choices, vary the dominant motion. */
    void prioritize(List<Shot.Type> moves) {
        Shot.Type last = lastType();
        if (last == null) return;
        Movement previous = movement(last);
        moves.sort(Comparator.comparingInt((Shot.Type type) ->
            type == last ? Integer.MAX_VALUE : lastRound.getOrDefault(type, -1))
            .thenComparing(type -> previous != Movement.OTHER && movement(type) == previous));
    }

    private static Movement movement(Shot.Type type) {
        return switch (type) {
            case ARC, DRIFT, LOW_PASS, TRAVERSE, PORTRAIT -> Movement.LATERAL;
            case DOLLY, FLYOVER, FLY_THROUGH, DIAGONAL_GLIDE, PULL_AWAY -> Movement.DEPTH;
            case CRANE, OVERHEAD, REVEAL, RISING_PASS, DESCENDING_PASS, SWOOP -> Movement.HEIGHT;
            case PAN, STILL -> Movement.TRIPOD;
            default -> Movement.OTHER;
        };
    }

    boolean sceneryFirst(int playerShare, Random random) {
        int players = (int)takes.stream().filter(take -> !take.scene().scenery()).count();
        double wanted = (takes.size() + 1) * Math.clamp(playerShare, 0, 100) / 100.0;
        return players + random.nextDouble() >= wanted;
    }

    double sceneScore(Scene scene) {
        double penalty = viewPenalty(Pose.lookingAt(scene.vantage(), scene.focus()), scene.scenery());
        int sameKind = 0;
        for (Take take : takes) if (take.scene().kind() == scene.kind()) sameKind++;
        // Vary altitude and medium as well as position; unfamiliar kinds still need a good view.
        return scene.interest() - penalty - Math.min(4, sameKind * 0.8);
    }

    double viewPenalty(Pose view, boolean scenery) {
        double penalty = 0;
        for (int i = 0; i < takes.size(); i++) {
            Take take = takes.get(i);
            if (take.scene().scenery() != scenery) continue;
            // Reject a jump cut back to the departing composition even when the previous
            // take started far away. The next search usually begins before the actual cut.
            double likeness = Math.max(similarity(view, take.opening()), similarity(view, take.exit()));
            penalty = Math.max(penalty, 10 * likeness * (i + 1) / takes.size());
        }
        return penalty;
    }

    private static double similarity(Pose a, Pose b) {
        double heading = Math.IEEEremainder(a.yaw() - b.yaw(), 360);
        double turn = Math.hypot(heading, a.pitch() - b.pitch());
        return Math.max(0, 1 - a.position().distance(b.position()) / 16) * Math.max(0, 1 - turn / 90);
    }
}
