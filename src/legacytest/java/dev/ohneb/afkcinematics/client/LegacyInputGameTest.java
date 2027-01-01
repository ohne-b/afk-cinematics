package dev.ohneb.afkcinematics.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.ohneb.afkcinematics.mixin.input.KeyMappingAccess;
import dev.ohneb.afkcinematics.testmixin.LegacyKeyboardInvoker;
import dev.ohneb.afkcinematics.testmixin.LegacyMouseInvoker;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import org.lwjgl.glfw.GLFW;

@SuppressWarnings("UnstableApiUsage")
public final class LegacyInputGameTest implements FabricClientGameTest {
    public static Boolean focused;

    @Override public void runTest(ClientGameTestContext context) {
        boolean touchscreen = context.computeOnClient(client -> client.options.touchscreen().get());
        context.runOnClient(client -> {
            focused = true;
            client.options.pauseOnLostFocus = false;
            AfkCinematics.config().enabled = true;
            AfkCinematics.config().automatic = false;
            AfkCinematics.config().unfocused = true;
        });
        try (var world = context.worldBuilder().create()) {
            world.getServer().runOnServer(server -> {
                server.setDifficulty(Difficulty.PEACEFUL, true);
                var player = server.getPlayerList().getPlayers().getFirst();
                player.setGameMode(GameType.SURVIVAL);
                BlockPos floor = player.blockPosition().below();
                for (BlockPos pos : BlockPos.betweenClosed(floor.offset(-9, 0, -9), floor.offset(9, 6, 9)))
                    player.level().setBlockAndUpdate(pos, (pos.getY() == floor.getY() ? Blocks.STONE : Blocks.AIR).defaultBlockState());
                player.teleportTo(floor.getX() + 0.5, floor.getY() + 1, floor.getZ() + 0.5);
                player.getInventory().clearContent();
                player.getInventory().setItem(0, new ItemStack(Items.EMERALD, 32));
                player.inventoryMenu.broadcastFullState();
            });
            context.waitFor(client -> client.player.onGround() && client.player.getInventory().countItem(Items.EMERALD) == 32);
            context.waitTicks(20);
            mappedToggle(context);
            mouseToggle(context);
            start(context);
            context.runOnClient(client -> client.options.touchscreen().set(true));
            button(context, InputConstants.MOUSE_BUTTON_LEFT, InputConstants.PRESS);
            button(context, InputConstants.MOUSE_BUTTON_RIGHT, InputConstants.PRESS);
            button(context, InputConstants.MOUSE_BUTTON_LEFT, InputConstants.RELEASE);
            context.runOnClient(client -> {
                var mouse = (LegacyMouseInvoker)client.mouseHandler;
                mouse.press(AfkCinematics.window(), InputConstants.MOUSE_BUTTON_MIDDLE, InputConstants.PRESS, 0);
                require(!client.options.keyPickItem.isDown() && !client.options.keyPickItem.consumeClick(),
                    "A blocked LEFT release ended the accepted RIGHT touch");
                mouse.press(AfkCinematics.window(), InputConstants.MOUSE_BUTTON_MIDDLE, InputConstants.RELEASE, 0);
            });
            button(context, InputConstants.MOUSE_BUTTON_RIGHT, InputConstants.RELEASE);
            context.runOnClient(client -> {
                require(!CinematicInput.suppressed(InputConstants.Type.MOUSE.getOrCreate(InputConstants.MOUSE_BUTTON_LEFT)),
                    "Touchscreen filtering lost the overlapping LEFT release");
                require(!client.options.keyAttack.isDown() && !client.options.keyAttack.consumeClick(), "Touchscreen release left Attack active");
                require(!client.options.keyUse.isDown(), "Touchscreen release left Use active");
            });
            start(context);
            world.getServer().runOnServer(server -> {
                var player = server.getPlayerList().getPlayers().getFirst();
                require(player.getInventory().countItem(Items.EMERALD) == 32, "Mouse wake changed inventory");
                require(player.level().getEntitiesOfClass(ItemEntity.class, player.getBoundingBox().inflate(12)).isEmpty(),
                    "Mouse wake dropped items");
            });
            LegacyScreenshotProbe.run(context);
        } finally {
            context.runOnClient(client -> {
                AfkCinematics.stop();
                client.options.touchscreen().set(touchscreen);
                focused = null;
            });
        }
    }

