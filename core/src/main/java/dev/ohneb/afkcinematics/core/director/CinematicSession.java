package dev.ohneb.afkcinematics.core.director;

import dev.ohneb.afkcinematics.core.FishingFraming;
import dev.ohneb.afkcinematics.core.Geometry;
import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Projection;
import dev.ohneb.afkcinematics.core.Scene;
import dev.ohneb.afkcinematics.core.Shot;
import dev.ohneb.afkcinematics.core.Vec;
import dev.ohneb.afkcinematics.core.config.CinematicConfig;
import dev.ohneb.afkcinematics.core.travel.MovingGeometry;

import java.util.Random;

/** Ticks prepare the next take. Only a rendered frame can commit it. */
public final class CinematicSession {
    private static final long EARLY_CUT = 300_000_000L;
    private static final long TRAVEL_RETRY = 2_000_000_000L;
    private enum Advance { SCHEDULED, EARLY, NEXT, ACTIVITY }
    private record ReleasedCast(Vec focus, long started) { }

    private final Geometry geometry;
    private final Vec subject;
    private final Pose entry;
    private final double bearing;
    private final CinematicConfig config;
    private final Random random;
    private final SessionClock clock = new SessionClock();
    private final ShotHistory history = new ShotHistory();
    private final ShotFade fade = new ShotFade();

    private Scene.Kind activity;
    private Vec fishingTarget;
    private ReleasedCast releasedCast;
    private PlayerFraming viewport;
    private WildlifeShot wildlife;

    private ShotPlanner pending;
    private Advance advance = Advance.SCHEDULED;
    private long shotStarted, handoff, retryAt, previousTick;
    private double tickSeconds = .05;
    private Shot shot, framed;
    private Scene scene;
    private Pose current;
    private Vec currentFocus;
    private int take;
    private boolean recompose, ended;

    public CinematicSession(Vec subject, Pose entry, double bearing, CinematicConfig config, Geometry geometry, Random random) {
        this(subject, entry, bearing, config, geometry, random, Scene.Kind.PLAYER);
    }

    public CinematicSession(Vec subject, Pose entry, double bearing, CinematicConfig config, Geometry geometry, Random random, Scene.Kind activity) {
        this(subject, entry, bearing, config, geometry, random, activity, null);
    }

    public CinematicSession(Vec subject, Pose entry, double bearing, CinematicConfig config, Geometry geometry, Random random, Scene.Kind activity, Vec bobber) {
        this.subject = subject;
        this.entry = this.current = entry;
        this.bearing = bearing;
        this.config = config;
        this.geometry = geometry;
        this.activity = activity;
        this.fishingTarget = bobber;
        this.random = random;
    }

    public void tick(long now) {
        if (!update(now) || capturing()) return;
        long time = clock.now();
        // Measure the time the take actually advanced. Neither a capture nor a suspended
        // client should trigger a burst of world queries when rendering resumes.
        double interval = (time - previousTick) / 1e9;
        previousTick = time;
        tickSeconds = Math.clamp(tickSeconds + (interval - tickSeconds) * .25, .05, 1);
        if (pending == null) {
            if (time < retryAt || !needsPlan(time)) return;
            pending = new ShotPlanner(subject, entry, bearing, config, history, random, activity, fishingTarget);
        }
        pending.prepare(geometry, tickSeconds);
        if (!pending.ready() && pending.exhausted()) {
            if (shot != null && adaptiveTravel()) deferTravel(time);
            else if (shot == null || time >= handoff) end();
        }
    }

    private boolean needsPlan(long time) {
        if (shot == null || advance != Advance.SCHEDULED || shot.type().fixedTravel()) return true;
        double lead = switch (activity) {
            case PLAYER -> ShotPlanner.preparationSeconds(config, tickSeconds);
            case SLEEP -> 12;
            default -> 4;
        };
        return time >= handoff - Math.round(lead * 1e9);
    }

