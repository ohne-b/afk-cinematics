package dev.ohneb.afkcinematics.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.ohneb.afkcinematics.core.input.InputState;
import dev.ohneb.afkcinematics.mixin.input.KeyMappingAccess;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
//? if >=1.21.9 {
import net.minecraft.client.gui.components.ChatComponent;
//?}
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.InBedChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.HitResult;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static dev.ohneb.afkcinematics.client.AfkCinematics.*;

/** Physical key ownership outlives a cinematic, a screen, and even a world change. */
public final class CinematicInput {
    private static final InputState INPUT = new InputState();
    private static final Set<InputConstants.Key> HELD_KEYS = new HashSet<>();
    private static final Map<KeyMapping, InputConstants.Key> HELD_BINDINGS = new HashMap<>();
    private static int restoring;
    private static InputConstants.Key fishingUse;
    private static boolean queuedWake;
    private static ActiveCinematic pendingChat;
    private static Screen retainedChat;
    private static boolean commandChat;

    private CinematicInput() { }

    static void resetHeld() {
        pendingChat = null;
        INPUT.resetHeld();
    }

    static void stopped() {
        pendingChat = null;
        queuedWake = false;
        cancelFishingUse();
    }

    static void openPendingChat(Minecraft client, boolean eligible) {
        if (pendingChat == null) return;
        boolean open = pendingChat == active() && client.isWindowActive() && screen() == null && eligible;
        pendingChat = null;
        if (!open) return;
        // Defer past charTyped so the opening key does not enter the new chat field.
        //? if >=26.2 {
        /*client.gui.openChatScreen(commandChat ? ChatComponent.ChatMethod.COMMAND : ChatComponent.ChatMethod.MESSAGE);
        *///?} else if >=1.21.9 {
        client.openChatScreen(commandChat ? ChatComponent.ChatMethod.COMMAND : ChatComponent.ChatMethod.MESSAGE);
        //?} else {
        /*((dev.ohneb.afkcinematics.mixin.input.ChatAccess)client).afkCinematics$chat(commandChat ? "/" : "");
        *///?}
    }

    static boolean busy(LocalPlayer player) {
        // A held controller action prevents idle entry. Chat can consume it during an existing view.
        if (!ownsCamera() && (!HELD_KEYS.isEmpty() || !HELD_BINDINGS.isEmpty())) return true;
        if (fishingUse == null ? INPUT.held() : INPUT.heldExcept(token(fishingUse))) return true;
        var options = Minecraft.getInstance().options;
        return movementInput(player) || options.keyUp.isDown() || options.keyDown.isDown()
            || options.keyLeft.isDown() || options.keyRight.isDown() || options.keyJump.isDown()
            || options.keyAttack.isDown() || options.keyUse.isDown() && !allowActivityUse() || options.keyDrop.isDown();
    }

    private static boolean canChat() {
        return active() != null && (active().manual || config().keepChat);
    }

    private static void cancelFishingUse() {
        if (fishingUse == null) return;
        INPUT.suppress(token(fishingUse));
        clearBindings(fishingUse);
        fishingUse = null;
    }

    static boolean bedScreen(Screen screen) {
        return screen != null && screen.getClass() == InBedChatScreen.class && store() != null
            && config().enabled && config().autoSleep;
    }

    private static boolean allowsChat(Screen screen) {
        if (screen instanceof InBedChatScreen) return bedScreen(screen);
        return !sleeping() && screen instanceof ChatScreen && canChat();
    }
    public static boolean chatting() { return allowsChat(screen()); }

    private static boolean toggleEnabled(KeyMapping binding) {
        var options = Minecraft.getInstance().options;
        //? if >=1.21.9 {
        if (binding == options.keyAttack) return options.toggleAttack().get();
        if (binding == options.keyUse) return options.toggleUse().get();
        //?}
        return binding == options.keyShift && options.toggleCrouch().get()
            || binding == options.keySprint && options.toggleSprint().get();
    }

