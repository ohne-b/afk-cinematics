package dev.ohneb.afkcinematics.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.ohneb.afkcinematics.mixin.input.KeyMappingAccess;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.core.BlockPos;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;

import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static dev.ohneb.afkcinematics.client.TestSupport.*;

@SuppressWarnings("UnstableApiUsage")
public final class InputSafetyGameTest implements FabricClientGameTest {
    private static final class ReleaseProbe extends Screen {
        int releases;

        ReleaseProbe() { super(Component.empty()); }

        @Override public boolean mouseReleased(MouseButtonEvent event) {
            releases++;
            return true;
        }
    }

    @Override public void runTest(ClientGameTestContext context) {
        configure(context);
        try (var world = context.worldBuilder().create()) {
            world.getServer().runOnServer(server -> {
                server.setDifficulty(Difficulty.PEACEFUL, true);
                var player = server.getPlayerList().getPlayers().getFirst();
                player.setGameMode(GameType.SURVIVAL);
                floor(player);
                player.getInventory().clearContent();
                player.getInventory().setItem(0, new ItemStack(Items.SNOWBALL, 12));
                player.inventoryMenu.broadcastFullState();
            });
            context.waitFor(client -> client.player.onGround() && client.player.getMainHandItem().is(Items.SNOWBALL));
            context.waitTicks(20);
            mappedActions(context);
            InputOwnershipChecks.run(context);
            world.getServer().runOnServer(server -> {
                var player = server.getPlayerList().getPlayers().getFirst();
                require(player.getInventory().countItem(Items.SNOWBALL) == 12, "A mapped wake dropped or threw a snowball");
                player.getInventory().setItem(0, new ItemStack(Items.EMERALD, 32));
                player.inventoryMenu.broadcastFullState();
            });
            context.waitFor(client -> client.player.onGround() && client.player.getInventory().countItem(Items.EMERALD) == 32);
            mappedDrops(context);
            mappedToggle(context);
            restoreSharedSprint(context);
            controllerChat(context);
            chatToggles(context);
            start(context);
            mouse(context, InputConstants.MOUSE_BUTTON_LEFT, InputConstants.PRESS);
            var screen = context.computeOnClient(client -> {
                var probe = new ReleaseProbe();
                AfkCinematics.showScreen(probe);
                return probe;
            });
            try {
                mouse(context, InputConstants.MOUSE_BUTTON_RIGHT, InputConstants.PRESS);
                mouse(context, InputConstants.MOUSE_BUTTON_LEFT, InputConstants.RELEASE);
                context.runOnClient(client -> require(screen.releases == 0, "Wake release interrupted a screen drag"));
                mouse(context, InputConstants.MOUSE_BUTTON_RIGHT, InputConstants.RELEASE);
                context.runOnClient(client -> require(screen.releases == 1, "The accepted drag lost its release"));
            } finally {
                context.runOnClient(client -> AfkCinematics.showScreen(null));
            }
            var previousUse = new AtomicReference<InputConstants.Key>();
            context.runOnClient(client -> {
                previousUse.set(((KeyMappingAccess)client.options.keyUse).afkCinematics$key());
                client.options.keyUse.setKey(keyboardKey(InputConstants.KEY_U));
                KeyMapping.resetMapping();
            });
            try {
                start(context);
                context.runOnClient(client -> heldKey = InputConstants.KEY_U);
                key(context, InputConstants.KEY_U, InputConstants.PRESS);
                context.runOnClient(client -> AfkCinematics.showScreen(new InventoryScreen(client.player)));
                context.runOnClient(client -> {
                    AfkCinematics.showScreen(null);
                    KeyMapping.setAll();
                    KeyMapping.click(keyboardKey(InputConstants.KEY_U));
                    require(!client.options.keyUse.isDown(), "Focus restoration reactivated suppressed Use");
                    require(!client.options.keyUse.consumeClick(), "Suppressed Use retained a queued click");
                });
                context.runOnClient(client -> heldKey = -1);
                key(context, InputConstants.KEY_U, InputConstants.RELEASE);
                context.runOnClient(client -> require(!client.options.keyUse.isDown(), "Use stayed down after release"));
                key(context, InputConstants.KEY_U, InputConstants.PRESS);
                context.runOnClient(client -> require(client.options.keyUse.isDown(), "A new Use press was suppressed"));
                key(context, InputConstants.KEY_U, InputConstants.RELEASE);
            } finally {
                context.runOnClient(client -> {
                    heldKey = -1;
                    client.options.keyUse.setKey(previousUse.get());
                    client.options.keyUse.setDown(false);
                    KeyMapping.resetMapping();
                });
            }

            var previousScreenshot = new AtomicReference<InputConstants.Key>();
            context.runOnClient(client -> {
                previousScreenshot.set(((KeyMappingAccess)client.options.keyScreenshot).afkCinematics$key());
                client.options.keyScreenshot.setKey(keyboardKey(InputConstants.KEY_Q));
                KeyMapping.resetMapping();
            });
            try {
                start(context);
                key(context, InputConstants.KEY_Q, InputConstants.PRESS);
                context.waitTicks(2);
                context.runOnClient(client -> require(AfkCinematics.showing(), "Screenshot press stopped the cinematic"));
                key(context, InputConstants.KEY_Q, InputConstants.REPEAT);
                context.waitTicks(5);
                context.runOnClient(client -> require(AfkCinematics.showing(), "Held screenshot key stopped the cinematic"));
                world.getServer().runOnServer(server -> {
                    var player = server.getPlayerList().getPlayers().getFirst();
                    require(player.getInventory().countItem(Items.EMERALD) == 32, "Shared Screenshot/Drop binding dropped an item");
                    require(player.level().getEntitiesOfClass(ItemEntity.class, player.getBoundingBox().inflate(12)).isEmpty(),
                        "Screenshot repeat spawned a dropped item");
                });
                key(context, InputConstants.KEY_Q, InputConstants.RELEASE);
            } finally {
                context.runOnClient(client -> {
                    client.options.keyScreenshot.setKey(previousScreenshot.get());
                    KeyMapping.resetMapping();
                });
            }

            //? if >=26.2 {
            /*for (int button : new int[]{InputConstants.MOUSE_BUTTON_LEFT, InputConstants.MOUSE_BUTTON_RIGHT, InputConstants.MOUSE_BUTTON_4}) {
                var screenshotCount = new java.util.concurrent.atomic.AtomicLong();
                context.runOnClient(client -> {
                    screenshotCount.set(screenshots(client));
                    client.options.keyScreenshot.setKey(InputConstants.Type.MOUSE.getOrCreate(button));
                    KeyMapping.resetMapping();
                });
                try {
                    start(context);
                    mouse(context, button, InputConstants.PRESS);
                    context.waitFor(client -> screenshots(client) > screenshotCount.get(), 120);
                    context.runOnClient(client -> {
                        require(AfkCinematics.showing(), "Mouse screenshot stopped the cinematic");
                        require(!client.options.keyAttack.isDown() && !client.options.keyAttack.consumeClick(),
                            "Mouse screenshot activated a shared Attack binding");
                        require(!client.options.keyUse.isDown() && !client.options.keyUse.consumeClick(),
                            "Mouse screenshot activated a shared Use binding");
                    });
                    mouse(context, button, InputConstants.RELEASE);
                    context.runOnClient(client -> AfkCinematics.stop());
                } finally {
                    context.runOnClient(client -> {
                        client.options.keyScreenshot.setKey(previousScreenshot.get());
                        KeyMapping.resetMapping();
                    });
                }
            }
            *///?}

            //? if <26.3 {
            var previousToggle = new AtomicReference<InputConstants.Key>();
            context.runOnClient(client -> {
                AfkCinematics.stop();
                previousToggle.set(((KeyMappingAccess)AfkCinematics.TOGGLE).afkCinematics$key());
                AfkCinematics.TOGGLE.setKey(keyboardKey(InputConstants.KEY_LCONTROL));
                client.options.keyScreenshot.setKey(InputConstants.Type.MOUSE.getOrCreate(InputConstants.MOUSE_BUTTON_LEFT));
                KeyMapping.resetMapping();
                simulateControlClick = true;
            });
            try {
                //? if <26.1 {
                manual(context);
                context.runOnClient(client -> {
                    var mouse = (dev.ohneb.afkcinematics.testmixin.MouseInvoker)client.mouseHandler;
                    var remapped = new net.minecraft.client.input.MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 2);
                    var right = new net.minecraft.client.input.MouseButtonInfo(InputConstants.MOUSE_BUTTON_RIGHT, 0);
                    boolean touchscreen = client.options.touchscreen().get();
                    try {
                        client.options.touchscreen().set(true);
                        mouse.press(AfkCinematics.window(), remapped, InputConstants.PRESS);
                        mouse.press(AfkCinematics.window(), right, InputConstants.PRESS);
                        require(client.options.keyUse.isDown(), "Manual touch did not reach Use");
                        mouse.press(AfkCinematics.window(), remapped, InputConstants.RELEASE);
                        mouse.press(AfkCinematics.window(), right, InputConstants.RELEASE);
                        require(!client.options.keyUse.isDown(), "Overlapping buttons stranded the touchscreen press");
                        mouse.press(AfkCinematics.window(), right, InputConstants.PRESS);
                        require(client.options.keyUse.isDown(), "Touch depth swallowed a subsequent press");
                        mouse.press(AfkCinematics.window(), right, InputConstants.RELEASE);
                    } finally {
                        client.options.touchscreen().set(touchscreen);
                        AfkCinematics.stop();
                    }
                });
                //?}
                key(context, InputConstants.KEY_LCONTROL, InputConstants.PRESS);
                // Retain the consumed modifier, but exercise AFK wake behavior rather than manual controls.
                start(context);
                context.runOnClient(client -> require(!AfkCinematics.manualControl(), "Wake fixture started manual mode"));
                mouse(context, InputConstants.MOUSE_BUTTON_LEFT, InputConstants.PRESS, 2);
                context.runOnClient(client -> {
                    require(!AfkCinematics.showing(), "Control-click was treated as a left-button screenshot");
                    require(CinematicInput.suppressed(InputConstants.Type.MOUSE.getOrCreate(InputConstants.MOUSE_BUTTON_RIGHT)),
                        "Control-click did not suppress the effective Use button");
                    require(!client.options.keyUse.isDown() && !client.options.keyUse.consumeClick(),
                        "Control-click activated Use while waking the camera");
                });
                key(context, InputConstants.KEY_LCONTROL, InputConstants.RELEASE);
                mouse(context, InputConstants.MOUSE_BUTTON_LEFT, InputConstants.RELEASE);
                context.runOnClient(client -> {
                    require(!CinematicInput.suppressed(InputConstants.Type.MOUSE.getOrCreate(InputConstants.MOUSE_BUTTON_RIGHT)),
                        "Control-click release did not clear the effective button");
                    require(!client.options.keyUse.isDown(), "Use stayed down after Control-click release");
                });
                mouse(context, InputConstants.MOUSE_BUTTON_RIGHT, InputConstants.PRESS);
                context.runOnClient(client -> require(client.options.keyUse.isDown(), "A fresh right-click was suppressed"));
                mouse(context, InputConstants.MOUSE_BUTTON_RIGHT, InputConstants.RELEASE);
                key(context, InputConstants.KEY_LCONTROL, InputConstants.PRESS);
                start(context);
                mouse(context, InputConstants.MOUSE_BUTTON_LEFT, InputConstants.PRESS, 2);
                context.runOnClient(client -> focused = false);
                mouse(context, InputConstants.MOUSE_BUTTON_LEFT, InputConstants.RELEASE);
                context.runOnClient(client -> focused = true);
                key(context, InputConstants.KEY_LCONTROL, InputConstants.RELEASE);
                mouse(context, InputConstants.MOUSE_BUTTON_LEFT, InputConstants.RELEASE);
                context.runOnClient(client -> {
                    require(!CinematicInput.suppressed(InputConstants.Type.MOUSE.getOrCreate(InputConstants.MOUSE_BUTTON_RIGHT)),
                        "Synthetic focus release lost the physical Control-click association");
                    require(!client.options.keyUse.isDown(), "Use stayed down after refocused Control-click release");
                });
                key(context, InputConstants.KEY_LCONTROL, InputConstants.PRESS);
                start(context);
                mouse(context, InputConstants.MOUSE_BUTTON_LEFT, InputConstants.PRESS, 2);
                mouse(context, InputConstants.MOUSE_BUTTON_RIGHT, InputConstants.PRESS, 2);
                mouse(context, InputConstants.MOUSE_BUTTON_LEFT, InputConstants.RELEASE);
                context.runOnClient(client -> require(CinematicInput.suppressed(
                    InputConstants.Type.MOUSE.getOrCreate(InputConstants.MOUSE_BUTTON_RIGHT)),
                    "Releasing Control-click forgot the still-held physical RIGHT button"));
                key(context, InputConstants.KEY_LCONTROL, InputConstants.RELEASE);
                mouse(context, InputConstants.MOUSE_BUTTON_RIGHT, InputConstants.RELEASE);
                start(context);
                context.runOnClient(client -> AfkCinematics.stop());
                //? if >=26.2 {
                /*start(context);
                mouse(context, InputConstants.MOUSE_BUTTON_LEFT, InputConstants.PRESS);
                context.runOnClient(client -> focused = false);
                mouse(context, InputConstants.MOUSE_BUTTON_LEFT, InputConstants.RELEASE);
                context.runOnClient(client -> { focused = true; AfkCinematics.stop(); });
                key(context, InputConstants.KEY_LCONTROL, InputConstants.PRESS);
                start(context);
                mouse(context, InputConstants.MOUSE_BUTTON_LEFT, InputConstants.PRESS, 2);
                context.runOnClient(client -> {
                    require(!AfkCinematics.showing(), "Changed Control-click button inherited screenshot passthrough");
                    require(!client.options.keyUse.isDown() && !client.options.keyUse.consumeClick(),
                        "Retained screenshot association activated Use");
                });
                key(context, InputConstants.KEY_LCONTROL, InputConstants.RELEASE);
                mouse(context, InputConstants.MOUSE_BUTTON_LEFT, InputConstants.RELEASE);
                context.runOnClient(client -> {
                    require(!CinematicInput.suppressed(InputConstants.Type.MOUSE.getOrCreate(InputConstants.MOUSE_BUTTON_LEFT)),
                        "Physical release retained the old screenshot binding");
                    require(!CinematicInput.suppressed(InputConstants.Type.MOUSE.getOrCreate(InputConstants.MOUSE_BUTTON_RIGHT)),
                        "Physical release retained the new Control-click binding");
                });
                start(context);
                context.runOnClient(client -> AfkCinematics.stop());
                *///?}
            } finally {
                mouse(context, InputConstants.MOUSE_BUTTON_LEFT, InputConstants.RELEASE);
                key(context, InputConstants.KEY_LCONTROL, InputConstants.RELEASE);
                context.runOnClient(client -> {
                    simulateControlClick = false;
                    AfkCinematics.TOGGLE.setKey(previousToggle.get());
                    client.options.keyScreenshot.setKey(previousScreenshot.get());
                    KeyMapping.resetMapping();
                });
            }
            //?}

            start(context);
            key(context, InputConstants.KEY_Q, InputConstants.PRESS);
            context.runOnClient(client -> focused = false);
            context.waitTicks(2);
            key(context, InputConstants.KEY_Q, InputConstants.RELEASE);
            context.runOnClient(client -> focused = true);
            context.waitTicks(2);
            key(context, InputConstants.KEY_Q, InputConstants.REPEAT);
            world.getServer().runOnServer(server -> {
                var nether = server.getLevel(Level.NETHER);
                for (BlockPos block : BlockPos.betweenClosed(new BlockPos(-9, 64, -9), new BlockPos(9, 70, 9)))
                    nether.setBlockAndUpdate(block, (block.getY() == 64 ? Blocks.STONE : Blocks.AIR).defaultBlockState());
                server.getPlayerList().getPlayers().getFirst().teleportTo(nether, 0.5, 65, 0.5, Set.of(), 0, 0, true);
            });
            context.waitFor(client -> client.level.dimension() == Level.NETHER && AfkCinematics.screen() == null
                && client.player.onGround(), 600);
            key(context, InputConstants.KEY_Q, InputConstants.REPEAT);
            context.waitTicks(10);
            world.getServer().runOnServer(server -> {
                var player = server.getPlayerList().getPlayers().getFirst();
                require(player.getInventory().countItem(Items.EMERALD) == 32, "Focus or dimension replacement forgot the suppressed drop");
                require(player.level().getEntitiesOfClass(ItemEntity.class, player.getBoundingBox().inflate(12)).isEmpty(),
                    "Suppressed hold spawned an item after replacement");
            });
            key(context, InputConstants.KEY_Q, InputConstants.RELEASE);
            key(context, InputConstants.KEY_Q, InputConstants.PRESS);
            key(context, InputConstants.KEY_Q, InputConstants.RELEASE);
            context.waitFor(client -> client.player.getInventory().countItem(Items.EMERALD) == 31);
            manual(context);
            context.runOnClient(client -> KeyMapping.click(keyboardKey(InputConstants.KEY_Q)));
            context.waitFor(client -> client.player.getInventory().countItem(Items.EMERALD) == 30, 20);
            context.runOnClient(client -> require(AfkCinematics.manualControl(), "A mapped Drop ended manual control"));
            start(context);
        }
        context.runOnClient(client -> {
            require(!AfkCinematics.ownsCamera(), "Active disconnect retained a camera owner");
            focused = null;
        });
    }

    private static void mappedActions(ClientGameTestContext context) {
        var drop = keyboardKey(InputConstants.KEY_Q);
        start(context);
        context.runOnClient(client -> {
            KeyMapping.click(drop);
            CinematicInput.mouseMoved(2, 1);
        });
        context.waitTicks(3);
        context.runOnClient(client -> require(client.player.getInventory().countItem(Items.SNOWBALL) == 12,
            "Mouse movement let a queued wake Drop through"));

        var attack = context.computeOnClient(client -> ((KeyMappingAccess)client.options.keyAttack).afkCinematics$key());
        var use = context.computeOnClient(client -> ((KeyMappingAccess)client.options.keyUse).afkCinematics$key());
        try {
            context.runOnClient(client -> {
                client.options.keyUse.setKey(drop);
                KeyMapping.resetMapping();
            });
            start(context);
            context.runOnClient(client -> {
                client.options.keyDrop.setDown(true);
                require(!AfkCinematics.ownsCamera(), "Direct Drop did not wake the camera");
                client.options.keyUse.setDown(false);
                KeyMapping.click(drop);
                require(!client.options.keyDrop.consumeClick() && !client.options.keyUse.consumeClick(),
                    "Releasing shared Use forgot the controller's Drop hold");
                client.options.keyDrop.setDown(false);
                client.options.keyUse.setDown(true);
                require(client.options.keyUse.isDown(), "Releasing the owning Drop did not restore shared Use");
                client.options.keyUse.setDown(false);
            });
            start(context);
            context.runOnClient(client -> KeyMapping.click(drop));
            context.waitTicks(3);
            context.runOnClient(client -> {
                require(!AfkCinematics.ownsCamera(), "Shared Drop did not wake the camera");
                require(client.player.getInventory().countItem(Items.SNOWBALL) == 12, "A shared wake Drop triggered Use");
                client.options.keyAttack.setKey(drop);
                KeyMapping.resetMapping();
            });
            start(context);
            context.runOnClient(client -> {
                KeyMapping.set(drop, true);
                KeyMapping.click(drop);
            });
            context.waitTicks(3);
            context.runOnClient(client -> {
                for (var binding : new KeyMapping[]{client.options.keyDrop, client.options.keyUse, client.options.keyAttack})
                    require(!binding.isDown() && !binding.consumeClick(), "Shared controller hold activated " + binding.getName());
                //? if >=26.3 {
                /*require(!client.player.isSwinging(), "A shared controller hold started an attack");
                *///?} else {
                require(!client.player.swinging, "A shared controller hold started an attack");
                //?}
            });
        } finally {
            context.runOnClient(client -> {
                KeyMapping.set(drop, false);
                client.options.keyUse.setKey(use);
                client.options.keyAttack.setKey(attack);
                KeyMapping.resetMapping();
            });
        }

        for (var action : new InputConstants.Key[]{attack, use}) {
            start(context);
            context.runOnClient(client -> KeyMapping.click(action));
            context.waitTicks(3);
            context.runOnClient(client -> {
                require(!AfkCinematics.ownsCamera(), "A mapped tap did not wake the camera");
                require(!CinematicInput.suppressed(action), "A mapped tap claimed the physical button");
            });
            start(context);
            context.runOnClient(client -> {
                KeyMapping.set(action, true);
                KeyMapping.click(action);
            });
            context.waitTicks(3);
            context.runOnClient(client -> {
                require(!AfkCinematics.ownsCamera(), "A mapped hold did not wake the camera");
                KeyMapping.set(action, false);
                KeyMapping.set(action, true);
                var binding = action.equals(use) ? client.options.keyUse : client.options.keyAttack;
                require(binding.isDown(), "A mapped release did not restore " + binding.getName());
                KeyMapping.set(action, false);
            });
        }
    }

    private static void mappedDrops(ClientGameTestContext context) {
        var drop = keyboardKey(InputConstants.KEY_Q);
        start(context);
        context.runOnClient(client -> {
            KeyMapping.click(drop);
            KeyMapping.click(drop);
        });
        context.waitTicks(3);
        context.runOnClient(client -> {
            require(!AfkCinematics.ownsCamera(), "Queued Drop did not wake the camera");
            require(!CinematicInput.suppressed(drop), "A click-only Drop stranded the physical key");
            require(client.player.getInventory().countItem(Items.EMERALD) == 32, "Queued wake clicks dropped an item");
        });

        start(context);
        context.runOnClient(client -> {
            KeyMapping.set(drop, true);
            KeyMapping.click(drop);
        });
        context.waitTicks(3);
        tap(context, InputConstants.KEY_Q);
        context.runOnClient(client -> {
            require(!AfkCinematics.ownsCamera(), "Held Drop did not wake the camera");
            KeyMapping.set(drop, true);
            require(!client.options.keyDrop.isDown(), "A physical release forgot a held controller Drop");
            focused = false;
            KeyMapping.set(drop, false);
            focused = true;
            KeyMapping.releaseAll();
            KeyMapping.setAll();
            KeyMapping.set(drop, true);
            require(!client.options.keyDrop.isDown(), "Restoring key states forgot a held controller Drop");
            KeyMapping.click(drop);
        });
        context.waitTicks(3);
        context.runOnClient(client -> {
            require(!client.options.keyDrop.isDown() && !client.options.keyDrop.consumeClick(), "Held Drop escaped suppression");
            require(client.player.getInventory().countItem(Items.EMERALD) == 32, "Held wake clicks dropped an item");
            KeyMapping.set(drop, false);
            KeyMapping.set(drop, true);
            KeyMapping.click(drop);
            require(client.options.keyDrop.isDown() && client.options.keyDrop.consumeClick(), "A fresh mapped Drop was suppressed");
            KeyMapping.set(drop, false);
        });
    }

    private static void mappedToggle(ClientGameTestContext context) {
        start(context);
        context.runOnClient(client -> {
            var use = client.options.keyUse;
            boolean previous = client.options.toggleUse().get();
            try {
                client.options.toggleUse().set(true);
                use.setDown(true);
                require(!AfkCinematics.ownsCamera() && !use.isDown(), "Toggle Use escaped controller wake");
                KeyMapping.resetToggleKeys();
                use.setDown(true);
                require(!use.isDown(), "Resetting toggles released the held controller button");
                use.setDown(false);
                use.setDown(true);
                require(use.isDown(), "Toggle Use ignored a new press after the controller release");
                use.setDown(false);
                require(use.isDown(), "An ordinary release unlatched Toggle Use");
            } finally {
                KeyMapping.resetToggleKeys();
                client.options.toggleUse().set(previous);
            }
        });
    }

    private static void restoreSharedSprint(ClientGameTestContext context) {
        var oldKey = context.computeOnClient(client -> ((KeyMappingAccess)client.options.keySprint).afkCinematics$key());
        boolean oldSprint = context.computeOnClient(client -> client.options.toggleSprint().get());
        boolean oldChat = context.computeOnClient(client -> AfkCinematics.config().keepChat);
        try {
            context.runOnClient(client -> {
                AfkCinematics.config().keepChat = true;
                client.options.toggleSprint().set(true);
                client.options.keySprint.setKey(keyboardKey(InputConstants.KEY_Q));
                KeyMapping.resetMapping();
                client.options.keySprint.setDown(true);
                client.options.keySprint.setDown(false);
                require(client.options.keySprint.isDown(), "Sprint did not latch before AFK");
            });
            start(context);
            tap(context, InputConstants.KEY_T);
            context.waitFor(client -> AfkCinematics.screen() instanceof ChatScreen, 10);
            tap(context, InputConstants.KEY_ESCAPE);
            context.runOnClient(client -> {
                require(AfkCinematics.screen() == null && AfkCinematics.showing(), "Restoring Sprint woke the camera");
                require(client.options.keySprint.isDown(), "A shared Drop binding swallowed Sprint restoration");
                require(!client.options.keyDrop.isDown() && !client.options.keyDrop.consumeClick(),
                    "Restoring Sprint activated Drop");
            });
        } finally {
            context.runOnClient(client -> {
                if (AfkCinematics.screen() instanceof ChatScreen) AfkCinematics.showScreen(null);
                AfkCinematics.stop();
                KeyMapping.resetToggleKeys();
                client.options.toggleSprint().set(oldSprint);
                client.options.keySprint.setKey(oldKey);
                KeyMapping.resetMapping();
                AfkCinematics.config().keepChat = oldChat;
            });
        }
    }

    private static void controllerChat(ClientGameTestContext context) {
        manual(context);
        context.runOnClient(client -> client.options.keyUp.setDown(true));
        tap(context, InputConstants.KEY_T);
        context.waitFor(client -> AfkCinematics.screen() instanceof ChatScreen, 10);
        context.runOnClient(client -> {
            require(!client.options.keyUp.isDown(), "Chat left mapped movement active");
            client.options.keyUp.setDown(false);
            client.options.keyLeft.setDown(true);
        });
        tap(context, InputConstants.KEY_ESCAPE);
        context.runOnClient(client -> {
            require(AfkCinematics.screen() == null && AfkCinematics.manualControl(), "Mapped movement interrupted chat");
            client.options.keyUp.setDown(true);
            require(client.options.keyUp.isDown(), "A mapped release in chat stranded movement");
            client.options.keyUp.setDown(false);
            client.options.keyLeft.setDown(true);
            require(!client.options.keyLeft.isDown(), "Held movement started in chat leaked on close");
            client.options.keyLeft.setDown(false);
            client.options.keyLeft.setDown(true);
            require(client.options.keyLeft.isDown(), "Releasing the chat hold did not restore movement");
            client.options.keyLeft.setDown(false);
            AfkCinematics.stop();
        });
    }

    private static void chatToggles(ClientGameTestContext context) {
        boolean crouch = context.computeOnClient(client -> client.options.toggleCrouch().get());
        boolean sprint = context.computeOnClient(client -> client.options.toggleSprint().get());
        try {
            manual(context);
            context.runOnClient(client -> {
                client.options.toggleCrouch().set(true);
                client.options.toggleSprint().set(true);
                KeyMapping.resetToggleKeys();
            });
            tap(context, InputConstants.KEY_LSHIFT);
            tap(context, InputConstants.KEY_LCONTROL);
            context.runOnClient(client -> require(client.options.keyShift.isDown() && client.options.keySprint.isDown(),
                "The control toggles did not latch"));
            tap(context, InputConstants.KEY_T);
            context.waitFor(client -> AfkCinematics.screen() instanceof ChatScreen, 10);
            tap(context, InputConstants.KEY_ESCAPE);
            context.runOnClient(client -> {
                require(AfkCinematics.screen() == null && AfkCinematics.manualControl(), "Chat interrupted manual control");
                require(client.options.keyShift.isDown() && client.options.keySprint.isDown(), "Chat lost a released toggle");
            });
            tap(context, InputConstants.KEY_LSHIFT);
            tap(context, InputConstants.KEY_LCONTROL);
            context.runOnClient(client -> require(!client.options.keyShift.isDown() && !client.options.keySprint.isDown(),
                "Chat swallowed a fresh toggle press"));

            key(context, InputConstants.KEY_LSHIFT, InputConstants.PRESS);
            tap(context, InputConstants.KEY_T);
            context.waitFor(client -> AfkCinematics.screen() instanceof ChatScreen, 10);
            tap(context, InputConstants.KEY_ESCAPE);
            context.runOnClient(client -> require(!client.options.keyShift.isDown()
                && CinematicInput.suppressed(keyboardKey(InputConstants.KEY_LSHIFT)), "Chat restored a physically held toggle"));
            key(context, InputConstants.KEY_LSHIFT, InputConstants.RELEASE);
        } finally {
            context.runOnClient(client -> {
                if (AfkCinematics.screen() instanceof ChatScreen) AfkCinematics.showScreen(null);
                KeyMapping.resetToggleKeys();
                client.options.toggleCrouch().set(crouch);
                client.options.toggleSprint().set(sprint);
                AfkCinematics.stop();
            });
        }
    }

    private static void tap(ClientGameTestContext context, int key) {
        key(context, key, InputConstants.PRESS);
        key(context, key, InputConstants.RELEASE);
    }
}
