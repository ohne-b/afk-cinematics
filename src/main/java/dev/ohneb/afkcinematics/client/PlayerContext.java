package dev.ohneb.afkcinematics.client;

import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Projection;
import dev.ohneb.afkcinematics.core.Scene;
import dev.ohneb.afkcinematics.core.Vec;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.FishingHook;
//? if >=1.21.11 {
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
//?} else if >=1.21.2 {
/*import net.minecraft.world.entity.vehicle.AbstractBoat;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
*///?} else {
/*import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
*///?}
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.phys.Vec3;

/** Observations that survive a stop, but never a player, level or connection change. */
final class PlayerContext {
    final LocalPlayer player;
    final ClientLevel world;
    private final ClientPacketListener connection;
    private Vec3 position, vehiclePosition;
    private Entity vehicle;
    private float yaw, pitch;
    private double carriedYaw;
    private Vec3 motion = Vec3.ZERO;
    FishingHook lastCast;
    Pose vanillaPose;
    private boolean sleeping;
    int sleepWait;

    PlayerContext(Minecraft client) {
        player = client.player;
        world = client.level;
        connection = client.getConnection();
        sleeping = player.isSleeping();
        rememberPose();
    }

    boolean sleepChanged() {
        if (sleeping == player.isSleeping()) return false;
        sleeping = player.isSleeping();
        return true;
    }

    record Bed(BlockPos head, Direction facing) {
        Vec center() {
            return new Vec(head.getX() + .5 - facing.getStepX() * .5, head.getY() + .8,
                head.getZ() + .5 - facing.getStepZ() * .5);
        }
    }

    Bed bed() {
        var head = player.getSleepingPos().orElse(null);
        if (head == null || !world.getChunkSource().hasChunk(head.getX() >> 4, head.getZ() >> 4)) return null;
        var state = world.getBlockState(head);
        return state.getBlock() instanceof BedBlock ? new Bed(head, state.getValue(BedBlock.FACING)) : null;
    }

    boolean current(Minecraft client) {
        return client.player == player && client.level == world && client.getConnection() == connection;
    }

    void passengerTurn(Entity passenger, double degrees) {
        if (passenger == player) carriedYaw += Math.IEEEremainder(degrees, 360);
    }

    private void rememberPose() {
        position = player.position();
        yaw = player.getYRot();
        pitch = player.getXRot();
        carriedYaw = 0;
        vehicle = player.getVehicle();
        vehiclePosition = vehicle == null ? null : vehicle.position();
    }

    boolean observe(boolean allowMotion, boolean allowLook) {
        // Vehicle interpolation can move the passenger without setting its velocity.
        Vec3 displacement = player.position().subtract(position);
        motion = vehicle != null && vehicle == player.getVehicle()
            ? vehicle.position().subtract(vehiclePosition) : displacement;
        boolean turned = Math.abs(Math.IEEEremainder(player.getYRot() - yaw - carriedYaw, 360)) > .001
            || Math.abs(player.getXRot() - pitch) > .001;
        double tolerance = player.isInWater() ? .12 : .01;
        double distance = displacement.lengthSqr();
        rememberPose();
        return distance <= 256 && (allowMotion || distance <= tolerance * tolerance) && (allowLook || !turned);
    }

    double bearing(double previous) {
        return motion.horizontalDistanceSqr() > .0025 ? Math.toDegrees(Math.atan2(-motion.x, motion.z)) : previous;
    }

    double initialBearing() {
        Entity mount = player.getVehicle();
        return bearing(mount == null || mount instanceof AbstractMinecart ? player.getYRot() : mount.getYRot());
    }

    Vec subject(float partial) {
        return new Vec(player.xOld + (player.getX() - player.xOld) * partial,
            player.yOld + (player.getY() - player.yOld) * partial + player.getBbHeight() * Projection.PLAYER_ANCHOR,
            player.zOld + (player.getZ() - player.zOld) * partial);
    }

    FishingHook liveCast(Scene.Kind previous) {
        return FishingActivity.hook(player, world, previous == Scene.Kind.FISHING ? lastCast : null);
    }

    Scene.Kind activity(boolean manual, Scene.Kind previous) {
        boolean flying = player.isFallFlying() || player.getAbilities().flying;
        if (!flying && liveCast(previous) != null) return Scene.Kind.FISHING;
        Entity mount = player.getVehicle();
        //? if >=1.21.2 {
        if (mount instanceof AbstractBoat) return Scene.Kind.BOAT;
        //?} else {
        /*if (mount instanceof Boat) return Scene.Kind.BOAT;
        *///?}
        if (mount instanceof AbstractMinecart) return Scene.Kind.MINECART;
        if (mount != null) return Scene.Kind.RIDE;
        if (flying) return Scene.Kind.FLIGHT;
        if (!manual) return Scene.Kind.PLAYER;
        // Keep surface hops in the same take until the player lands.
        return player.isInWater() || previous == Scene.Kind.SWIM && !player.onGround()
            ? Scene.Kind.SWIM : Scene.Kind.FOLLOW;
    }

    void dismissCast() {
        var hook = player.fishing;
        if (hook != null && !hook.isRemoved() && hook.getPlayerOwner() == player && hook.level() == world)
            lastCast = hook;
    }
}
