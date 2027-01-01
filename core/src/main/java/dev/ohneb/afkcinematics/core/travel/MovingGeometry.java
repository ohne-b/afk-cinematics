package dev.ohneb.afkcinematics.core.travel;

import dev.ohneb.afkcinematics.core.FishingFraming;
import dev.ohneb.afkcinematics.core.Geometry;
import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Projection;
import dev.ohneb.afkcinematics.core.Scene;
import dev.ohneb.afkcinematics.core.Shot;
import dev.ohneb.afkcinematics.core.Vec;
import dev.ohneb.afkcinematics.core.config.CinematicConfig;

/** Plans in subject coordinates and commits only validated world-space views. */
public final class MovingGeometry implements Geometry {
    private static final int[] REAR_ANGLES = {0, 30, -30, 60, -60, 75, -75, 85, -85};
    private static final double MAX_TRACKING_DISTANCE = 18;
    private static final double MAX_PLANTED_SPEED = 9;
    private static final double PLANTED_FILL = .65;

    private record Applied(Pose pose, Vec requiredAim, Vec origin, Vec target, int take) { }

    private final Geometry world;
    private final FollowMotion motion;
    private final TravelLead lead;
    private final CameraCourse course = new CameraCourse();
    private Scene.Kind activity = Scene.Kind.FLIGHT;
    private boolean frontViews = true;
    private Vec origin, target;
    private long updated;
    private double elapsed;
    private Applied previous;
    private int cuts;
    private boolean held, recenterOnCut;

    private final TravelSteering steering = new TravelSteering(course);
    private double extension = 1;
    private RoadsideView roadside;
    private Shot.Type style;
    private boolean roadsideFinished, roadsideLeaving;
    private double minimumArm = 3, zoomArm;
    private Vec zoomBlockedAt;
    private double worldFov = 180, bodyWidth = .8, bodyHeight = 1.3;
    private double playerWidth, playerHeight;
    private boolean framingFeet, worldLensNarrower;
    private Projection projection = Projection.perspective(70, 16.0 / 9, true);

    public MovingGeometry(Geometry world, Vec origin, long now) {
        this(world, origin, now, CinematicConfig.Motion.GENTLE);
    }

    public MovingGeometry(Geometry world, Vec origin, long now, CinematicConfig.Motion movement) {
        this.world = world;
        lead = new TravelLead(movement);
        this.origin = this.target = origin;
        motion = new FollowMotion(origin);
        updated = now;
    }

    public void framing(Scene.Kind activity, boolean frontViews) {
        if (this.activity != activity) {
            resetRoute();
            roadsideFinished = true;
            recenterOnCut = previous != null;
        }
        this.activity = activity;
        this.frontViews = frontViews;
    }

    private void resetRoute() {
        steering.reset();
        framingFeet = false;
        extension = 1;
        roadside = null;
        roadsideFinished = roadsideLeaving = false;
    }

    public void groundedAt(double height) {
        if (activity.walking()) motion.groundedAt(height);
    }

    public boolean follow(Vec next, long now, boolean capture, boolean grounded) {
        long nanos = now - updated;
        if (nanos < 0 || next.distance(target) > 16 || next.distance(origin) > 24) return false;
        double step = nanos / 1e9;
        elapsed = capture ? 0 : Math.min(.25, step);
        target = next;
        updated = now;
        if (capture) {
            held = true;
            motion.hold(next, !activity.walking() || grounded);
            steering.hold();
            return true;
        }
        Vec before = origin;
        if (course.active() && activity.travel()) {
            // The translation filter solves an entire linear step exactly. Capping it
            // exaggerates the measured speed after a slow frame or pause.
            origin = motion.follow(next, step, activity.walking(), grounded);
        } else {
            origin = origin.lerp(next, 1 - Math.exp(-elapsed / .08));
            motion.reset(origin);
        }
        Vec arm = previous == null ? null : previous.pose.position().subtract(origin);
        course.update(elapsed, activity.travel(), arm == null ? 10 : Math.hypot(arm.x(), arm.z()));
        lead.measure(origin.subtract(before), step);
        return true;
    }

