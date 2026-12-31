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
    private final ShotValidation validation;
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
    // A corrective fade keeps rendering the previous composition until the covered cut.
    private PlayerFraming viewport, framedFor;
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
    private boolean ended;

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
        validation = new ShotValidation(geometry, subject, bearing);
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
        double remaining = (handoff - time) / 1e9;
        // Entry and Next can cut immediately, but have no scheduled deadline.
        if (shot == null || advance == Advance.NEXT) remaining += config.pace.minimumSeconds;
        pending.prepare(geometry, tickSeconds, Math.max(0, remaining));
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
        // A resize can invalidate the old angle on the very frame that Next is
        // ready. Test the live destination before spending a cut on the old view.
        boolean due = cutDue(time, fading);
        if (due && (!fading || fade.prepare(time))) return cutToPrepared(time, fading);
        return renderCurrent(time, fading, due);
    }

    private Pose cutToPrepared(long time, boolean fading) {
        // A wildlife view can have one ordinary backup. Check both against the live world.
        while (pending.ready()) {
            var plan = pending.takePrepared();
            // If both angles need repair, exhaust one shared budget. Deferring a failed
            // handoff to renderCurrent would start a second search on this same frame.
            if (advance == Advance.NEXT && plan.scene().kind() == Scene.Kind.FISHING && fishingView()) {
                Pose outgoing = aimAtHook(shot, scene).sample((time - shotStarted) / 1e9);
                if (!FishingFraming.fitsLocal(outgoing, subject, fishingTarget, fishingLens()))
                    return correctFishing(plan, time, fading);
            }
            // WildlifeShot checks the live aim. The prepared aim may already crop the animal.
            boolean reacquire = viewport != null && plan.scene().animal() != null && plan.shot().type() == Shot.Type.DRIFT;
            if (!reacquire && !geometry.available(plan.scene(), plan.shot().start())) continue;
            if (commit(plan, time, fading)) return current;
            if (plan.scene().animal() != null) continue;
            if (shot == null || !adaptiveTravel()) return end();
            deferTravel(time);
            break;
        }
        fade.cancel(time);
        return renderCurrent(time, fading, false);
    }

    private Pose renderCurrent(long time, boolean fading, boolean waitingForCover) {
        if (shot == null) return null;
        if (scene.kind() == Scene.Kind.PLAYER && viewport != null && !viewport.equals(framedFor)) {
            Shot adjusted = viewport.fitDistance(shot, subject);
            if (adjusted == null) return end();
            if (adjusted != shot) {
                if (fading && !fade.prepare(time)) return continueShot(time, null);
                return correctPlayer(adjusted, time, fading);
            }
            framed = validation.destination(shot, scene, viewport, fishingTarget);
            if (framed == null) return end();
            framedFor = viewport;
        }
        Pose fishingPose = null;
        if (fishingView()) {
            framed = aimAtHook(shot, scene);
            fishingPose = framed.sample((time - shotStarted) / 1e9);
            if (!FishingFraming.fitsLocal(fishingPose, subject, fishingTarget, fishingLens())) {
                if (fading && !fade.prepare(time)) return continueShot(time, fishingPose);
                var partial = advance == Advance.NEXT && pending != null ? pending.fishingCandidate() : null;
                return correctFishing(partial, time, fading);
            }
        }
        if (!waitingForCover) fade.cancel(time);
        return continueShot(time, fishingPose);
    }

    private Pose correctPlayer(Shot adjusted, long time, boolean fading) {
        // A correction between ticks can arrive before Next has a plan to commit.
        boolean requestedNext = advance == Advance.NEXT;
        if (!commit(new ShotPlanner.Plan(adjusted, scene), time, fading)) return end();
        if (requestedNext) nextShot();
        return current;
    }

    private boolean cutDue(long time, boolean fading) {
        boolean turning = shot != null && advance == Advance.SCHEDULED && activity.travel()
            && geometry instanceof MovingGeometry moving && moving.turning();
        long start = fading ? handoff - ShotFade.DURATION : handoff;
        return pending != null && pending.ready() && !turning && time >= start;
    }

    private Projection fishingLens() {
        if (geometry instanceof MovingGeometry rig) return rig.projection();
        if (viewport != null) return viewport.lens();
        return Projection.perspective(config.fieldOfView(geometry.baseFov()), 16.0 / 9, config.letterbox);
    }

    private Pose correctFishing(ShotPlanner.Plan next, long time, boolean fading) {
        Projection lens = fishingLens();
        int spent = 0;
        if (next != null && geometry.available(next.scene(), next.shot().start())) {
            Shot live = aimAtHook(next.shot(), next.scene());
            if (FishingFraming.fitsLocal(live, subject, fishingTarget, lens)) {
                if (validateAndBegin(next, live, time, fading)) return current;
                spent++;
            }
        }

        // A blocked request must leave the same outgoing correction available as
        // a resize alone. Compare both styles with a single set of angles.
        var search = new FishingSearch(subject, fishingTarget, config, history, random);
        boolean requested = advance == Advance.NEXT;
        Shot.Type preferred = requested ? search.preferredType() : shot.type();
        if (next != null) preferred = next.shot().type();
        Shot.Type outgoing = shot.type();
        var replacement = search.recover(preferred, requested ? outgoing : null, geometry, lens, spent);
        if (replacement == null || !begin(replacement, replacement.shot(), time, fading)) return end();
        // Requeue only an outgoing correction. Any new style satisfies Next.
        if (requested && preferred != outgoing && shot.type() == outgoing) nextShot();
        return current;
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
            if (!FishingFraming.fitsLocal(candidate, subject, fishingTarget, fishingLens())) {
                var search = new FishingSearch(subject, fishingTarget, config, history, random);
                var replacement = search.recover(candidate.type(), null, geometry, fishingLens(), 0);
                return replacement != null && begin(replacement, replacement.shot(), time, fading);
            }
        }
        return validateAndBegin(plan, candidate, time, fading);
    }

    private boolean validateAndBegin(ShotPlanner.Plan plan, Shot candidate, long time, boolean fading) {
        Shot destination = validation.destination(candidate, plan.scene(), viewport, fishingTarget);
        return destination != null && begin(plan, destination, time, fading);
    }

    private boolean begin(ShotPlanner.Plan plan, Shot destination, long time, boolean fading) {
        Shot opening = liveView(destination, plan.scene(), viewport);
        Pose next = opening.sample(0);
        Vec focus = opening.focus(0);
        if (!valid(next, focus, next.position(), plan.scene(), destination.type())) return false;
        boolean queuedNext = shot == null && advance == Advance.NEXT;
        shot = plan.shot();
        scene = plan.scene();
        framed = destination;
        framedFor = viewport;
        wildlife = scene.animal() == null ? null : new WildlifeShot(destination, time);
        history.departing(current);
        history.add(scene, opening);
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

    private Shot liveView(Shot composed, Scene view, PlayerFraming framing) {
        return view.kind() == Scene.Kind.PLAYER && framing != null
            ? validation.playerFrame(composed, framing) : composed;
    }

    private Pose continueShot(long time, Pose fishingPose) {
        double seconds = (time - shotStarted) / 1e9;
        Shot view = liveView(framed, scene, framedFor);
        Pose next = fishingPose == null ? view.sample(seconds) : fishingPose;
        Vec focus = view.focus(seconds);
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

    private boolean valid(Pose pose, Vec focus, Vec previous, Scene view, Shot.Type type) {
        // MovingGeometry validates the final transformed view, including held captures.
        Vec eye = pose.position();
        return Scene.inRange(eye, subject) && (adaptiveTravel() || validation.clearFrame(view, type, previous, eye, focus));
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
            viewport = new PlayerFraming(lens, Math.max(.3, width), Math.max(1, height));
        }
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
        history.departing(current);
        advance = reason;
        pending = null;
        handoff = clock.now();
        retryAt = 0;
        fade.cancel(clock.now());
    }

    /** An approaching framing boundary consumes an already prepared successor instead of discarding it. */
    public void handoffSoon(long now) {
        if (advance != Advance.SCHEDULED && advance != Advance.EARLY) return;
        if (shot == null || capturing() || !update(now)) return;
        advance = Advance.EARLY;
        // A rider can outpace an already scheduled pan. Use the prepared take
        // before spending a separate cut on recovery, still honoring fade cover.
        boolean urgent = geometry instanceof MovingGeometry rig && rig.riderEscaping();
        handoff = Math.min(handoff, clock.now() + (urgent ? 0 : EARLY_CUT));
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
