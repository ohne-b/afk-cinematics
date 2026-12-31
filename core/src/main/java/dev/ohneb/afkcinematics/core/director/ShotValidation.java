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

        // The landmark stays put while the player can drift between planning and
        // the cut. Recheck the whole path, including any arc around a live animal.
        if (view.scenery() && !candidate.inRange(geometry.playerSubject(subject))) return null;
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
            if (clearPlayer(environment, composed, viewport)) return composed;
            // A shortened pan cannot fall back to its original, wider endpoints.
            if (candidate == composed || candidate.type() == Shot.Type.PAN) return null;
            Shot compact = viewport.compact(composed, subject);
            if (compact != null && clearPlayer(environment, compact, viewport)) return compact;
        }
        return clearPlayer(environment, candidate, viewport) ? candidate : null;
    }

    private boolean clearPlayer(Geometry environment, Shot shot, PlayerFraming viewport) {
        Vec live = geometry.playerSubject(subject);
        Shot actual = viewport == null ? shot : viewport.follow(shot, subject, live);
        return actual.inRange(live) && PlayerFraming.clear(environment, actual, subject);
    }

    Shot playerFrame(Shot framed, PlayerFraming viewport) {
        // Always start from the composed take. Reapplying last frame's offset would
        // accumulate movement even after the player came to rest.
        return viewport.follow(framed, subject, geometry.playerSubject(subject));
    }

    boolean clearFrame(Scene view, Shot.Type type, Vec previous, Vec eye, Vec focus) {
        Vec live = geometry.playerSubject(subject);
        if (!Scene.inRange(eye, live)) return false;
        Geometry environment = geometry.forScene(view);
        if (view.kind() == Scene.Kind.SLEEP) {
            Vec offset = SleepSearch.bodyOffset(bearing);
            if (!geometry.available(view, eye) || !environment.visible(eye, subject.add(offset))
                || !environment.visible(eye, subject.subtract(offset))) return false;
        }
        if (!environment.clear(previous, eye) || !environment.visible(eye, focus)) return false;
        if (view.kind() == Scene.Kind.PLAYER) {
            for (Vec target : environment.playerTargets(live, type == Shot.Type.PORTRAIT))
                if (!target.equals(focus) && !environment.visible(eye, target)) return false;
            return true;
        }
        return view.scenery() || focus.equals(subject) || environment.visible(eye, subject);
    }
}