    public void course(double degrees) { course.follow(degrees); }
    public void holdCourse() { course.hold(); }
    public boolean turning() { return course.turning(); }
    public boolean adaptsTravel() { return course.active(); }
    public Vec relative(Vec offset) { return offset.rotateY(-course.heading()); }
    public int cuts() { return cuts; }
    public void style(Shot.Type type) { style = type; }

    public boolean needsReframe(Scene.Kind kind) {
        if (style != null && style.fixedTravel()) return roadsideFinished || roadsideLeaving || riderEscaping();
        return kind.travel() && course.reversal();
    }

    /** A fast launch can consume the whole pan before the usual early handoff. */
    public boolean riderEscaping() {
        return roadside != null && !roadsideFinished && tooFastToPan() && !fits(previous.pose, target, .92);
    }

    private boolean tooFastToPan() {
        // The filtered velocity takes time to catch a launch. Check the horizontal
        // tracking lag too, leaving some room for ordinary changes in stride.
        double lag = Math.hypot(target.x() - origin.x(), target.z() - origin.z());
        return lead.speed() > MAX_PLANTED_SPEED || lag > MAX_PLANTED_SPEED * FollowMotion.lag(activity.walking()) * 1.25;
    }

    public Pose local(Pose pose) {
        return new Pose(relative(pose.position().subtract(origin)), pose.yaw() - course.heading(), pose.pitch());
    }

    public Pose apply(Pose pose, Vec focus, int take, boolean capture) {
        return apply(pose, focus, take, capture, null);
    }

    public Pose apply(Pose pose, Vec focus, int take, boolean capture, Vec bobber) {
        if (pose == null) return null;
        if (capture && previous != null) {
            Vec eye = previous.pose.position();
            if (bobber != null && !world.visible(eye, worldTarget(bobber))) return null;
            return valid(eye, eye, previous.requiredAim) ? previous.pose : null;
        }
        boolean newTake = previous == null || take != previous.take;
        boolean travel = activity.travel() && course.active() && focus != null && style != null;
        boolean fixed = travel && style.fixedTravel();
        boolean fallback = fixed && !newTake && roadsideFinished;
        boolean tracking = travel && (!fixed || fallback);
        double reach = Math.max(3, trackingDistance());
        // A narrower lens can crop even a centered shot. In that case recover on
        // a checked cut instead of easing through a sequence of cropped frames.
        boolean zoom = tracking && previous != null && needsZoomCut(pose.position(), reach);
        boolean recover = zoom || held && needsCaptureCut();
        held = false;
        boolean cut = newTake || recover;
        if (cut) {
            if (recenterOnCut || recover) {
                motion.reset(target);
                origin = target;
                lead.reset();
                recenterOnCut = false;
            }
            resetRoute();
            // A correction within this take must not restart an expired pan.
            roadsideFinished = fallback;
            course.snap();
        }
        // The tracking point falls behind again after a reset. Leave twice the measured
        // lag while the lens keeps narrowing so a front view can settle in a single cut.
        if (cut || reach < minimumArm) {
            zoomArm = 0;
            zoomBlockedAt = null;
        }
        if (zoom) zoomArm = Math.min(MAX_TRACKING_DISTANCE, reach + 2 * previous.target.distance(previous.origin));
        if (cut || tracking) minimumArm = reach;
        Vec point = course.offset(pose.position(), Math.max(minimumArm, zoomArm), tracking).add(origin);
        Vec aim = focus == null ? null : focus.rotateY(course.heading()).add(activity.travel() ? origin : target);
        Vec from = cut ? null : previous.pose.position();
        Vec hook = bobber == null ? null : worldTarget(bobber);
        if (hook != null) {
            if (aim == null) return null;
            Pose view = Pose.lookingAt(point, aim);
            if (!FishingFraming.fits(view, target, hook, projection)) {
                // A filtered origin can lag behind the angler. Try the real player's offset.
                // Only an outgoing view under a fade can already be cropped locally.
                if (FishingFraming.fitsLocal(pose, Vec.ZERO, bobber, projection)) {
                    point = worldTarget(pose.position());
                    view = Pose.lookingAt(point, aim);
                    if (!FishingFraming.fits(view, target, hook, projection)) return null;
                } else if (cut) return null;
            }
            // Only a genuinely blocked view should shorten the arm. Once shortened,
            // keep using travel's gradual extension until the cast is back at full reach.
            if (extension >= 1 - 1e-8 && valid(cut ? point : from, point, aim) && world.visible(point, hook))
                return commit(view, aim, take, cut);
            if (!course.active()) return null;
        }
        if (!course.active() || aim == null) {
            if (!valid(from == null ? point : from, point, aim)) return null;
            Pose view = aim == null ? new Pose(point, pose.yaw() + course.heading(), pose.pitch()) : Pose.lookingAt(point, aim);
            return commit(view, aim, take, cut);
        }
        TravelRoute route = route(from);
        if (fixed && !roadsideFinished) {
            Pose planted = planted(route, point, cut);
            if (planted != null) return commit(planted, null, take, cut);
            // Once the planted view loses the rider, continuing its pan from a
            // moving camera can whip through the frame. Cut to a checked fallback
            // while keeping the prepared successor on this same take.
            roadsideFinished = true;
            minimumArm = reach;
            point = course.offset(pose.position(), minimumArm, true).add(origin);
            route = route(null);
        }
        return travel(route, point, aim, take, hook);
    }

