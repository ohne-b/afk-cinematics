package dev.ohneb.afkcinematics.core;

/** Plans in subject coordinates and commits only validated world-space views. */
public final class MovingGeometry implements Geometry {
    private static final int[] REAR_ANGLES = {0, 30, -30, 60, -60, 75, -75, 85, -85};

    private record Applied(Pose pose, Vec focus, Vec origin, Vec target, int take) { }

    private final Geometry world;
    private final FollowMotion motion;
    private final CameraCourse course = new CameraCourse();
    private Scene.Kind activity = Scene.Kind.FLIGHT;
    private boolean frontViews = true;
    private Vec origin, target;
    private Vec velocity = Vec.ZERO;
    private long updated;
    private double elapsed;
    private Applied previous;
    private int cuts;
    private boolean held, recenterOnCut;

    private Vec adjustmentVelocity = Vec.ZERO;
    private Vec avoidance;
    private double extension = 1, clearSeconds, searchSeconds;
    private RoadsideView roadside;
    private Shot.Type style;
    private boolean roadsideFinished, roadsideLeaving;
    private double minimumArm = 3;
    private double worldFov = 180, bodyWidth = .8, bodyHeight = 1.3;
    private Projection projection = Projection.perspective(70, 16.0 / 9, true);

    public MovingGeometry(Geometry world, Vec origin, long now) {
        this.world = world;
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
        adjustmentVelocity = Vec.ZERO;
        avoidance = null;
        clearSeconds = searchSeconds = 0;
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
            adjustmentVelocity = Vec.ZERO;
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
        if (elapsed > 0) {
            Vec measured = origin.subtract(before).scale(1 / step);
            velocity = velocity.lerp(measured, 1 - Math.exp(-elapsed * 5));
        }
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
        if (style != null && style.fixedTravel()) return roadsideFinished || roadsideLeaving;
        return kind.travel() && course.reversal();
    }

    public Pose local(Pose pose) {
        return new Pose(relative(pose.position().subtract(origin)), pose.yaw() - course.heading(), pose.pitch());
    }

    public boolean sees(Pose pose, Vec focus) {
        return world.visible(pose.position(), focus.rotateY(course.heading()).add(target));
    }