    public Pose frame(long now) {
        if (!update(now)) return null;
        if (capturing()) {
            if (shot == null) return null;
            if (wildlife != null) wildlifeFocus(current.position());
            return valid(current, currentFocus, current.position(), scene, shot.type()) ? current : end();
        }
        long time = clock.now();
        fade.sample(time);
        boolean fading = shot != null && config.transition == CinematicConfig.Transition.FADE;
        if (recompose) {
            Shot adjusted = viewport.fitDistance(shot, subject);
            if (adjusted == null) return end();
            if (adjusted != shot) {
                if (fading && !fade.prepare(time)) return continueShot(time, null);
                return commit(new ShotPlanner.Plan(adjusted, scene), time, fading) ? current : end();
            }
            framed = validatedView(shot, scene);
            if (framed == null) return end();
            recompose = false;
        }
        Pose fishingPose = null;
        if (fishingView()) {
            framed = aimAtHook(shot, scene);
            fishingPose = framed.sample((time - shotStarted) / 1e9);
            if (!FishingFraming.fitsLocal(fishingPose, subject, fishingTarget, fishingLens())) {
                if (fading && !fade.prepare(time)) return continueShot(time, fishingPose);
                return recoverFishing(shot.type(), time, fading) ? current : end();
            }
        }
        if (readyToCut(time, fading)) {
            // A wildlife view can have one ordinary backup. Check both against the world as it is now.
            while (pending.ready()) {
                var plan = pending.takePrepared();
                // WildlifeShot validates a drift against the live aim. The prepared aim may already crop it.
                boolean reacquire = viewport != null && plan.scene().animal() != null && plan.shot().type() == Shot.Type.DRIFT;
                if (!reacquire && !geometry.available(plan.scene(), plan.shot().start())) continue;
                if (commit(plan, time, fading)) return current;
                if (plan.scene().animal() != null) continue;
                if (shot == null || !adaptiveTravel()) return end();
                deferTravel(time);
                return continueShot(time, fishingPose);
            }
            fade.cancel(time);
        }
        return shot == null ? null : continueShot(time, fishingPose);
    }

    private boolean readyToCut(long time, boolean fading) {
        boolean turning = shot != null && advance == Advance.SCHEDULED && activity.travel()
            && geometry instanceof MovingGeometry moving && moving.turning();
        long start = fading ? handoff - ShotFade.DURATION : handoff;
        if (pending == null || !pending.ready() || turning || time < start) {
            fade.cancel(time);
            return false;
        }
        return !fading || fade.prepare(time);
    }

    private Projection fishingLens() {
        if (geometry instanceof MovingGeometry rig) return rig.projection();
        if (viewport != null) return viewport.lens();
        return Projection.perspective(config.fieldOfView(geometry.baseFov()), 16.0 / 9, config.letterbox);
    }

    private boolean recoverFishing(Shot.Type type, long time, boolean fading) {
        var search = new FishingSearch(subject, fishingTarget, config, history, random);
        var replacement = search.recover(type, geometry, fishingLens());
        return replacement != null && begin(replacement, replacement.shot(), time, fading);
    }

    private boolean commit(ShotPlanner.Plan plan, long time, boolean fading) {
        // A cut has no connecting sweep. Recheck the new path and its first visible frame.
        Shot candidate = plan.shot();
        if (viewport != null && plan.scene().kind() == Scene.Kind.PLAYER) {
            candidate = viewport.fitDistance(candidate, subject);
            if (candidate == null) return false;
            if (candidate != plan.shot()) plan = new ShotPlanner.Plan(candidate, plan.scene());
        } else if (plan.scene().kind() == Scene.Kind.FISHING) {
            if (fishingTarget == null) return false;
            candidate = aimAtHook(candidate, plan.scene());
            if (!FishingFraming.fitsLocal(candidate, subject, fishingTarget, fishingLens()))
                return recoverFishing(candidate.type(), time, fading);
        }
        Shot destination = validatedView(candidate, plan.scene());
        return destination != null && begin(plan, destination, time, fading);
    }

