package dev.ohneb.afkcinematics.core.director;

import dev.ohneb.afkcinematics.core.Geometry;
import dev.ohneb.afkcinematics.core.Scene;
import dev.ohneb.afkcinematics.core.Shot;
import dev.ohneb.afkcinematics.core.Vec;

/** Check a whole take at the cut, then the actual path between rendered positions. */
record ShotValidation(Geometry geometry, Vec subject, double bearing) {
    Shot destination(Shot candidate, Scene view, PlayerFraming viewport, Vec bobber) {
        if (view.kind() == Scene.Kind.SLEEP)
            return SleepSearch.valid(geometry, view, candidate, bearing) ? candidate : null;

        Geometry environment = geometry.forScene(view);
        if (view.animal() != null) return WildlifeShot.validate(environment, view, candidate, viewport);
        if (view.kind() == Scene.Kind.PLAYER) return player(environment, candidate, viewport);
        Vec start = candidate.start();
        boolean clear;
        if (view.scenery()) clear = environment.valid(candidate, start);
        else if (view.kind() == Scene.Kind.FISHING)
            clear = bobber != null && environment.valid(candidate, start, subject, bobber);
        else clear = environment.valid(candidate, start, subject);
        return clear ? candidate : null;
    }

    private Shot player(Geometry environment, Shot candidate, PlayerFraming viewport) {
        if (viewport != null) {
            Shot composed = viewport.compose(candidate, subject, bearing);
            if (composed == null) return null;
            if (PlayerFraming.clear(environment, composed, subject)) return composed;
            // Keep a centered take when a neighboring block obstructs only the extra look room.
            // A shortened pan cannot fall back to its original, wider endpoints.
            if (candidate == composed || candidate.type() == Shot.Type.PAN) return null;
        }
        return PlayerFraming.clear(environment, candidate, subject) ? candidate : null;
    }

    boolean clearFrame(Scene view, Shot.Type type, Vec previous, Vec eye, Vec focus) {
        Geometry environment = geometry.forScene(view);
        if (view.kind() == Scene.Kind.SLEEP) {
            Vec offset = SleepSearch.bodyOffset(bearing);
            if (!geometry.available(view, eye) || !environment.visible(eye, subject.add(offset))
                || !environment.visible(eye, subject.subtract(offset))) return false;
        }
        if (!environment.clear(previous, eye) || !environment.visible(eye, focus)) return false;
        if (view.kind() == Scene.Kind.PLAYER) {
            for (Vec target : environment.playerTargets(subject, type == Shot.Type.PORTRAIT))
                if (!target.equals(focus) && !environment.visible(eye, target)) return false;
            return true;
        }
        return view.scenery() || focus.equals(subject) || environment.visible(eye, subject);
    }
}
