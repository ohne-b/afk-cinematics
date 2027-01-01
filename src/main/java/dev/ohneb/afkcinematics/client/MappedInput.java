package dev.ohneb.afkcinematics.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.ohneb.afkcinematics.mixin.input.KeyMappingAccess;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static dev.ohneb.afkcinematics.client.AfkCinematics.manualControl;
import static dev.ohneb.afkcinematics.client.AfkCinematics.ownsCamera;
import static dev.ohneb.afkcinematics.client.AfkCinematics.stop;
import static dev.ohneb.afkcinematics.client.CinematicInput.allowActivityUse;
import static dev.ohneb.afkcinematics.client.CinematicInput.chatting;
import static dev.ohneb.afkcinematics.client.CinematicInput.gameplayKey;
import static dev.ohneb.afkcinematics.client.CinematicInput.inRetainedChat;
import static dev.ohneb.afkcinematics.client.CinematicInput.mappedWake;
import static dev.ohneb.afkcinematics.client.CinematicInput.matches;
import static dev.ohneb.afkcinematics.client.CinematicInput.suppressed;

/** Controllers can press a key, change one binding directly or enqueue a click.
 * Only the source of a held action can release it, including across world changes. */
public final class MappedInput {
    private static final Set<InputConstants.Key> HELD_KEYS = new HashSet<>();
    private static final Map<KeyMapping, InputConstants.Key> HELD_BINDINGS = new HashMap<>();
    private static final Set<InputConstants.Key> PRESSED_KEYS = new HashSet<>();
    private static final Map<KeyMapping, InputConstants.Key> PRESSED_BINDINGS = new HashMap<>();
    private static InputConstants.Key fishingUse;
    private static int vanillaUpdates;
    private static boolean queuedWake;

    private MappedInput() { }

    static boolean busy() { return !HELD_KEYS.isEmpty() || !HELD_BINDINGS.isEmpty(); }

    static void resetObserved() {
        cancelFishingUse();
        PRESSED_KEYS.clear();
        PRESSED_BINDINGS.clear();
    }

    static void stopped() {
        cancelFishingUse();
        queuedWake = false;
        // Manual startup and bed entry both stop the old view while gameplay controls can be held.
        if (!PRESSED_KEYS.isEmpty()) PRESSED_KEYS.removeIf(key -> !gameplayKey(key));
        if (!PRESSED_BINDINGS.isEmpty()) PRESSED_BINDINGS.values().removeIf(key -> !gameplayKey(key));
    }

    // Keep only observed controller presses. A toggle's logical state outlives its release.
    static void consumeObserved() {
        HELD_KEYS.addAll(PRESSED_KEYS);
        HELD_BINDINGS.putAll(PRESSED_BINDINGS);
        resetObserved();
    }

    static void hold(KeyMapping binding, InputConstants.Key key) {
        HELD_BINDINGS.put(binding, key);
    }

    // A rod press can lose permission before dispatch. Preserve each real source until
    // its own release, without manufacturing a direct binding hold for a broadcast.
    static boolean suppressObserved(KeyMapping binding, InputConstants.Key key) {
        boolean broadcast = PRESSED_KEYS.remove(key);
        if (broadcast) HELD_KEYS.add(key);
        var direct = PRESSED_BINDINGS.remove(binding);
        if (direct != null) hold(binding, direct);
        return broadcast || direct != null;
    }

    private static void cancelFishingUse() {
        if (fishingUse == null) return;
        var use = Minecraft.getInstance().options.keyUse;
        suppressObserved(use, fishingUse);
        clearBindings(fishingUse);
        if (!matches(use, fishingUse)) clearBinding((KeyMappingAccess)use);
        fishingUse = null;
    }

    // A reset, a physical event and the setters called by a broadcast are not new controller events.
    public static void vanillaUpdate(Runnable action) {
        vanillaUpdates++;
        try { action.run(); }
        finally { vanillaUpdates--; }
    }

    // KeyMapping.set broadcasts to every binding. A direct setDown belongs to one binding,
    // even if it shares a key with another action or is rebound before its release.
    static boolean held(InputConstants.Key key) {
        if (HELD_KEYS.contains(key)) return true;
        if (HELD_BINDINGS.isEmpty()) return false;
        for (var hold : HELD_BINDINGS.entrySet())
            if (hold.getValue().equals(key) || matches(hold.getKey(), key)) return true;
        return false;
    }