    private boolean begin(ShotPlanner.Plan plan, Shot destination, long time, boolean fading) {
        Pose next = destination.sample(0);
        Vec focus = destination.focus(0);
        if (!valid(next, focus, next.position(), plan.scene(), destination.type())) return false;
        boolean queuedNext = shot == null && advance == Advance.NEXT;
        shot = plan.shot();
        scene = plan.scene();
        framed = destination;
        recompose = false;
        wildlife = scene.animal() == null ? null : new WildlifeShot(destination, time);
        history.add(scene, destination);
        take++;
        current = next;
        currentFocus = focus;
        shotStarted = time;
        handoff = time + Math.round(shot.duration() * 1e9);
        advance = Advance.SCHEDULED;
        pending = null;
        releasedCast = null;
        if (fading) fade.swapped();
        if (queuedNext) nextShot();
        return true;
    }

    private Pose continueShot(long time, Pose fishingPose) {
        double seconds = (time - shotStarted) / 1e9;
        Pose next = fishingPose == null ? framed.sample(seconds) : fishingPose;
        Vec focus = framed.focus(seconds);
        if (wildlife != null) {
            focus = wildlifeFocus(next.position());
            next = Pose.lookingAt(next.position(), focus);
        } else if (releasedCast != null) {
            // Keep the outgoing move, gently returning the aim to the player while a fresh view is planned.
            double t = (double)(time - releasedCast.started()) / EARLY_CUT;
            focus = releasedCast.focus().lerp(subject, Pose.ease(t));
            next = Pose.lookingAt(next.position(), focus);
        }
        if (!valid(next, focus, current.position(), scene, shot.type())) return end();
        current = next;
        currentFocus = focus;
        return current;
    }

    private Vec wildlifeFocus(Vec eye) {
        if (advance == Advance.EARLY) return currentFocus;
        var live = geometry.forScene(scene).wildlifeTarget(scene, eye);
        if (live != null) {
            Vec aim = capturing() ? currentFocus : wildlife.follow(currentFocus, live.focus(), clock.now());
            if (WildlifeShot.fits(Pose.lookingAt(eye, aim), live, viewport)) return aim;
        }
        // Keep the last clear aim and any prepared successor when the animal leaves.
        if (advance == Advance.SCHEDULED) {
            advance = Advance.EARLY;
            handoff = clock.now();
        }
        return currentFocus;
    }

    private boolean validDestination(Shot destination, Scene view) {
        if (view.kind() == Scene.Kind.SLEEP) return SleepSearch.valid(geometry, view, destination, bearing);
        Geometry environment = geometry.forScene(view);
        Vec start = destination.start();
        if (view.kind() == Scene.Kind.PLAYER) return PlayerFraming.clear(environment, destination, subject);
        if (view.scenery()) return environment.valid(destination, start);
        if (view.kind() == Scene.Kind.FISHING)
            return fishingTarget != null && environment.valid(destination, start, subject, fishingTarget);
        return environment.valid(destination, start, subject);
    }

    private boolean valid(Pose pose, Vec focus, Vec previous, Scene view, Shot.Type type) {
        // MovingGeometry validates the final transformed view, including held captures.
        if (adaptiveTravel()) return Scene.inRange(pose.position(), subject);
        Geometry environment = geometry.forScene(view);
        if (view.kind() == Scene.Kind.SLEEP) {
            Vec offset = SleepSearch.bodyOffset(bearing);
            if (!geometry.available(view, pose.position()) || !environment.visible(pose.position(), subject.add(offset))
                || !environment.visible(pose.position(), subject.subtract(offset))) return false;
        }
        Vec eye = pose.position();
        if (!Scene.inRange(eye, subject) || !environment.clear(previous, eye) || !environment.visible(eye, focus))
            return false;
        if (view.kind() == Scene.Kind.PLAYER) {
            for (Vec target : environment.playerTargets(subject, type == Shot.Type.PORTRAIT))
                if (!target.equals(focus) && !environment.visible(eye, target)) return false;
            return true;
        }
        return view.scenery() || focus.equals(subject) || environment.visible(eye, subject);
    }

    private boolean adaptiveTravel() {
        return activity != Scene.Kind.PLAYER && geometry instanceof MovingGeometry moving && moving.adaptsTravel();
    }

    private void deferTravel(long time) {
        // Keep the request and its deadline while the current view can still follow the player.
        pending = null;
        fade.cancel(time);
        retryAt = time + TRAVEL_RETRY;
    }

