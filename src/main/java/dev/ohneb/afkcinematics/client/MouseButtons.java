package dev.ohneb.afkcinematics.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Pairs physical presses with vanilla releases, even when Control-click changes the effective key. */
public final class MouseButtons {
    private static final class Press {
        final Set<InputConstants.Key> keys = new HashSet<>();
        boolean forwarded;
    }

    private final Map<Integer, Press> tracked = new HashMap<>();

    public boolean consume(int physical, int effective, int action) {
        InputConstants.Key key = InputConstants.Type.MOUSE.getOrCreate(effective);
        Press press = tracked.get(physical);
        if (action == InputConstants.RELEASE) return release(physical, key, press);
        if (press != null && !press.keys.contains(key)) {
            // A remap while held cannot inherit a screenshot exemption.
            CinematicInput.blockInput(key);
            press.keys.add(key);
            return true;
        }

        //? if >=26.2 {
        /*boolean screenshot = CinematicInput.matches(Minecraft.getInstance().options.keyScreenshot, key);
        *///?} else {
        boolean screenshot = false;
        //?}
        boolean blocked = CinematicInput.handle(key, action, screenshot);
        if (action == InputConstants.PRESS && (press != null || CinematicInput.retainsInput(key))) {
            if (press == null) {
                press = new Press();
                tracked.put(physical, press);
            }
            press.keys.add(key);
            if (!blocked) press.forwarded = true;
        }
        return blocked;
    }

    private boolean release(int physical, InputConstants.Key key, Press press) {
        if (press == null) return !held(key) && CinematicInput.handle(key, InputConstants.RELEASE, false);
        boolean trusted = Minecraft.getInstance().isWindowActive();
        if (trusted) tracked.remove(physical);
        for (var owned : press.keys) {
            if (!trusted || !held(owned)) CinematicInput.handle(owned, InputConstants.RELEASE, false);
        }
        // An inactive release may finish vanilla's touch, but cannot lift physical suppression.
        // An unmatched release would end a different button's drag or decrement its touch depth.
        boolean forwarded = press.forwarded;
        press.forwarded = false;
        return !forwarded;
    }

    private boolean held(InputConstants.Key key) {
        for (var press : tracked.values()) if (press.keys.contains(key)) return true;
        return false;
    }
}
