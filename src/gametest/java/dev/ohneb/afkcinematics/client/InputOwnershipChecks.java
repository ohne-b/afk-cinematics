package dev.ohneb.afkcinematics.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.ohneb.afkcinematics.mixin.input.KeyMappingAccess;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.screens.ChatScreen;

import static dev.ohneb.afkcinematics.client.TestSupport.*;

/** Exercises overlapping input sources in the survival world from InputSafetyGameTest. */
@SuppressWarnings("UnstableApiUsage")
final class InputOwnershipChecks {
    private InputOwnershipChecks() { }

    static void run(ClientGameTestContext context) {
        manual(context);
        sharedBindings(context);
        overlappingMouse(context, false);
        overlappingMouse(context, true);
        context.runOnClient(client -> AfkCinematics.stop());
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
