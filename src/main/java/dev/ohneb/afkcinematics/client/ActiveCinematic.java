package dev.ohneb.afkcinematics.client;

import dev.ohneb.afkcinematics.core.Letterbox;
import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Projection;
import dev.ohneb.afkcinematics.core.Scene;
import dev.ohneb.afkcinematics.core.Vec;
import dev.ohneb.afkcinematics.core.config.CinematicConfig;
import dev.ohneb.afkcinematics.core.director.CinematicSession;
import dev.ohneb.afkcinematics.core.travel.MovingGeometry;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.FishingHook;
import net.minecraft.world.phys.Vec3;

import java.util.Random;

/** The lifetime of one take sequence, including changes of mount, movement and cast. */
final class ActiveCinematic {
    final PlayerContext context;
    final boolean manual;
    final CinematicSession session;
    final Letterbox bars = new Letterbox();
    final MovingGeometry rig;
    private final CinematicConfig config;
    private final Vec3 anchor;
    private final WorldGeometry world;
    private final PlayerContext.Bed bed;
    private Entity vehicle;
    private FishingHook hook;
    private Scene.Kind activity;
    private Vec bobber;
    private Camera appliedCamera;
    volatile CameraAudio audio;
    double course;

    ActiveCinematic(PlayerContext context, boolean manual, CinematicConfig config, Random random, long now) {
        this.context = context;
        this.manual = manual;
        this.config = config;
        anchor = context.player.position();
        Vec subject = context.subject(1);
        world = new WorldGeometry(context.world);
        bed = context.player.isSleeping() ? context.bed() : null;
        activity = bed != null ? Scene.Kind.SLEEP : context.activity(manual, Scene.Kind.PLAYER);
        vehicle = context.player.getVehicle();
        if (bed != null) {
            rig = null;
            session = new CinematicSession(bed.center(), context.vanillaPose, bed.facing().toYRot(), config, world, random, activity);
        } else if (activity == Scene.Kind.PLAYER) {
            rig = null;
            session = new CinematicSession(subject, context.vanillaPose, context.player.getYRot(), config, world, random);
        } else {
            rig = new MovingGeometry(world.forScene(null), subject, now, config.motion);
            rig.framing(activity, config.frontTravel);
            course = context.initialBearing();
            if (activity.travel() || manual) rig.course(course);
            if (fishing()) hook = context.lastCast = FishingActivity.hook(context.player, context.world);
            bobber = target(1, subject);
            session = new CinematicSession(Vec.ZERO, rig.local(context.vanillaPose), course, config, rig, random, activity, bobber);
        }
        tick(now);
    }

    boolean fishing() { return activity == Scene.Kind.FISHING; }
    boolean sleeping() { return bed != null; }
    boolean applied() { return appliedCamera != null; }

    boolean sameCast() {
        return hook != null && hook == context.liveCast(activity);
    }

    boolean finishedCast() {
        return !manual && hook != null && (context.player.fishing == null || hook.isRemoved());
    }

    boolean canMove() { return manual || activity.travel() || fishing() && context.player.isPassenger(); }

    boolean validActivity() {
        // Vanilla settles the sleeper onto the mattress after the bed pose first arrives.
        if (bed != null) return context.player.isSleeping() && bed.equals(context.bed())
            && context.player.position().distanceToSqr(Vec3.atCenterOf(bed.head())) <= .25;
        if (manual) return true;
        if (vehicle != context.player.getVehicle() || context.activity(false, activity) != activity
            || fishing() && !sameCast()) return false;
        // Passive bobbing is harmless within a small radius of the starting position.
        double limit = context.player.isInWater() ? 2 : .01;
        return canMove() || context.player.position().distanceToSqr(anchor) <= limit * limit;
    }

    private Vec target(float partial, Vec subject) {
        return hook == null ? null : rig.relative(FishingActivity.target(hook, partial, subject));
    }

    private void updateActivity() {
        if (rig == null || session.capturing()) return;
        if (manual) {
            Scene.Kind next = context.activity(true, activity);
            FishingHook cast = next == Scene.Kind.FISHING ? context.liveCast(activity) : null;
            Entity mount = context.player.getVehicle();
            if (next != activity || cast != hook || mount != vehicle) {
                activity = next;
                vehicle = mount;
                hook = cast;
                if (hook != null) {
                    context.lastCast = hook;
                    rig.holdCourse();
                }
                rig.framing(activity, config.frontTravel);
                session.activity(activity, target(1, context.subject(1)));
            }
        }
        if (activity.travel()) {
            course = context.bearing(course);
            rig.course(course);
        }
    }

    void tick(long now) {
        updateActivity();
        // The first tick after entry or mounting can already select a travel shot.
        if (rig != null) updateViewport(Minecraft.getInstance());
        if (activity.walking() && !session.capturing() && grounded()) rig.groundedAt(context.subject(1).y());
        session.tick(now);
    }

    private boolean grounded() {
        var mount = context.player.getVehicle();
        return mount == null ? context.player.onGround() : mount.onGround();
    }

    private void updateViewport(Minecraft client) {
        var window = client.getWindow();
        var player = context.player;
        var mount = player.getVehicle();
        double width = Math.max(player.getBbWidth(), mount == null ? 0 : mount.getBbWidth()) * Projection.PLAYER_WIDTH_FACTOR;
        double height = Math.max(player.getBbHeight() * Projection.PLAYER_HEIGHT_FACTOR,
            mount == null ? 0 : mount.getBbHeight() + .5);
        session.viewport(config.fieldOfView(WorldLens.narrowest(client)),
            (double)window.getWidth() / Math.max(1, window.getHeight()), config.letterbox, width, height);
    }

    boolean prepareFrame(Minecraft client, float delta, long now) {
        appliedCamera = null;
        // A hook or mount can disappear after planning and before this frame commits the shot.
        updateActivity();
        updateViewport(client);

        var player = context.player;
        float partial = context.world.tickRateManager().isEntityFrozen(player) ? 1 : delta;
        Vec subject = context.subject(partial);
        if (rig == null) {
            // Compose around the bed midpoint, but measure range from the sleeper at its head.
            world.renderedPlayer(subject);
            return true;
        }
        rig.framing(activity, config.frontTravel);
        if (!rig.follow(subject, now, session.capturing(), grounded())) return false;
        if (!session.capturing() && session.showing() && rig.needsReframe(activity)) session.handoffSoon(now);
        bobber = sameCast() ? target(partial, subject) : null;
        if (bobber != null) session.fishing(bobber);
        return true;
    }

    int cuts() { return rig == null ? session.take() : rig.cuts(); }

    Pose frame(Camera camera, long now) {
        Pose pose = session.frame(now);
        if (pose == null) return null;
        if (rig != null) {
            rig.style(session.type());
            Vec cast = session.fishingView() ? bobber : null;
            pose = rig.apply(pose, session.focus(), session.take(), session.capturing(), cast);
            if (pose == null) return null;
        }
        appliedCamera = camera;
        return pose;
    }

    void applied(Camera camera) {
        if (camera == appliedCamera) audio = CameraAudio.sample(camera, context.world);
    }

    double fieldOfView(Camera camera, double normal) {
        if (camera != appliedCamera) return normal;
        double result = normal + (config.fieldOfView(normal) - normal) * session.lensStrength();
        if (rig != null) rig.worldLens(result);
        return result;
    }
}
