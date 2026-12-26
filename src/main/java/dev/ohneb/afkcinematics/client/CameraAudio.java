package dev.ohneb.afkcinematics.client;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.FogType;
import net.minecraft.world.phys.Vec3;

/** Immutable audio state sampled only after the world camera has been positioned. */
public record CameraAudio(Vec3 position, FluidState fluid, boolean submerged, boolean underwater) {
    static CameraAudio sample(Camera camera, ClientLevel world) {
        //? if >=1.21.11 {
        Vec3 position = camera.position();
        //?} else {
        /*Vec3 position = camera.getPosition();
        *///?}
        BlockPos block = BlockPos.containing(position);
        FluidState fluid = world.getFluidState(block);
        //? if >=26.3 {
        /*double surface = block.getY() + fluid.getHeightForCamera(world, block);
        *///?} else {
        double surface = block.getY() + fluid.getHeight(world, block);
        //?}
        return new CameraAudio(position, fluid, position.y < surface, camera.getFluidInCamera() == FogType.WATER);
    }

    private static CameraAudio current(Player source) {
        ActiveCinematic active = AfkCinematics.active();
        return active != null && active.context.player == source && active.context.current(Minecraft.getInstance())
            ? active.audio : null;
    }

    public static boolean active(Player source) { return current(source) != null; }

    public static boolean underwater(Player source, boolean normal) {
        CameraAudio audio = current(source);
        return audio == null ? normal : audio.underwater;
    }

    public static Vec3 ambientPosition(Player source) {
        CameraAudio audio = current(source);
        return audio == null ? source.getEyePosition() : audio.position;
    }

    public static boolean ambientFluid(Player source, TagKey<Fluid> tag) {
        CameraAudio audio = current(source);
        return audio == null ? source.isEyeInFluid(tag) : audio.submerged && audio.fluid.is(tag);
    }
}