    private Vec worldTarget(Vec offset) {
        return offset.rotateY(course.heading()).add(target);
    }

    private boolean needsZoomCut(Vec local, double reach) {
        if (reach <= minimumArm) {
            if (zoomBlockedAt == null || target.distance(zoomBlockedAt) < 1) return false;
            if (target.equals(previous.target) && origin.distance(previous.origin) < .001) return false;
        }
        if (fits(Pose.lookingAt(previous.pose.position(), previous.target), previous.target, 1)) return false;
        if (zoomBlockedAt == null) return true;

        // A retained side view can stay clear after the rider leaves the corner.
        // Probe one centered rear view before retrying the full recovery search.
        TravelRoute route = route(null);
        double radius = Math.min(MAX_TRACKING_DISTANCE, projection.trackingDistance(bodyWidth, bodyHeight));
        Vec rear = target.add(new Vec(0, local.y(), -radius).rotateY(route.bearing()));
        return fitsCentered(rear) && route.usable(rear, .15) && route.bodyVisible(rear, route.lowerBody());
    }

    private boolean needsCaptureCut() {
        if (previous == null || !activity.travel() || !course.active()) return false;
        if (roadside != null && !roadsideFinished) return !fits(previous.pose, target, .92);
        // A large catch-up would whip the camera past the rider. Keep small holds continuous.
        double drift = target.distance(previous.target);
        return drift > 3 || drift > .5 && fits(previous.pose, previous.target, 1) && !fits(previous.pose, target, 1);
    }

    private boolean valid(Vec from, Vec point, Vec aim) {
        return Scene.inRange(point, target) && world.clear(from, point) && world.visible(point, target)
            && (aim == null || aim.equals(target) || world.visible(point, aim));
    }

    private Pose commit(Pose pose, Vec requiredAim, int take, boolean cut) {
        previous = new Applied(pose, requiredAim, origin, target, take);
        if (cut) cuts++;
        return pose;
    }

    private TravelRoute route(Vec from) {
        return new TravelRoute(world, target, origin, from, course.bearing(), activity, frontViews);
    }

