package dev.ohneb.afkcinematics.core.director;

import dev.ohneb.afkcinematics.core.Geometry;
import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Scene;
import dev.ohneb.afkcinematics.core.Shot;
import dev.ohneb.afkcinematics.core.Vec;
import dev.ohneb.afkcinematics.core.config.CinematicConfig;

import java.util.Random;

/** A slow arc keeps the animal at a nearly constant distance as the background moves. */
final class WildlifeShot {
    private final boolean moving;
    private Vec velocity = Vec.ZERO;
    private long updated;

    WildlifeShot(Shot shot, long time) {
        moving = shot.type() == Shot.Type.DRIFT;
        updated = time;
    }

    static Shot compose(Scene animal, CinematicConfig config, Random random) {
        Vec eye = animal.vantage(), focus = animal.focus();
        double seconds = random.nextDouble(config.pace.minimumSeconds, config.pace.maximumSeconds);
        if (config.motion == CinematicConfig.Motion.STILL || !config.shots.contains(Shot.Type.DRIFT))
            return new Shot(Shot.Type.STILL, eye, eye, eye, focus, focus, seconds);

        // At most 46 degrees. The endpoint tangents meet just outside the arc.
        double speed = config.motion == CinematicConfig.Motion.REDUCED ? .3 : 1;
        double angle = seconds * (random.nextBoolean() ? speed : -speed);
        Vec arm = eye.subtract(focus);
        Vec tangent = new Vec(-arm.z(), 0, arm.x());
        Vec control = eye.add(tangent.scale(Math.tan(Math.toRadians(angle) * .5)));
        return new Shot(Shot.Type.DRIFT, eye, control, focus.add(arm.rotateY(angle)), focus, focus, seconds);
    }

    /** A cut can reacquire a moving animal without a pan from its old position. */
    static Shot validate(Geometry world, Scene animal, Shot shot, PlayerFraming viewport) {
        var live = world.wildlifeTarget(animal, shot.start());
        if (live == null) return null;
        if (shot.type() == Shot.Type.DRIFT) {
            Vec focus = live.focus();
            shot = new Shot(shot.type(), shot.path(), focus, focus, shot.duration());
        }
        return fits(shot.sample(0), live, viewport) && world.valid(shot, shot.start(), live.center()) ? shot : null;
    }

    Vec follow(Vec focus, Vec target, long time) {
        if (!moving || time <= updated) return focus;
        // Exact critical damping for a stationary target between entity updates.
        // Session time excludes capture holds, so releasing one cannot jump the aim.
        double seconds = (time - updated) / 1e9;
        updated = time;
        double response = 6;
        Vec offset = focus.subtract(target);
        Vec change = velocity.add(offset.scale(response)).scale(seconds);
        double decay = Math.exp(-response * seconds);
        velocity = velocity.subtract(change.scale(response)).scale(decay);
        return target.add(offset.add(change).scale(decay));
    }

    static boolean fits(Pose view, Geometry.WildlifeTarget live, PlayerFraming viewport) {
        return viewport == null || viewport.lens().fits(view, live.center(), live.width() * .5, live.height() * .5, .95);
    }
}