    private static void mappedToggle(ClientGameTestContext context) {
        start(context);
        context.runOnClient(client -> {
            var crouch = client.options.keyShift;
            var previous = ((KeyMappingAccess)crouch).afkCinematics$key();
            boolean toggle = client.options.toggleCrouch().get();
            try {
                client.options.toggleCrouch().set(true);
                crouch.setKey(((KeyMappingAccess)client.options.keyDrop).afkCinematics$key());
                KeyMapping.resetMapping();
                crouch.setDown(true);
                require(!AfkCinematics.ownsCamera() && !crouch.isDown(), "Shared Drop did not suppress the toggle");
                crouch.setDown(false);
                crouch.setDown(true);
                require(crouch.isDown(), "Legacy toggle release did not restore controller input");
                crouch.setDown(false);
                require(crouch.isDown(), "Releasing the controller cleared a latched toggle");
            } finally {
                KeyMapping.resetToggleKeys();
                client.options.toggleCrouch().set(toggle);
                crouch.setKey(previous);
                KeyMapping.resetMapping();
            }
        });
    }

    private static void mouseToggle(ClientGameTestContext context) {
        int side = GLFW.GLFW_MOUSE_BUTTON_4;
        var oldKey = context.computeOnClient(client -> ((KeyMappingAccess)client.options.keyShift).afkCinematics$key());
        boolean oldToggle = context.computeOnClient(client -> client.options.toggleCrouch().get());
        try {
            context.runOnClient(client -> {
                client.options.touchscreen().set(false);
                client.options.toggleCrouch().set(true);
                client.options.keyShift.setKey(InputConstants.Type.MOUSE.getOrCreate(side));
                KeyMapping.resetMapping();
                KeyMapping.resetToggleKeys();
                AfkCinematics.requestStart();
            });
            context.waitFor(client -> AfkCinematics.showing(), 240);
            button(context, side, InputConstants.PRESS);
            context.runOnClient(client -> require(client.options.keyShift.isDown(), "Mouse crouch did not latch"));
            tap(context, InputConstants.KEY_T);
            context.waitFor(client -> AfkCinematics.screen() instanceof ChatScreen, 10);
            tap(context, InputConstants.KEY_ESCAPE);
            context.runOnClient(client -> {
                require(AfkCinematics.screen() == null && AfkCinematics.manualControl(), "Chat interrupted manual control");
                require(!client.options.keyShift.isDown(), "Chat kept a held mouse toggle active");
            });
            button(context, side, InputConstants.RELEASE);
            button(context, side, InputConstants.PRESS);
            context.runOnClient(client -> require(client.options.keyShift.isDown(), "A new mouse toggle press was suppressed"));
        } finally {
            button(context, side, InputConstants.RELEASE);
            context.runOnClient(client -> {
                if (AfkCinematics.screen() instanceof ChatScreen) AfkCinematics.showScreen(null);
                KeyMapping.resetToggleKeys();
                client.options.toggleCrouch().set(oldToggle);
                client.options.keyShift.setKey(oldKey);
                KeyMapping.resetMapping();
                AfkCinematics.stop();
            });
        }
    }

    private static void tap(ClientGameTestContext context, int key) {
        context.runOnClient(client -> {
            var keyboard = (LegacyKeyboardInvoker)client.keyboardHandler;
            keyboard.press(AfkCinematics.window(), key, 0, InputConstants.PRESS, 0);
            keyboard.press(AfkCinematics.window(), key, 0, InputConstants.RELEASE, 0);
        });
    }

    static void start(ClientGameTestContext context) {
        context.waitTicks(3);
        context.runOnClient(client -> {
            AfkCinematics.stop();
            AfkCinematics.start(false);
        });
        context.waitFor(client -> AfkCinematics.showing(), 240);
        context.runOnClient(client -> require(!AfkCinematics.manualControl(), "Legacy wake fixture started manual mode"));
    }

    private static void button(ClientGameTestContext context, int button, int action) {
        context.runOnClient(client -> ((LegacyMouseInvoker)client.mouseHandler).press(AfkCinematics.window(), button, action, 0));
    }

    private static void require(boolean valid, String message) { if (!valid) throw new AssertionError(message); }
}
