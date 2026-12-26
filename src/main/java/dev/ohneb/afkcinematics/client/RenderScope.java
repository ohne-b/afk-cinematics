package dev.ohneb.afkcinematics.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;

/** The renderer sees the cinematic perspective and HUD. Input always sees the player's options. */
public final class RenderScope {
    private static boolean rendering;
    //? if <26.2 {
    private static Options owner;
    private static boolean hidden;
    private static int depth;
    //?}

    private RenderScope() { }

    public static boolean rendering() { return rendering; }

    /** The first pose can be applied or rejected partway through a render pass. */
    static void cameraChanged() {
        //? if <26.2 {
        if (rendering) owner.hideGui = hidden || AfkCinematics.hideHud();
        //?}
    }

    public static void render(Runnable action) {
        if (!AfkCinematics.ownsCamera() && !rendering) { action.run(); return; }
        scope(true, action);
    }

    public static void input(Runnable action) {
        if (!rendering) { action.run(); return; }
        scope(false, action);
    }

    private static void scope(boolean render, Runnable action) {
        boolean previous = rendering;
        //? if <26.2 {
        if (owner == null) owner = Minecraft.getInstance().options;
        if (!previous) hidden = owner.hideGui;
        depth++;
        owner.hideGui = hidden || render && AfkCinematics.hideHud();
        //?}
        rendering = render;
        try {
            action.run();
        } finally {
            rendering = previous;
            //? if <26.2 {
            // Reentrant F1 input updates the real value, including across nested renders.
            if (!render) hidden = owner.hideGui;
            depth--;
            owner.hideGui = hidden || depth > 0 && rendering && AfkCinematics.hideHud();
            if (depth == 0) owner = null;
            //?}
        }
    }
}