    public static void screenChanged(Screen next) {
        observeSleep();
        retainedChat = allowsChat(next) ? next : null;
        if (next == null && !sleeping()) return;
        if (retainedChat == null) { stop(); return; }
        cancelFishingUse();
        INPUT.consumeHeld();
        // Preserve the source of each hold. A controller may never send a raw key release.
        for (var binding : Minecraft.getInstance().options.keyMappings) {
            if (!binding.isDown() || binding.isUnbound() || toggleEnabled(binding)) continue;
            var key = ((KeyMappingAccess)binding).afkCinematics$key();
            if (!suppressed(key)) HELD_BINDINGS.put(binding, key);
        }
        // Quarantine every shared mapping before vanilla restores physical key states.
        // The consumed keys are now known, so a single pass covers all their bindings.
        for (var binding : Minecraft.getInstance().options.keyMappings) {
            var access = (KeyMappingAccess)binding;
            var key = access.afkCinematics$key();
            if (INPUT.consumed(token(key)) || mappedHold(key)) clearBinding(access);
        }
    }

    public static boolean fabrishotKey(InputConstants.Key key) {
        for (KeyMapping binding : Minecraft.getInstance().options.keyMappings)
            if (binding.getName().equals("key.fabrishot.screenshot") && matches(binding, key)) return true;
        return false;
    }

    private static boolean release(InputConstants.Key key, long token) {
        recordInput();
        if (key.equals(fishingUse)) {
            if (!Minecraft.getInstance().isWindowActive()) { stop(); return true; }
            fishingUse = null;
        }
        // Focus loss can synthesize releases while the physical key is still held.
        if (!Minecraft.getInstance().isWindowActive() && (INPUT.suppressed(token) || manualControl())) {
            INPUT.suppress(token);
            clearBindings(key);
            return true;
        }
        if (INPUT.release(token)) clearBindings(key);
        // Vanilla would forward this physical release to KeyMapping.set(key, false).
        return mappedHold(key);
    }

    public static boolean handle(InputConstants.Key key, int action, boolean screenshot) {
        if (store() == null) return false;
        observeSleep();
        long token = token(key);
        if (action == InputConstants.RELEASE) return release(key, token);
        if (inRetainedChat()) return chatInput(key, action, screenshot);
        if (INPUT.consumed(token)) return true;
        if (screenshot && action == InputConstants.PRESS) {
            // Capture handlers read the event directly; shared bindings and repeats stay suppressed.
            if (ownsCamera()) INPUT.suppress(token);
            return false;
        }
        if (screenshot) return INPUT.suppressed(token);
        if (screen() == null && control(key, action)) return true;
        return gameplayInput(key);
    }

    // The view can end while this chat stays open. Its typed keys still belong to the screen.
    private static boolean inRetainedChat() { return retainedChat != null && screen() == retainedChat; }

    private static boolean chatInput(InputConstants.Key key, int action, boolean screenshot) {
        recordInput();
        long token = token(key);
        if (INPUT.suppressed(token) && !INPUT.consumed(token)) return true;
        consume(key);
        // Leave printable bindings, mouse clicks and screenshots to vanilla's bed screen.
        if (bedScreen(retainedChat) && !screenshot && matches(TOGGLE, key)
            && key.getName().matches("key[.]keyboard[.]f[0-9]{1,2}")) {
            if (action == InputConstants.PRESS) stop();
            return true;
        }
        return false;
    }

    private static boolean control(InputConstants.Key key, int action) {
        boolean toggle = matches(TOGGLE, key), settings = matches(SETTINGS, key);
        if (toggle || settings || matches(NEXT, key)) {
            consume(key);
            if (action != InputConstants.PRESS) return true;
            if (settings) openSettings();
            else if (!toggle) nextShot();
            else if (ownsCamera() || manualControl()) stop();
            else requestStart();
            return true;
        }
        if (!canChat()) return false;
        var options = Minecraft.getInstance().options;
        boolean chat = matches(options.keyChat, key);
        if (!chat && !matches(options.keyCommand, key)) return false;
        if (suppressed(key)) return true;
        consume(key);
        if (action == InputConstants.PRESS) {
            pendingChat = active();
            commandChat = !chat;
        }
        return true;
    }

