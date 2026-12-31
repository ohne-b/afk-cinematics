package dev.ohneb.afkcinematics.core.director;

import dev.ohneb.afkcinematics.core.Scene;
import dev.ohneb.afkcinematics.core.Shot;
import dev.ohneb.afkcinematics.core.Vec;
import dev.ohneb.afkcinematics.core.config.CinematicConfig;

import java.util.Random;

/** A slow arc keeps the animal at a nearly constant distance as the background moves. */
final class WildlifeShot {
    private WildlifeShot() { }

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
}