    private Pose travel(TravelRoute route, Vec desired, Vec focus, int take, Vec hook) {
        boolean cut = route.from() == null;
        Vec delta = previous == null ? Vec.ZERO : origin.subtract(previous.origin);
        Vec carried = cut ? desired : route.from().add(delta);
        boolean direct = false;
        if (activity.travel()) {
            var goal = steering.steer(route, desired, carried, delta, elapsed);
            desired = goal.point();
            direct = goal.direct();
            if (direct) zoomBlockedAt = null;
        }
        Vec offset = desired.subtract(target);
        double distance = offset.length();
        if (distance <= .001) return null;
        double maximum = cut || activity.travel() ? distance : Math.min(distance, extension * distance + elapsed * 2);
        Vec point = direct ? desired : route.closestClear(offset.scale(1 / distance), maximum);
        if (point == null) cut = true;
        if (!cut && !direct) {
            double movement = activity.travel() ? delta.length() : target.distance(previous.target);
            Vec step = steering.advance(route, carried, point, movement, elapsed);
            cut = step == null;
            if (!cut) point = step;
        }
        // An explicit lens cut can run into the same obstruction as a failed sweep.
        if (cut && !direct && activity.travel()) point = recoverBehind(route, carried, desired, point);
        if (point == null) return null;
        double reach = point.distance(target);
        extension = Math.min(1, reach / distance);
        if (activity.travel() && style != null && style.travelOnly()) {
            focus = style.fixedTravel() ? lead.recoveredPan(route, elapsed, cut) : lead.tracking(route, point, focus);
        }
        Vec aim = target.lerp(focus, activity.travel() ? Math.min(1, reach / 3) : extension);
        if (activity.travel()) aim = projection.frame(point, target, aim, framingWidth(point), bodyHeight);
        else if (!world.visible(point, aim)) aim = target;
        Pose view = Pose.lookingAt(point, aim);
        if (activity == Scene.Kind.FOLLOW && playerHeight > 0 && (!direct || framingFeet))
            view = frameWalker(view, cut);
        if (hook != null && (!FishingFraming.fits(view, target, hook, projection) || !world.visible(point, hook))) return null;
        // A travel lead only turns the lens. During a hold the live rider remains the subject.
        return commit(view, activity.travel() ? null : aim, take, cut);
    }

    /** On a shortened arm, fit the actual body before preserving extra headroom. */
    private Pose frameWalker(Pose view, boolean cut) {
        Vec center = target.add(new Vec(0, (.5 - Projection.PLAYER_ANCHOR) * playerHeight, 0));
        // Ease the extra tilt away when the lens opens again.
        double pitch = view.pitch();
        if (framingFeet && !cut) pitch += (previous.pose.pitch() - pitch) * Math.exp(-7 * elapsed);
        Pose framed = projection.frameStanding(view, center, playerWidth * .5, playerHeight * .5, pitch);
        // A widening lens can release the crown constraint one frame before the
        // padded frame opens. Never tilt further down while the body already fits.
        if (worldLensNarrower && framingFeet && !cut && framed.pitch() > previous.pose.pitch()) {
            Pose level = new Pose(view.position(), view.yaw(), previous.pose.pitch());
            // Retain the easing state too. Crouching here can put the old pitch above the new aim.
            if (projection.fits(level, center, playerWidth * .5, playerHeight * .5, 1)) return level;
        }
        framingFeet = framed.pitch() > view.pitch() + .001;
        return framed;
    }

    private double framingWidth(Vec point) {
        if (activity != Scene.Kind.FLIGHT) return bodyWidth;
        // Match the projected width of a horizontal glider with an axis-aligned box.
        // Using the full half-length at every angle would force the lens to pan on launch.
        Vec arm = point.subtract(target);
        double span = Math.abs(arm.x()) + Math.abs(arm.z());
        double side = Math.abs(arm.rotateY(-course.bearing()).x());
        return Math.max(bodyWidth, span == 0 ? .9 : .9 * side / span);
    }

