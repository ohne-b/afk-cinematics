package dev.ohneb.afkcinematics.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.ohneb.afkcinematics.mixin.input.KeyMappingAccess;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.world.item.Items;

import static dev.ohneb.afkcinematics.client.TestSupport.*;

/** Exercises overlapping input sources in the survival world from InputSafetyGameTest. */
@SuppressWarnings("UnstableApiUsage")
final class InputOwnershipChecks {
    private InputOwnershipChecks() { }

    static void run(ClientGameTestContext context) {
        inventoryClicks(context);
        preexistingMovement(context);
        restoredMovement(context, false);
        restoredMovement(context, true);
        regainedFocus(context);
        sharedBindings(context);
        overlappingMouse(context, false);
        overlappingMouse(context, true);
        heldToggles(context);
        context.runOnClient(client -> AfkCinematics.stop());
    }

    private static void inventoryClicks(ClientGameTestContext context) {
        // Let vanilla dispatch a click-only controller tap, then a press and click.
        start(context);
        context.runOnClient(client -> KeyMapping.click(keyboardKey(InputConstants.KEY_2)));
        context.waitFor(client -> client.player.getMainHandItem().isEmpty(), 40);
        context.runOnClient(client -> require(!AfkCinematics.ownsCamera(), "A controller hotbar tap left AFK running"));

        start(context);
        var first = keyboardKey(InputConstants.KEY_1);
        context.runOnClient(client -> {
            KeyMapping.set(first, true);
            KeyMapping.click(first);
        });
        context.waitFor(client -> client.player.getMainHandItem().is(Items.SNOWBALL), 40);
        context.runOnClient(client -> {
            KeyMapping.set(first, false);
            require(!AfkCinematics.ownsCamera(), "A controller hotbar press left AFK running");
        });

        for (boolean keepControl : new boolean[]{false, true}) {
            if (keepControl) manual(context);
            else start(context);
            context.runOnClient(client -> {
                var swap = client.options.keySwapOffhand;
                KeyMapping.click(((KeyMappingAccess)swap).afkCinematics$key());
                MappedInput.dispatchWake();
                require(AfkCinematics.ownsCamera() == keepControl, "Offhand swap used the wrong camera at dispatch");
                require(swap.consumeClick() && !swap.consumeClick(), "Offhand swap did not reach vanilla exactly once");
                AfkCinematics.stop();
            });
        }
    }

    private static void preexistingMovement(ClientGameTestContext context) {
        var back = keyboardKey(InputConstants.KEY_S);
        context.runOnClient(client -> {
            AfkCinematics.stop();
            client.options.keyUp.setDown(true);
            KeyMapping.set(back, true);
        });
        manual(context);
        openChat(context);
        closeChat(context);
        context.runOnClient(client -> {
            require(!client.options.keyUp.isDown() && !client.options.keyDown.isDown(),
                "Chat restored controller movement held before manual startup");
            client.options.keyUp.setDown(false);
            KeyMapping.set(back, false);
            client.options.keyUp.setDown(true);
            KeyMapping.set(back, true);
            require(client.options.keyUp.isDown() && client.options.keyDown.isDown(),
                "Manual startup lost the source of a controller hold");
            client.options.keyUp.setDown(false);
            KeyMapping.set(back, false);
            AfkCinematics.stop();
        });
    }

    private static void restoredMovement(ClientGameTestContext context, boolean controllerHeld) {
        int forward = InputConstants.KEY_W;
        try {
            context.runOnClient(client -> {
                AfkCinematics.stop();
                CinematicInput.resetHeld();
                heldKey = forward;
                KeyMapping.setAll();
                require(client.options.keyUp.isDown(), "Vanilla did not restore the physically held key");
            });
            manual(context);
            if (controllerHeld) context.runOnClient(client -> client.options.keyUp.setDown(true));
            openChat(context);
            if (controllerHeld) context.runOnClient(client -> client.options.keyUp.setDown(false));
            closeChat(context);
            context.runOnClient(client -> {
                KeyMapping.setAll();
                require(!client.options.keyUp.isDown(), "A restored movement key leaked through chat");
                heldKey = -1;
            });
            key(context, forward, InputConstants.RELEASE);
            key(context, forward, InputConstants.PRESS);
            context.runOnClient(client -> require(client.options.keyUp.isDown(),
                "A physical release did not clear the restored key's hold"));
        } finally {
            context.runOnClient(client -> heldKey = -1);
            key(context, forward, InputConstants.RELEASE);
        }
    }

    private static void regainedFocus(ClientGameTestContext context) {
        int forward = InputConstants.KEY_W;
        var back = keyboardKey(InputConstants.KEY_S);
        try {
            context.runOnClient(client -> {
                AfkCinematics.stop();
                focused = false;
            });
            context.waitTicks(2);
            context.runOnClient(client -> {
                focused = true;
                heldKey = forward;
                KeyMapping.setAll();
                KeyMapping.set(back, true);
                require(client.options.keyUp.isDown() && client.options.keyDown.isDown(),
                    "Focus restoration did not apply both input sources");
            });
            context.waitTicks(2);
            context.runOnClient(client -> client.options.keyUp.setDown(true));
            manual(context);
            openChat(context);
            context.runOnClient(client -> client.options.keyUp.setDown(false));
            closeChat(context);
            context.runOnClient(client -> {
                KeyMapping.setAll();
                require(!client.options.keyUp.isDown(), "Refocus forgot the physical hold behind controller Forward");
                KeyMapping.set(back, false);
                KeyMapping.set(back, true);
                require(client.options.keyDown.isDown(), "Refocus treated controller Back as a physical hold");
            });
        } finally {
            context.runOnClient(client -> {
                focused = true;
                heldKey = -1;
                KeyMapping.set(back, false);
            });
            key(context, forward, InputConstants.RELEASE);
        }
    }

