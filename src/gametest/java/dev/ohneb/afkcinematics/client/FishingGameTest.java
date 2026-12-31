package dev.ohneb.afkcinematics.client;

import dev.ohneb.afkcinematics.core.director.CinematicSession;

import com.mojang.blaze3d.platform.InputConstants;
import dev.ohneb.afkcinematics.core.Shot;
import dev.ohneb.afkcinematics.mixin.input.KeyMappingAccess;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions;
import net.minecraft.client.KeyMapping;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.projectile.FishingHook;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.function.Consumer;
import static dev.ohneb.afkcinematics.client.TestSupport.*;

@SuppressWarnings({"UnstableApiUsage", "unchecked"})
public final class FishingGameTest implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext context) {
        configure(context);
        double masterVolume = context.computeOnClient(client -> client.options.getSoundSourceVolume(net.minecraft.sounds.SoundSource.MASTER));
        double musicVolume = context.computeOnClient(client -> client.options.getSoundSourceVolume(net.minecraft.sounds.SoundSource.MUSIC));
        context.runOnClient(client -> {
            AfkCinematics.config().shots = EnumSet.of(Shot.Type.ANGLER);
            sceneryFrames = new ArrayList<>();
            revealedShot = null;
        });
        try (var world = context.worldBuilder().create()) {
            world.getServer().runOnServer(server -> {
                server.setDifficulty(Difficulty.PEACEFUL, true);
                var player = server.getPlayerList().getPlayers().getFirst();
                player.setGameMode(GameType.SURVIVAL);
                player.getInventory().clearContent();
                player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.FISHING_ROD));
                player.inventoryMenu.broadcastFullState();
                BlockPos base = player.blockPosition().below();
                for (BlockPos block : BlockPos.betweenClosed(base.offset(-22, 0, -22), base.offset(22, 14, 22))) {
                    var material = block.getY() == base.getY() ? Blocks.SAND : block.getY() <= base.getY() + 5 ? Blocks.WATER : Blocks.AIR;
                    player.level().setBlock(block, material.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
                }
                for (BlockPos block : BlockPos.betweenClosed(base.offset(-1, 5, -9), base.offset(1, 5, -7)))
                    player.level().setBlockAndUpdate(block, Blocks.STONE.defaultBlockState());
                player.setYRot(0);
                player.setXRot(20);
                player.teleportTo(base.getX() + .5, base.getY() + 6, base.getZ() - 7.5);
            });
            context.waitFor(client -> client.player.onGround() && client.player.getMainHandItem().is(Items.FISHING_ROD));
            context.runOnClient(client -> { client.player.setYRot(0); client.player.setXRot(20); });
            context.waitTicks(15);
            click(context);
            context.waitFor(client -> FishingActivity.hook(client.player, client.level) != null, 100);
            context.waitTicks(20);
            context.runOnClient(client -> {
                require(!AfkCinematics.ownsCamera(), "Casting started a camera with automatic fishing disabled");
                AfkCinematics.config().autoFishing = true;
            });
            context.waitFor(client -> AfkCinematics.showing(), 100);
            context.waitFor(client -> revealedShot != null && revealedShot.type() == Shot.Type.ANGLER, 80);
            context.runOnClient(client -> {
                require(!AfkCinematics.manualControl() && !AfkCinematics.config().automatic,
                    "Fishing start depended on manual mode or the AFK timer");
                require(AfkCinematics.frameLimit() == 0, "Fishing view overrode normal FPS");
                CinematicInput.mouseMoved(2, 1);
                require(AfkCinematics.showing(), "Looking around ended fishing");
                AfkCinematics.config().shots.add(Shot.Type.FLOAT);
            });
            screenshot(context, "fishing-angler");
            var releaseCapture = context.computeOnClient(client -> AfkCinematics.holdForScreenshot());
            var heldView = context.computeOnClient(TestSupport::cameraPose);
            BlockPos obstruction = context.computeOnClient(client -> {
                var angler = client.player.position().add(0, client.player.getBbHeight() * .65, 0);
                var view = camera(client).position();
                return BlockPos.containing(angler.lerp(view, 3 / angler.distanceTo(view)));
            });
            world.getServer().runOnServer(server -> server.overworld().setBlockAndUpdate(obstruction, Blocks.STONE.defaultBlockState()));
            context.waitFor(client -> client.level.getBlockState(obstruction).is(Blocks.STONE));
            context.runOnClient(client -> {
                var angler = WorldGeometry.point(client.player.position().add(0, client.player.getBbHeight() * .65, 0));
                var cast = FishingActivity.target(client.player.fishing, 1, angler).add(angler);
                var geometry = new WorldGeometry(client.level).forScene(null);
                require(!geometry.visible(heldView.position(), angler) && geometry.visible(heldView.position(), cast)
                    && new net.minecraft.world.phys.AABB(obstruction).clip(WorldGeometry.vector(heldView.position()),
                        WorldGeometry.vector(heldView.lookAhead(32))).isEmpty(), "The fixture must obscure only the angler");
            });
            context.waitFor(client -> !AfkCinematics.ownsCamera(), 30);
            context.runOnClient(client -> releaseCapture.run());
            world.getServer().runOnServer(server -> server.overworld().setBlockAndUpdate(obstruction, Blocks.AIR.defaultBlockState()));
            context.waitFor(client -> client.level.getBlockState(obstruction).isAir());
            context.waitTicks(20);
            context.runOnClient(client -> require(!AfkCinematics.ownsCamera(), "The same cast restarted after cancellation"));
            changedUseTarget(context, true);
            changedUseTarget(context, false);
            start(context);
            context.runOnClient(client -> {
                client.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MASTER).set(.1);
                client.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MUSIC).set(.1);
                client.getMusicManager().stopPlaying();
                ((dev.ohneb.afkcinematics.mixin.audio.MusicManagerAccess)client.getMusicManager()).afkCinematics$delay(12000);
                AfkCinematics.config().music = true;
            });
            context.waitFor(client -> CinematicMusic.manages(), 80);
            context.waitFor(client -> AfkCinematics.showing(), 60);
            var firstCast = context.computeOnClient(client -> client.player.fishing);
            context.runOnClient(client -> checkRebound(null));
            Shot waitingTake = context.computeOnClient(client -> revealedShot);
            world.getServer().runOnServer(server -> {
                var player = server.getPlayerList().getPlayers().getFirst();
                require(player.fishing != null, "The cinematic retrieved the bobber");
                try {
                    var data = FishingHook.class.getDeclaredField("DATA_BITING");
                    data.setAccessible(true);
                    player.fishing.getEntityData().set((EntityDataAccessor<Boolean>)data.get(null), true);
                } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
            });
            context.waitTicks(10);
            context.runOnClient(client -> require(revealedShot == waitingTake,
                "A bite interrupted the current fishing take"));
            screenshot(context, "fishing-bite");
            world.getServer().runOnServer(server -> require(server.getPlayerList().getPlayers().getFirst().fishing != null,
                "A bite triggered automatic reeling"));
            var track = context.computeOnClient(client -> {
                require(AfkCinematics.showing(), "The fishing shot ended before the reel");
                require(CinematicMusic.manages(), "The camera lost its track before reeling");
                return ((dev.ohneb.afkcinematics.mixin.audio.MusicManagerAccess)client.getMusicManager()).afkCinematics$current();
            });
            float trackVolume = context.computeOnClient(client -> track.getVolume());
            long reelStarted = System.nanoTime();
            click(context);
            context.waitFor(client -> client.player.fishing == null && !AfkCinematics.ownsCamera(), 40);
            context.waitTicks(30);
            context.runOnClient(client -> {
                long elapsed = (System.nanoTime() - reelStarted) / 1_000_000;
                var music = (dev.ohneb.afkcinematics.mixin.audio.MusicManagerAccess)client.getMusicManager();
                require(CinematicMusic.manages(), "Lost ownership " + elapsed + " ms after reeling, active="
                    + client.getSoundManager().isActive(track) + ", volume=" + track.getVolume());
                require(music.afkCinematics$current() == track, "Reeling restarted the track after " + elapsed + " ms");
                require(track.getVolume() + .001F >= trackVolume, "Reeling changed volume from " + trackVolume
                    + " to " + track.getVolume() + " after " + elapsed + " ms");
            });
            world.getServer().runOnServer(server -> require(server.getPlayerList().getPlayers().getFirst().fishing == null,
                "The real reel action did not reach the server"));

            click(context);
            context.waitFor(client -> FishingActivity.hook(client.player, client.level) != null, 100);
            context.waitFor(client -> AfkCinematics.showing(), 100);
            context.runOnClient(client -> require(((dev.ohneb.afkcinematics.mixin.audio.MusicManagerAccess)client.getMusicManager()).afkCinematics$current() == track,
                "Recasting restarted the fishing soundtrack"));
            context.waitTicks(20);
            context.runOnClient(client -> {
                var mouse = (dev.ohneb.afkcinematics.testmixin.MouseInvoker)client.mouseHandler;
                var button = new net.minecraft.client.input.MouseButtonInfo(InputConstants.MOUSE_BUTTON_RIGHT, 0);
                mouse.press(AfkCinematics.window(), button, InputConstants.PRESS);
                require(client.options.keyUse.isDown(), "The real rod press was not accepted");
                focused = false;
                mouse.press(AfkCinematics.window(), button, InputConstants.RELEASE);
                require(!client.options.keyUse.isDown() && !client.options.keyUse.consumeClick(),
                    "An inactive rod release left use pressed or queued");
                var token = InputConstants.Type.MOUSE.getOrCreate(InputConstants.MOUSE_BUTTON_RIGHT);
                require(CinematicInput.suppressed(token), "An inactive release lost rod suppression");
                focused = true;
                net.minecraft.client.KeyMapping.set(token, true);
                net.minecraft.client.KeyMapping.click(token);
                require(!client.options.keyUse.isDown() && !client.options.keyUse.consumeClick(),
                    "Restoring focus revived the held rod press");
                mouse.press(AfkCinematics.window(), button, InputConstants.RELEASE);
                require(!CinematicInput.suppressed(token), "The active rod release retained suppression");
            });
            context.waitTicks(5);
            world.getServer().runOnServer(server -> require(server.getPlayerList().getPlayers().getFirst().fishing != null,
                "Focus loss dispatched the queued rod press"));
            manual(context);
            var manualOwner = (CinematicSession)context.computeOnClient(client -> cameraOwner());
            context.waitFor(client -> manualOwner.fishingView(), 100);
            context.runOnClient(client -> {
                checkRebound(firstCast);
                // Simulate a removal packet after tick planning but before render extraction.
                FishingHook hook = client.player.fishing;
                try {
                    client.player.fishing = null;
                    AfkCinematics.cameraFrame(camera(client), 1);
                    require(cameraOwner() == manualOwner && !manualOwner.fishingView(),
                        "A rendered frame retained a missing cast or discarded its manual owner");
                } finally {
                    client.player.fishing = hook;
                }
            });
            context.waitFor(client -> cameraOwner() == manualOwner && manualOwner.fishingView(), 100);
            context.waitTicks(20);
            click(context);
            context.waitFor(client -> client.player.fishing == null && AfkCinematics.ownsCamera(), 40);
            context.waitFor(client -> cameraOwner() instanceof CinematicSession owner
                && owner.settled() && !owner.fishingView(), 100);
            var holdManual = context.computeOnClient(client -> AfkCinematics.holdForScreenshot());
            click(context);
            context.waitFor(client -> FishingActivity.hook(client.player, client.level) != null, 100);
            context.runOnClient(client -> {
                require(cameraOwner() instanceof CinematicSession owner
                    && owner.capturing() && !owner.fishingView(), "The manual camera adapted before cancellation");
                AfkCinematics.stop();
                holdManual.run();
            });
            context.waitTicks(30);
            context.runOnClient(client -> require(!AfkCinematics.ownsCamera(), "Stopping manual mode restarted the same cast automatically"));
            context.waitFor(client -> !CinematicMusic.manages(), 180);
        } finally {
            context.runOnClient(client -> {
                AfkCinematics.stop();
                CinematicMusic.clear();
                AfkCinematics.config().music = false;
                AfkCinematics.config().autoFishing = false;
                client.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MASTER).set(masterVolume);
                client.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MUSIC).set(musicVolume);
                sceneryFrames = null;
                revealedShot = null;
                focused = null;
            });
        }
    }

    private static void checkRebound(FishingHook previous) {
        var owner = AfkCinematics.active();
        require(owner != null && owner.sameCast(), "Missing cast before the bite");
        var hook = owner.context.player.fishing;
        var position = hook.position();
        double oldY = hook.yOld;
        var subject = owner.context.subject(.5F);
        double aim = FishingActivity.target(hook, .5F, subject).y();
        try {
            // The aim is .12 above water. Lift only the client float to .42 above it.
            double lifted = subject.y() + aim + .30;
            hook.setPos(position.x, lifted, position.z);
            hook.yOld = lifted;
            require(hook != previous && FishingActivity.hook(owner.context.player, owner.context.world, previous) == null,
                "A new float inherited the previous cast's rebound allowance");
            require(owner.sameCast() && owner.validActivity(), "The rebound lost the current cast");
            require(CinematicInput.allowActivityUse(), "The rebound blocked the rod");
            require(FishingActivity.target(hook, .5F, subject).y() == aim, "The aim rose with the float");
            hook.setPos(position.x, lifted + .25, position.z);
            require(!owner.sameCast(), "The camera followed a float clear of the water");
        } finally {
            hook.setPos(position.x, position.y, position.z);
            hook.yOld = oldY;
        }
    }

    private static void changedUseTarget(ClientGameTestContext context, boolean broadcast) {
        start(context);
        context.runOnClient(client -> {
            var use = client.options.keyUse;
            var key = ((KeyMappingAccess)use).afkCinematics$key();
            Consumer<Boolean> press = broadcast ? down -> KeyMapping.set(key, down) : use::setDown;
            var previous = client.hitResult;
            var player = client.player;
            try {
                client.hitResult = BlockHitResult.miss(player.getEyePosition(), Direction.UP, player.blockPosition());
                require(CinematicInput.allowActivityUse(), "The rod must be usable before the target changes");
                press.accept(true);
                if (broadcast) KeyMapping.click(key);
                require(AfkCinematics.ownsCamera() && use.isDown(), "A valid controller rod press was rejected");

                client.hitResult = new BlockHitResult(player.getEyePosition(), Direction.UP, player.blockPosition(), false);
                MappedInput.dispatchWake();
                require(!AfkCinematics.ownsCamera() && !use.isDown() && !use.consumeClick(),
                    "A changed target let controller Use reach a block");
                press.accept(true);
                KeyMapping.click(key);
                require(!use.isDown() && !use.consumeClick(), "A cancelled controller rod press repeated");
                press.accept(false);
                press.accept(true);
                KeyMapping.click(key);
                require(use.isDown() && use.consumeClick(), "The controller release did not restore fresh Use");
            } finally {
                press.accept(false);
                client.hitResult = previous;
            }
        });
    }

    private static void click(ClientGameTestContext context) {
        mouse(context, InputConstants.MOUSE_BUTTON_RIGHT, InputConstants.PRESS);
        context.waitTicks(1);
        mouse(context, InputConstants.MOUSE_BUTTON_RIGHT, InputConstants.RELEASE);
    }

    private static void screenshot(ClientGameTestContext context, String name) {
        context.takeScreenshot(TestScreenshotOptions.of(name).withDestinationDir(Path.of(System.getProperty("afkcinematics.test.artifacts"))));
    }
}