    private Vec recoverBehind(TravelRoute route, Vec carried, Vec desired, Vec fallback) {
        // A stranded side view needs room for the rest of the turn. If even a
        // centered fallback crops the rider, also try either side of the rear view.
        boolean cropped = fallback == null || !fits(Pose.lookingAt(fallback, target), target, zoomArm > 0 ? .92 : 1);
        if (!cropped && !route.inFront(carried, target)) return fallback;
        Vec arm = route.trailingArm(desired.subtract(origin));
        Vec body = route.lowerBody();
        Vec rear = cropped && zoomArm > 0
            ? zoomRear(route, arm, body, fallback)
            : clearRear(route, arm, body, cropped);
        if (rear == null) return fallback;
        steering.recover(rear.subtract(origin));
        return rear;
    }

    private Vec zoomRear(TravelRoute route, Vec arm, Vec body, Vec fallback) {
        double radius = Math.hypot(arm.x(), arm.z());
        double far = Math.max(radius, Math.min(MAX_TRACKING_DISTANCE, zoomArm * 1.35));
        Vec wider = new Vec(0, arm.y(), -far).rotateY(route.bearing());
        Vec roomy = clearRear(route, wider, body, true);
        if (roomy != null) return roomy;

        // Remember where this zoom hit a wall so further narrowing cannot force
        // the same failed cut on every frame.
        zoomBlockedAt = target;
        Vec best = far > radius ? clearRear(route, arm, body, true) : null;
        double near = radius;
        if (best == null) {
            far = radius;
            near = fallback == null ? TravelRoute.MINIMUM_REACH
                : Math.hypot(fallback.x() - origin.x(), fallback.z() - origin.z());
        }
        // Keep the eye height and find the longest clear arm between the two
        // bounds. Every retained point has its own clearance and sightline checks.
        for (int i = 0; i < 6 && far - near > .05; i++) {
            double length = (near + far) * .5;
            Vec offset = new Vec(0, arm.y(), -length).rotateY(route.bearing());
            Vec eye = clearRear(route, offset, body, true);
            if (eye == null) far = length;
            else {
                near = length;
                // A longer arm at a different angle can still lose a corner of the body.
                Vec current = best == null ? fallback : best;
                if (current == null || fitsCentered(eye) || !fitsCentered(current)) best = eye;
            }
        }
        return best;
    }

    private boolean fitsCentered(Vec eye) {
        return fits(Pose.lookingAt(eye, target), target, 1);
    }

    private Vec clearRear(TravelRoute route, Vec arm, Vec body, boolean cropped) {
        Vec partial = null;
        for (int angle : REAR_ANGLES) {
            if (angle != 0 && !cropped) break;
            Vec rear = origin.add(arm.rotateY(angle));
            if (!route.usable(rear, .15) || !route.bodyVisible(rear, body)) continue;
            if (fitsCentered(rear)) return rear;
            // Even when the padded envelope cannot fit, keep a checked lower
            // bound for the next probe instead of treating it as a wall.
            if (cropped && zoomArm > 0 && partial == null) partial = rear;
        }
        return partial;
    }

    public void worldLens(double value) {
        if (Double.isFinite(value) && value > 0 && value < 180) worldFov = value;
    }

    public void viewport(double conservativeFov, double aspect, boolean bars, double width, double height) {
        worldLensNarrower = worldFov < conservativeFov;
        double fov = Math.min(worldFov, conservativeFov);
        projection = Projection.perspective(fov, Math.max(.1, aspect), bars);
        bodyWidth = Math.max(.6, width);
        bodyHeight = Math.max(1, height);
        // Unmounted viewport dimensions come from the player's bounding box.
        playerWidth = width / Projection.PLAYER_WIDTH_FACTOR;
        playerHeight = height / Projection.PLAYER_HEIGHT_FACTOR;
    }