    private static void heldToggles(ClientGameTestContext context) {
        boolean crouch = context.computeOnClient(client -> client.options.toggleCrouch().get());
        boolean attack = context.computeOnClient(client -> client.options.toggleAttack().get());
        var old = context.computeOnClient(client -> ((KeyMappingAccess)client.options.keyAttack).afkCinematics$key());
        try {
            context.runOnClient(client -> {
                client.options.toggleCrouch().set(true);
                client.options.toggleAttack().set(true);
                client.options.keyAttack.setKey(keyboardKey(InputConstants.KEY_R));
                KeyMapping.resetMapping();
                KeyMapping.resetToggleKeys();
                client.options.keyShift.setDown(true);
                client.options.keyAttack.setDown(true);
                require(client.options.keyShift.isDown() && client.options.keyAttack.isDown(),
                    "Controller toggles did not latch");
            });
            openChat(context);
            closeChat(context);
            context.runOnClient(client -> {
                for (var binding : new KeyMapping[]{client.options.keyShift, client.options.keyAttack}) {
                    require(!binding.isDown(), "Chat restored held " + binding.getName());
                    binding.setDown(true);
                    require(!binding.isDown(), "Chat let a held repeat through for " + binding.getName());
                    binding.setDown(false);
                    binding.setDown(true);
                    require(binding.isDown(), "Chat swallowed a fresh press for " + binding.getName());
                    binding.setDown(false);
                }
                KeyMapping.resetToggleKeys();
            });
        } finally {
            context.runOnClient(client -> {
                KeyMapping.resetToggleKeys();
                client.options.toggleCrouch().set(crouch);
                client.options.toggleAttack().set(attack);
                client.options.keyAttack.setKey(old);
                KeyMapping.resetMapping();
            });
        }
    }

    private static void sharedBindings(ClientGameTestContext context) {
        var old = context.computeOnClient(client -> ((KeyMappingAccess)client.options.keyUse).afkCinematics$key());
        var drop = keyboardKey(InputConstants.KEY_Q);
        try {
            context.runOnClient(client -> {
                client.options.keyUse.setKey(drop);
                KeyMapping.resetMapping();
            });
            openChat(context);
            context.runOnClient(client -> {
                client.options.keyUse.setDown(true);
                client.options.keyDrop.setDown(true);
            });
            closeChat(context);
            context.runOnClient(client -> {
                client.options.keyUse.setDown(false);
                KeyMapping.click(drop);
                require(!client.options.keyDrop.consumeClick() && !client.options.keyUse.consumeClick(),
                    "Releasing one shared binding forgot the other controller hold");
                client.options.keyDrop.setDown(false);
                KeyMapping.click(drop);
                require(client.options.keyDrop.consumeClick() && client.options.keyUse.consumeClick(),
                    "Releasing both shared bindings did not restore fresh clicks");
            });
        } finally {
            context.runOnClient(client -> {
                client.options.keyUse.setKey(old);
                KeyMapping.resetMapping();
            });
        }
    }

    private static void overlappingMouse(ClientGameTestContext context, boolean broadcast) {
        int right = InputConstants.MOUSE_BUTTON_RIGHT;
        var use = InputConstants.Type.MOUSE.getOrCreate(right);
        openChat(context);
        context.runOnClient(client -> {
            if (broadcast) KeyMapping.set(use, true);
            else client.options.keyUse.setDown(true);
        });
        mouse(context, right, InputConstants.PRESS);
        closeChat(context);
        mouse(context, right, InputConstants.RELEASE);
        context.runOnClient(client -> {
            KeyMapping.click(use);
            require(!client.options.keyUse.consumeClick(), "Mouse release cleared the controller's Use hold");
            if (broadcast) KeyMapping.set(use, false);
            else client.options.keyUse.setDown(false);
            KeyMapping.click(use);
            require(client.options.keyUse.consumeClick(), "Controller release did not restore Use");
        });
    }

    private static void openChat(ClientGameTestContext context) {
        key(context, InputConstants.KEY_T, InputConstants.PRESS);
        key(context, InputConstants.KEY_T, InputConstants.RELEASE);
        context.waitFor(client -> AfkCinematics.screen() instanceof ChatScreen, 10);
    }

    private static void closeChat(ClientGameTestContext context) {
        key(context, InputConstants.KEY_ESCAPE, InputConstants.PRESS);
        key(context, InputConstants.KEY_ESCAPE, InputConstants.RELEASE);
        context.runOnClient(client -> require(AfkCinematics.screen() == null && AfkCinematics.manualControl(),
            "Chat did not return to the manual view"));
    }
}