    private static void consume(InputConstants.Key key) {
        INPUT.consume(token(key));
        clearBindings(key);
    }

    private static boolean gameplayInput(InputConstants.Key key) {
        boolean fishing = fishingUse(key);
        boolean suppressed = INPUT.press(token(key), mappedHold(key) || !fishing && wakesCamera(key));
        if (fishing && !suppressed) {
            fishingUse = key;
            recordInput();
            return false;
        }
        if (manualControl()) {
            recordInput();
            return suppressed;
        }
        stop();
        return suppressed;
    }

    public static boolean matches(KeyMapping mapping, InputConstants.Key key) {
        return ((KeyMappingAccess) mapping).afkCinematics$key().equals(key);
    }

    public static boolean suppressed(InputConstants.Key key) { return INPUT.suppressed(token(key)); }
    public static boolean retainsInput(InputConstants.Key key) { return suppressed(key) || key.equals(fishingUse) || manualControl() && INPUT.held(token(key)); }

    private static boolean movementBinding(InputConstants.Key key) {
        var options = Minecraft.getInstance().options;
        return matches(options.keyUp, key) || matches(options.keyDown, key) || matches(options.keyLeft, key)
            || matches(options.keyRight, key) || matches(options.keyJump, key) || matches(options.keyShift, key) || matches(options.keySprint, key);
    }

    private static boolean fishingUse(InputConstants.Key key) {
        var options = Minecraft.getInstance().options;
        return !manualControl() && matches(options.keyUse, key) && !matches(options.keyAttack, key)
            && !matches(options.keyDrop, key) && !movementBinding(key) && allowActivityUse();
    }

    private static boolean wakesCamera(InputConstants.Key key) {
        if (!ownsCamera() || manualControl()) return false;
        var options = Minecraft.getInstance().options;
        return matches(options.keyAttack, key) || matches(options.keyUse, key) || matches(options.keyDrop, key);
    }

    public static boolean allowActivityUse() {
        var client = Minecraft.getInstance();
        if (screen() != null || client.isPaused()) return false;
        if (manualControl()) return true;
        ActiveCinematic owner = active();
        if (owner == null || !owner.context.current(client) || !owner.sameCast()
            || client.hitResult == null || client.hitResult.getType() != HitResult.Type.MISS) return false;
        var player = owner.context.player;
        return player.getMainHandItem().is(Items.FISHING_ROD)
            || player.getMainHandItem().isEmpty() && player.getOffhandItem().is(Items.FISHING_ROD);
    }

    public static boolean allowActivityUse(Player actor, InteractionHand hand) {
        return actor == Minecraft.getInstance().player && allowActivityUse() && (manualControl() || actor.getItemInHand(hand).is(Items.FISHING_ROD));
    }

    private static void clearBindings(InputConstants.Key key) {
        for (KeyMapping binding : Minecraft.getInstance().options.keyMappings) {
            if (matches(binding, key)) clearBinding((KeyMappingAccess)binding);
        }
    }

    private static void clearBinding(KeyMappingAccess binding) {
        // A toggle may ignore setDown(false). Clearing owned state is not a controller release.
        binding.afkCinematics$down(false);
        binding.afkCinematics$clicks(0);
    }

    public static void blockInput(InputConstants.Key key) {
        if (chatting()) INPUT.consume(token(key));
        else INPUT.press(token(key), true);
        clearBindings(key);
        if (!chatting() && !manualControl()) stop();
    }

    public static void restoreBindings(Runnable action) {
        restoring++;
        try { action.run(); }
        finally { restoring--; }
    }

    // KeyMapping.set broadcasts to every binding. A direct setDown belongs to one binding,
    // even if it shares a key with another action or is rebound before its release.
    private static boolean mappedHold(InputConstants.Key key) {
        if (HELD_KEYS.contains(key)) return true;
        if (HELD_BINDINGS.isEmpty()) return false;
        for (var hold : HELD_BINDINGS.entrySet())
            if (hold.getValue().equals(key) || matches(hold.getKey(), key)) return true;
        return false;
    }