    public Projection projection() { return projection; }

    public double trackingDistance() {
        // Allow for the rider moving ahead of the damped tracking point.
        double lag = switch (activity) {
            case FLIGHT -> 3.5;
            case RIDE -> 2.5;
            default -> 1.25;
        };
        return Math.min(MAX_TRACKING_DISTANCE, projection.trackingDistance(bodyWidth, bodyHeight) + lag);
    }

    private boolean fits(Pose pose, Vec body, double fill) {
        return projection.fits(pose, body, bodyWidth, bodyHeight, fill);
    }

    private Pose planted(TravelRoute route, Vec point, boolean cut) {
        if (roadside == null && !windowAt(point)) {
            // The rider may have accelerated since planning. Try one closer position
            // on the cut, with the same two-second window, before switching to tracking.
            if (!cut || tooFastToPan()) return null;
            Vec arm = point.subtract(origin);
            point = origin.add(new Vec(.9 * arm.x(), arm.y(), .9 * arm.z()));
            if (!windowAt(point)) return null;
        }
        Vec eye = roadside == null ? point : roadside.position();
        // Leave lateral room for the pan to catch up independently of the chosen look room.
        var safe = new Projection(projection.horizontal() * .7, projection.vertical());
        Vec look = lead.planted(route);
        Vec aim = safe.frame(eye, target, look, bodyWidth + .04, bodyHeight + .04);
        if (roadside == null) roadside = new RoadsideView(eye, aim, target);
        Pose view = roadside.sample(aim, target, cut ? 0 : elapsed);
        if (!route.usable(eye, 0) || !fits(view, target, .92)) return null;
        if (roadsideLeaving) return view;
        double horizon = .8;
        Vec future = lead.predict(target, horizon);
        Vec ahead = safe.frame(eye, future, look.add(future.subtract(target)), bodyWidth + .04, bodyHeight + .04);
        roadsideLeaving = tooFastToPan() || eye.distance(future) > 27
            || !fits(roadside.preview(ahead, future, horizon), future, .72) || !world.visible(eye, future);
        return view;
    }

    /** Initial lateral clearance with room for a pan. Leave some range for height and lead. */
    public double plantedDistance() {
        var safe = new Projection(projection.horizontal() * PLANTED_FILL, projection.vertical() * PLANTED_FILL);
        // A little more headroom lets a short jump pass through a level pan.
        double height = activity == Scene.Kind.FOLLOW ? bodyHeight + .5 : bodyHeight;
        return Math.min(22, safe.trackingDistance(bodyWidth, height));
    }

    public boolean fixedWindow(Vec local) { return windowAt(local.rotateY(course.heading()).add(origin)); }

    private boolean windowAt(Vec point) {
        if (!activity.travel() || tooFastToPan() || !route(null).usable(point, .15)) return false;
        for (int seconds = 0; seconds <= 2; seconds++) {
            Vec future = lead.predict(target, seconds);
            double distance = point.distance(future);
            if (distance < 6 || distance > 26 || !fits(Pose.lookingAt(point, future), future, PLANTED_FILL)
                || !world.visible(point, future, .15)) return false;
        }
        return true;
    }

    @Override public boolean clear(Vec from, Vec to, double margin) {
        return world.clear(from.rotateY(course.heading()).add(origin), to.rotateY(course.heading()).add(origin), margin);
    }

    @Override public boolean visible(Vec from, Vec to, double margin) {
        return world.visible(from.rotateY(course.heading()).add(origin), to.rotateY(course.heading()).add(target), margin);
    }

    @Override public double baseFov() { return world.baseFov(); }

    @Override public double viewQuality(Pose view) {
        Vec position = view.position().rotateY(course.heading()).add(origin);
        return world.viewQuality(new Pose(position, view.yaw() + course.heading(), view.pitch()));
    }
}
