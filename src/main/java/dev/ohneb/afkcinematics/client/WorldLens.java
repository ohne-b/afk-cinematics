package dev.ohneb.afkcinematics.client;

import dev.ohneb.afkcinematics.mixin.camera.LensAccess;
import net.minecraft.client.Minecraft;

/** Bounds the interpolated world lens before the renderer has calculated this frame's FOV. */
final class WorldLens {
    private WorldLens() { }

    private static LensAccess modifiers(Minecraft client) {
        //? if >=26.2 {
        /*return (LensAccess) (Object) client.gameRenderer.mainCamera();
        *///?} else if >=26.1 {
        /*return (LensAccess) (Object) client.gameRenderer.getMainCamera();
        *///?} else {
        return (LensAccess) (Object) client.gameRenderer;
        //?}
    }

    static double widest(Minecraft client) {
        LensAccess lens = modifiers(client);
        double multiplier = Math.max(lens.afkCinematics$oldModifier(), lens.afkCinematics$modifier());
        return client.options.fov().get() * Math.max(1, multiplier);
    }

    static double narrowest(Minecraft client) {
        LensAccess lens = modifiers(client);
        double multiplier = Math.min(lens.afkCinematics$oldModifier(), lens.afkCinematics$modifier());
        // Vanilla can narrow the world lens further when the camera enters water.
        return client.options.fov().get() * Math.clamp(multiplier, .1, 1) * .85;
    }
}
