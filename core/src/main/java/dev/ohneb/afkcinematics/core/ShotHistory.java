package dev.ohneb.afkcinematics.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Random;

/** Remembers started takes, so failed candidates never spend the sequence's variety. */
final class ShotHistory {
    private static final int RECENT_VIEWS = 12;
    private record Take(Scene scene, Shot.Type type, Pose view) { }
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
        takes.add(new Take(scene, shot.type(), shot.sample(0)));
        if (takes.size() > RECENT_VIEWS) takes.removeFirst();
    }

    boolean empty() { return takes.isEmpty(); }
    boolean wildlifeReady() { return total >= 3 && total - lastAnimal >= 5; }
    String lastSpecies() { return lastSpecies; }
    Shot.Type lastType() { return empty() ? null : takes.getLast().type(); }
    Pose lastView() { return empty() ? null : takes.getLast().view(); }

    /** Sort by round so the order of equally recent moves stays shuffled. */
    void prioritize(List<Shot.Type> moves) {
        Shot.Type last = lastType();
        moves.sort(Comparator.comparingInt(type -> type == last ? Integer.MAX_VALUE : lastRound.getOrDefault(type, -1)));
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
            Pose previous = take.view();
            double turn = Math.hypot(Math.IEEEremainder(view.yaw() - previous.yaw(), 360), view.pitch() - previous.pitch());
            double likeness = Math.max(0, 1 - view.position().distance(previous.position()) / 16)
                * Math.max(0, 1 - turn / 90);
            penalty = Math.max(penalty, 10 * likeness * (i + 1) / takes.size());
        }
        return penalty;
    }
}