    public Pose apply(Pose pose, Vec focus, int take, boolean capture) {
        if (pose == null) return null;
        if (capture && previous != null) {
            Vec eye = previous.pose.position();
            return valid(eye, eye, previous.focus) ? previous.pose : null;
        }
        boolean recover = held && needsCaptureCut();
        held = false;
        boolean cut = previous == null || take != previous.take || recover;
        if (cut) {
            if (recenterOnCut || recover) {
                motion.reset(target);
                origin = target;
                velocity = Vec.ZERO;
                recenterOnCut = false;
            }
            resetRoute();
            course.snap();
            minimumArm = Math.max(3, trackingDistance());
        }
        Vec point = course.offset(pose.position(), minimumArm).add(origin);
        Vec aim = focus == null ? null : focus.rotateY(course.heading()).add(activity.travel() ? origin : target);
        Vec from = cut ? null : previous.pose.position();
        if (!course.active() || aim == null) {
            if (!valid(from == null ? point : from, point, aim)) return null;
            Pose view = aim == null ? new Pose(point, pose.yaw() + course.heading(), pose.pitch()) : Pose.lookingAt(point, aim);
            return commit(view, aim, take, cut);
        }
        TravelRoute route = route(from);
        if (activity.travel() && style != null && style.fixedTravel() && !roadsideFinished) {
            Pose planted = planted(route, point, cut);
            if (planted != null) {
                Vec look = planted.lookAhead(Math.max(1, planted.position().distance(origin)));
                return commit(planted, look, take, cut);
            }
            // Recover on the same take while the director prepares a successor.
            roadsideFinished = true;
        }
        return travel(route, point, aim, take);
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

    private Pose commit(Pose pose, Vec focus, int take, boolean cut) {
        previous = new Applied(pose, focus, origin, target, take);
        if (cut) cuts++;
        return pose;
    }

    private TravelRoute route(Vec from) {
        return new TravelRoute(world, target, origin, from, course.bearing(), activity, frontViews);
    }

    private Pose travel(TravelRoute route, Vec desired, Vec focus, int take) {
        boolean cut = route.from() == null;
        Vec carried = cut ? desired : route.from().add(origin.subtract(previous.origin));
        if (activity.travel()) desired = steer(route, desired, carried);
        Vec offset = desired.subtract(target);
        double distance = offset.length();
        if (distance <= .001) return null;
        double maximum = cut || activity.travel() ? distance : Math.min(distance, extension * distance + elapsed * 2);
        Vec point = route.closestClear(offset.scale(1 / distance), maximum);
        if (point == null) return null;
        if (!cut) {
            Vec step = advance(route, carried, point);
            cut = step == null;
            if (!cut) point = step;
            else if (activity.travel()) point = recoverBehind(route, carried, desired, point);
        }
        double reach = point.distance(target);
        extension = Math.min(1, reach / distance);
        Vec aim = target.lerp(focus, activity.travel() ? Math.min(1, reach / 3) : extension);
        if (activity.travel()) aim = projection.frame(point, target, aim, bodyWidth, bodyHeight);
        else if (!world.visible(point, aim)) aim = target;
        return commit(Pose.lookingAt(point, aim), aim, take, cut);
    }

    private Vec recoverBehind(TravelRoute route, Vec carried, Vec desired, Vec fallback) {
        // A stranded side view needs room for the rest of the turn. If even a
        // centered fallback crops the rider, also try either side of the rear view.
        boolean cropped = !fits(Pose.lookingAt(fallback, target), target, 1);
        if (!cropped && !route.inFront(carried, target)) return fallback;
        Vec arm = route.trailingArm(desired.subtract(origin));
        Vec body = lowerBody();
        for (int angle : REAR_ANGLES) {
            if (angle != 0 && !cropped) break;
            Vec rear = origin.add(arm.rotateY(angle));
            if (!route.usable(rear, .15) || !world.visible(rear, body)
                || !fits(Pose.lookingAt(rear, target), target, 1)) continue;
            avoidance = relative(rear.subtract(origin));
            clearSeconds = searchSeconds = 0;
            return rear;
        }
        return fallback;
    }

    private Vec advance(TravelRoute route, Vec carried, Vec point) {
        Vec from = route.from();
        double movement = activity.walking() ? carried.distance(from) : target.distance(previous.target);
        double limit = Math.max(.001, activity.walking() ? movement + elapsed * 6 : movement * 1.5 + elapsed * 12);
        if (activity.travel()) {
            Vec eased = ease(from, carried, steeringPoint(carried, point), limit);
            if (route.usable(eased, 0) && route.connected(eased)) return eased;
        }
        adjustmentVelocity = Vec.ZERO;
        // A straight shortcut around a sharp turn can run right past the subject.
        if (course.turning() && route.inFront(carried, target)) return null;
        double distance = from.distance(point);
        Vec step = distance > limit ? from.lerp(point, limit / distance) : point;
        return route.usable(step, 0) && route.connected(step) ? step : null;
    }

    // Approach a change of side along an arc. Easing straight across the rider
    // can put the camera almost overhead and reverse its yaw in one frame.
    private Vec steeringPoint(Vec carried, Vec point) {
        Vec a = carried.subtract(target), b = point.subtract(target);
        double dot = a.x() * b.x() + a.z() * b.z();
        double cross = a.x() * b.z() - a.z() * b.x();
        if (dot >= Math.abs(cross)) return point;
        double angle = Math.toDegrees(Math.atan2(cross, dot));
        return target.add(b.rotateY(Math.copySign(45, angle) - angle));
    }

    private Vec ease(Vec from, Vec carried, Vec point, double limit) {
        // Dampen the change in framing relative to the filtered rig so a hop stays in shot.
        double spring = 6, decay = Math.exp(-spring * elapsed);
        Vec error = carried.subtract(point);
        Vec change = adjustmentVelocity.add(error.scale(spring)).scale(elapsed);
        Vec eased = point.add(error.add(change).scale(decay));
        adjustmentVelocity = adjustmentVelocity.subtract(change.scale(spring)).scale(decay);
        if (eased.distance(point) < .0001) {
            eased = point;
            adjustmentVelocity = Vec.ZERO;
        }
        double widening = eased.distance(origin) - carried.distance(origin);
        if (widening > elapsed * 2) {
            double amount = elapsed * 2 / widening;
            eased = carried.lerp(eased, amount);
            adjustmentVelocity = adjustmentVelocity.scale(amount);
        }
        double step = from.distance(eased);
        if (step > limit) {
            eased = from.lerp(eased, limit / step);
            adjustmentVelocity = adjustmentVelocity.scale(limit / step);
        }
        return eased;
    }

    private Vec lowerBody() {
        if (!activity.walking()) return target;
        Vec body = new Vec(target.x(), Math.min(target.y(), origin.y()) - .65, target.z());
        return world.visible(target, body) ? body : target.add(new Vec(0, -.65, 0));
    }

    private Vec steer(TravelRoute route, Vec desired, Vec carried) {
        // Start steering a broadside view before heading lag carries it past the rider.
        if (!course.turning() && route.inFront(desired, origin))
            desired = origin.add(desired.subtract(origin).rotateY(course.bearing() - course.heading()));
        Vec ahead = previous == null || elapsed <= 0 ? Vec.ZERO : origin.subtract(previous.origin).scale(.65 / elapsed);
        ahead = new Vec(ahead.x(), 0, ahead.z());
        if (ahead.length() > 4) ahead = ahead.scale(4 / ahead.length());
        Vec body = lowerBody();
        boolean preferred = route.usable(desired, .15) && world.visible(desired, body)
            && route.forecast(desired, ahead) && route.connected(desired);
        clearSeconds = preferred ? clearSeconds + elapsed : 0;
        if (preferred && (avoidance == null || clearSeconds >= .65)) {
            avoidance = null;
            return desired;
        }
        if (avoidance != null) {
            Vec retained = origin.add(avoidance.rotateY(course.heading()));
            searchSeconds += elapsed;
            if (route.usable(retained, 0) && world.visible(retained, body)
                && (searchSeconds < .15 || route.forecast(retained, ahead))) return retained;
        }
        searchSeconds = 0;
        Vec best = route.avoid(desired, carried, ahead, body);
        if (best == null) return desired;
        avoidance = relative(best.subtract(origin));
        return best;
    }

    public void worldLens(double value) {
        if (Double.isFinite(value) && value > 0 && value < 180) worldFov = value;
    }

    public void viewport(double conservativeFov, double aspect, boolean bars, double width, double height) {
        double fov = Math.min(worldFov, conservativeFov);
        projection = Projection.perspective(fov, Math.max(.1, aspect), bars);
        bodyWidth = Math.max(.6, width);
        bodyHeight = Math.max(1, height);
    }

    double trackingDistance() {
        // Allow for the rider moving ahead of the damped tracking point.
        double lag = switch (activity) {
            case FLIGHT -> 3.5;
            case RIDE -> 2.5;
            default -> 1.25;
        };
        return Math.min(18, projection.trackingDistance(bodyWidth, bodyHeight) + lag);
    }

    private boolean fits(Pose pose, Vec body, double fill) {
        return projection.fits(pose, body, bodyWidth, bodyHeight, fill);
    }

    private Pose planted(TravelRoute route, Vec point, boolean cut) {
        if (roadside == null) {
            if (!windowAt(point)) return null;
            roadside = new RoadsideView(point, origin);
        }
        Pose view = roadside.sample(origin, cut ? 0 : elapsed);
        if (!route.usable(view.position(), 0) || !fits(view, target, .92)) return null;
        Vec future = target.add(velocity.scale(.8));
        roadsideLeaving |= view.position().distance(future) > 27
            || !fits(view, future, .72) || !world.visible(view.position(), future);
        return view;
    }

    boolean fixedWindow(Vec local) { return windowAt(local.rotateY(course.heading()).add(origin)); }

    private boolean windowAt(Vec point) {
        if (!activity.travel() || velocity.length() > 9 || !route(null).usable(point, .15)) return false;
        for (int seconds = 0; seconds <= 2; seconds++) {
            Vec future = target.add(velocity.scale(seconds));
            double distance = point.distance(future);
            if (distance < 6 || distance > 26 || !fits(Pose.lookingAt(point, future), future, .65)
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