    private static boolean trustedRelease(boolean down) {
        return !down && restoring == 0 && Minecraft.getInstance().isWindowActive();
    }

    private static boolean claimMappedPress(InputConstants.Key key) {
        return restoring == 0 && (inRetainedChat() || wakesCamera(key) && !fishingUse(key));
    }

    public static boolean blockMappedKey(InputConstants.Key key, boolean down) {
        if (HELD_KEYS.contains(key)) {
            if (trustedRelease(down)) HELD_KEYS.remove(key);
            return true;
        }
        if (!down) return false;
        if (mappedHold(key)) return true;
        if (suppressed(key) || !claimMappedPress(key)) return false;
        HELD_KEYS.add(key);
        clearBindings(key);
        if (!inRetainedChat()) stop();
        return true;
    }

    public static boolean blockMappedBinding(KeyMapping binding, boolean down) {
        var access = (KeyMappingAccess)binding;
        var key = access.afkCinematics$key();
        if (HELD_BINDINGS.containsKey(binding)) {
            if (trustedRelease(down)) HELD_BINDINGS.remove(binding);
        } else if (!mappedHold(key) && !suppressed(key)) {
            if (!down || !claimMappedPress(key)) return false;
            HELD_BINDINGS.put(binding, key);
            clearBindings(key);
            if (!inRetainedChat()) stop();
        }
        clearBinding(access);
        return true;
    }

    public static boolean blockMappedClick(InputConstants.Key key) {
        if (suppressed(key) || mappedHold(key) || inRetainedChat()) return true;
        if (!wakesCamera(key) || fishingUse(key)) return false;
        // Cancel before vanilla fans a click out to all shared bindings. Wake once per dispatch
        // so repeated clicks in this burst cannot escape, even if another event ends the view.
        if (!chatting()) queuedWake = true;
        return true;
    }

    public static void dispatchMappedWake() {
        if (!ownsCamera() || manualControl()) return;
        // Keep a dispatch guard for integrations which modify the click counts directly.
        var options = Minecraft.getInstance().options;
        boolean wake = queuedWake;
        queuedWake = false;
        wake |= discardClicks(options.keyDrop);
        wake |= discardClicks(options.keyAttack);
        if (wake || !allowActivityUse()) wake |= discardClicks(options.keyUse);
        if (wake && !chatting()) stop();
    }

    private static boolean discardClicks(KeyMapping binding) {
        if (!binding.consumeClick()) return false;
        ((KeyMappingAccess)binding).afkCinematics$clicks(0);
        return true;
    }

    public static void blockAction(KeyMapping binding) {
        var key = ((KeyMappingAccess)binding).afkCinematics$key();
        if (INPUT.held(token(key))) INPUT.suppress(token(key));
        else if (binding.isDown() && !toggleEnabled(binding)) HELD_BINDINGS.put(binding, key);
        clearBindings(key);
        if (!chatting() && !manualControl()) stop();
    }

    private static long token(InputConstants.Key key) {
        return ((long)key.getType().ordinal() << 32) | (key.getValue() & 0xffffffffL);
    }

    public static void mouseMoved(double x, double y) {
        if (Minecraft.getInstance().isWindowActive() && Math.abs(x) + Math.abs(y) > 0.01) {
            recordInput();
            if (!chatting() && !allowsLook()) stop();
        }
    }

    public static void mouseScrolled() {
        recordInput();
        if (!chatting() && !manualControl()) stop();
    }

    private static boolean movementInput(LocalPlayer player) {
        var movement = player.input.getMoveVector();
        // Controller integrations need not produce keyboard callbacks.
        if (movement.x * movement.x + movement.y * movement.y > 0.0001) return true;
        //? if >=1.21.2 {
        return player.input.keyPresses.jump() || player.input.keyPresses.shift();
        //?} else {
        /*return player.input.jumping || player.input.shiftKeyDown;
        *///?}
    }
}