    private static boolean trustedRelease(boolean down) {
        return !down && vanillaUpdates == 0 && Minecraft.getInstance().isWindowActive();
    }

    private static boolean claimMappedPress(InputConstants.Key key) {
        return vanillaUpdates == 0 && (inRetainedChat() || held(key) || !suppressed(key) && mappedWake(key));
    }

    private static boolean observePress(InputConstants.Key key, boolean down) {
        if (!down || vanillaUpdates != 0 || suppressed(key)) return false;
        boolean gameplay = gameplayKey(key);
        if (ownsCamera() && CinematicInput.fishingUse(key)) fishingUse = key;
        else if (gameplay) gameplayPressed();
        return gameplay || ownsCamera() || manualControl();
    }

    private static void gameplayPressed() {
        AfkCinematics.recordInput();
        if (ownsCamera() && !manualControl() && !chatting()) queuedWake = true;
    }

    private static void blockPress(InputConstants.Key key) {
        clearBindings(key);
        if (!inRetainedChat() && mappedWake(key)) stop();
    }

    public static boolean blockKey(InputConstants.Key key, boolean down) {
        boolean release = trustedRelease(down);
        if (release) PRESSED_KEYS.remove(key);
        if (HELD_KEYS.contains(key)) {
            if (release) HELD_KEYS.remove(key);
            return true;
        }
        if (!down || !claimMappedPress(key)) {
            if (observePress(key, down)) PRESSED_KEYS.add(key);
            return held(key);
        }
        HELD_KEYS.add(key);
        blockPress(key);
        return true;
    }

    public static boolean blockBinding(KeyMapping binding, boolean down) {
        var access = (KeyMappingAccess)binding;
        var key = access.afkCinematics$key();
        boolean release = trustedRelease(down);
        if (release) PRESSED_BINDINGS.remove(binding);
        if (HELD_BINDINGS.containsKey(binding)) {
            if (release) HELD_BINDINGS.remove(binding);
        } else if (down && claimMappedPress(key)) {
            hold(binding, key);
            blockPress(key);
        } else if (!held(key) && !suppressed(key)) {
            if (observePress(key, down)) PRESSED_BINDINGS.put(binding, key);
            return false;
        }
        clearBinding(access);
        return true;
    }

    public static boolean blockClick(InputConstants.Key key) {
        if (suppressed(key) || held(key) || inRetainedChat()) return true;
        // Wake before vanilla dispatches the burst. Movement and inventory clicks still
        // belong to vanilla. Attack, Use and Drop must be blocked before shared bindings fan out.
        boolean block = mappedWake(key);
        if (block || gameplayKey(key) && !CinematicInput.fishingUse(key)) gameplayPressed();
        return block;
    }

    public static void dispatchWake() {
        if (!ownsCamera() || manualControl()) return;
        // Keep a dispatch guard for integrations which modify the click counts directly.
        var options = Minecraft.getInstance().options;
        boolean wake = queuedWake;
        queuedWake = false;
        wake |= discardClicks(options.keyDrop);
        wake |= discardClicks(options.keyAttack);
        if (wake || !allowActivityUse()) {
            wake |= discardClicks(options.keyUse);
            wake |= fishingUse != null && options.keyUse.isDown();
        }
        if (wake && !chatting()) stop();
    }

    private static boolean discardClicks(KeyMapping binding) {
        if (!binding.consumeClick()) return false;
        ((KeyMappingAccess)binding).afkCinematics$clicks(0);
        return true;
    }

    static void clearBindings(InputConstants.Key key) {
        for (KeyMapping binding : Minecraft.getInstance().options.keyMappings) {
            if (matches(binding, key)) clearBinding((KeyMappingAccess)binding);
        }
    }

    static void clearBinding(KeyMappingAccess binding) {
        // A toggle may ignore setDown(false). Clearing owned state is not a controller release.
        binding.afkCinematics$down(false);
        binding.afkCinematics$clicks(0);
    }
}