    public void viewport(double fov, double aspect, boolean bars, double width, double height) {
        if (geometry instanceof MovingGeometry moving) {
            moving.viewport(fov, aspect, bars, width, height);
        } else {
            var lens = Projection.perspective(fov, Math.max(.1, aspect), bars);
            var next = new PlayerFraming(lens, Math.max(.3, width), Math.max(1, height));
            if (scene != null && scene.kind() == Scene.Kind.PLAYER && !next.equals(viewport)) recompose = true;
            viewport = next;
        }
    }

    private Shot validatedView(Shot candidate, Scene view) {
        if (view.animal() != null) return WildlifeShot.validate(geometry.forScene(view), view, candidate, viewport);
        if (viewport != null && view.kind() == Scene.Kind.PLAYER) {
            Shot composed = viewport.compose(candidate, subject, bearing);
            if (composed == null) return null;
            if (validDestination(composed, view)) return composed;
            // Keep a clear centered take when a neighboring block obstructs only the extra look room.
            if (candidate == composed || candidate.type() == Shot.Type.PAN) return null;
        }
        return validDestination(candidate, view) ? candidate : null;
    }

    private Shot aimAtHook(Shot candidate, Scene view) {
        if (fishingTarget == null || fishingTarget.equals(view.focus())) return candidate;
        Vec shift = fishingTarget.subtract(view.focus()).scale(FishingSearch.weight(candidate.type()));
        return new Shot(candidate.type(), candidate.path(),
            candidate.focusStart().add(shift), candidate.focusEnd().add(shift), candidate.duration());
    }

    private boolean update(long now) {
        if (ended) return false;
        if (clock.advance(now)) return true;
        end();
        return false;
    }

    private Pose end() { ended = true; return null; }

    public boolean ended() { return ended; }
    public boolean showing() { return shot != null && !ended; }
    public Pose current() { return current; }
    public Vec focus() { return currentFocus; }
    public int take() { return take; }
    public Shot.Type type() { return shot == null ? null : shot.type(); }
    public boolean capturing() { return clock.held(); }
    public double fadeOpacity() { return showing() ? fade.opacity() : 0; }
    public void coveredFrame() { if (showing()) fade.coveredFrame(); }
    public double lensStrength() { return showing() ? 1 : 0; }
    public boolean scenery() { return scene != null && scene.scenery(); }
    public boolean underwater() { return scene != null && scene.kind() == Scene.Kind.WATER; }
    public boolean settled() { return showing(); }
    public boolean fishingView() { return scene != null && scene.kind() == Scene.Kind.FISHING && releasedCast == null; }

    /** Updates the current cast. A new hook, even for the same activity, goes through activity instead. */
    public void fishing(Vec target) {
        if (activity != Scene.Kind.FISHING) return;
        if ((target == null) != (fishingTarget == null)) activity(Scene.Kind.FISHING, target);
        else fishingTarget = target;
    }

    public void activity(Scene.Kind next, Vec bobber) {
        if (ended) return;
        if (fishingView()) releasedCast = new ReleasedCast(currentFocus, clock.now());
        activity = next;
        fishingTarget = bobber;
        replacePlan(shot == null ? advance : Advance.ACTIVITY);
    }

    public void nextShot() {
        if (ended || advance == Advance.NEXT) return;
        if (shot == null) advance = Advance.NEXT;
        else replacePlan(Advance.NEXT);
    }

    private void replacePlan(Advance reason) {
        advance = reason;
        pending = null;
        handoff = clock.now();
        retryAt = 0;
        fade.cancel(clock.now());
    }

    /** An approaching framing boundary consumes an already prepared successor instead of discarding it. */
    public void handoffSoon(long now) {
        if (shot == null || capturing() || advance != Advance.SCHEDULED || !update(now)) return;
        advance = Advance.EARLY;
        handoff = Math.min(handoff, clock.now() + EARLY_CUT);
    }

    public void beginCapture(long now) {
        if (update(now)) clock.hold();
    }

    public void endCapture(long now) {
        if (!capturing()) return;
        update(now);
        clock.release();
    }
}
