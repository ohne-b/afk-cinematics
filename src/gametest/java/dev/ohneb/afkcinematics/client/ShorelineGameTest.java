package dev.ohneb.afkcinematics.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Scene;
import dev.ohneb.afkcinematics.core.Shot;
import dev.ohneb.afkcinematics.core.Vec;
import dev.ohneb.afkcinematics.core.config.CinematicConfig;
import dev.ohneb.afkcinematics.core.director.CinematicSession;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.FogType;

import java.nio.file.Path;
import java.util.EnumSet;
import java.util.Random;
import java.util.concurrent.atomic.AtomicReference;

import static dev.ohneb.afkcinematics.client.TestSupport.*;

@SuppressWarnings("UnstableApiUsage")
public final class ShorelineGameTest implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext context) {
        configure(context);
        var origin = new AtomicReference<BlockPos>();
        var artifacts = Path.of(System.getProperty("afkcinematics.test.artifacts"));
        try (var world = context.worldBuilder().create()) {
            world.getServer().runOnServer(server -> {
                server.setDifficulty(Difficulty.PEACEFUL, true);
                var player = server.getPlayerList().getPlayers().getFirst();
                floor(player);
                // Leave room for the deep section above the bottom of the flat world.
                BlockPos base = player.blockPosition().above(8);
                origin.set(base.above(8));
                for (BlockPos block : BlockPos.betweenClosed(base.offset(-26, 0, -26), base.offset(26, 18, 26))) {
                    int y = block.getY() - base.getY();
                    boolean pool = block.getX() > base.getX() + 2 && block.getX() < base.getX() + 26
                        && Math.abs(block.getZ() - base.getZ()) < 26;
                    var material = y > 8 ? Blocks.AIR : pool && y > 2 ? Blocks.WATER
                        : y == (pool ? 2 : 8) ? pool ? Blocks.SAND : Blocks.GRASS_BLOCK : Blocks.STONE;
                    player.level().setBlock(block, material.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
                }
                // A sixteen-block-deep channel in the six-block-deep bay.
                for (BlockPos block : BlockPos.betweenClosed(base.offset(6, -8, -5), base.offset(22, 2, 9))) {
                    int x = block.getX() - base.getX(), z = block.getZ() - base.getZ();
                    boolean wall = x == 6 || x == 22 || z == -5 || z == 9;
                    var material = wall || block.getY() == base.getY() - 8 ? Blocks.SANDSTONE : Blocks.WATER;
                    player.level().setBlock(block, material.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
                }
                player.teleportTo(base.getX() + 0.5, base.getY() + 9, base.getZ() + 0.5);
            });
            context.waitFor(client -> client.player.onGround() && client.player.blockPosition().below().equals(origin.get()));
            context.waitTicks(30);
            Pose initial = context.computeOnClient(client -> new Pose(WorldGeometry.point(client.player.position()),
                client.player.getYRot(), client.player.getXRot()));
            context.runOnClient(client -> {
                var geometry = new WorldGeometry(client.level);
                Pose entry = new Pose(WorldGeometry.point(client.player.getEyePosition()), initial.yaw(), initial.pitch());
                checkDeepChannel(client.level, geometry, initial.position(), entry, origin.get());
                boolean ground = false, water = false;
                for (int probe = 0; probe < Scene.PROBES; probe++) {
                    Scene scene = geometry.scenery(initial.position(), entry, initial.yaw(), probe);
                    if (scene == null) continue;
                    ground |= scene.kind() == Scene.Kind.GROUND;
                    water |= scene.kind() == Scene.Kind.WATER;
                }
                require(ground && water, "Shoreline search did not find both ground and submerged views: " + ground + "/" + water);
                AfkCinematics.config().subject = CinematicConfig.Subject.SCENERY;
                AfkCinematics.config().shots = EnumSet.of(Shot.Type.DRIFT, Shot.Type.FLYOVER, Shot.Type.LOW_PASS);
                AfkCinematics.config().letterbox = true;
                try {
                    var random = AfkCinematics.class.getDeclaredField("RANDOM");
                    random.setAccessible(true);
                    ((Random)random.get(null)).setSeed(19);
                } catch (ReflectiveOperationException exception) { throw new AssertionError(exception); }
            });
            start(context);
            context.runOnClient(client -> { checkWaterAudio = true; waterLoops = 0; waterTransitions = 0; waterLoop = null; });
            context.waitFor(client -> AfkCinematics.scenery(), 160);
            for (int view = 0; view < 8 && !context.computeOnClient(client -> AfkCinematics.underwater()); view++) next(context);
            context.runOnClient(client -> {
                require(AfkCinematics.underwater(), "Submerged views never entered the shoreline sequence");
                require(camera(client).getFluidInCamera() == FogType.WATER, "Rendered camera did not use water fog");
                require(!client.player.isInWater(), "Underwater camera changed the player environment");
                AmbientWaterChecks.verify(client);
            });
            context.takeScreenshot(TestScreenshotOptions.of("shoreline-underwater").withDestinationDir(artifacts));
            for (int tick = 0; tick < 60; tick++) {
                context.runOnClient(client -> {
                    var position = WorldGeometry.point(camera(client).position());
                    require(AfkCinematics.showing() && AfkCinematics.underwater(), "Submerged take stopped early");
                    require(new WorldGeometry(client.level, true).clear(position, position), "Underwater drive left its water volume");
                    require(WorldGeometry.point(client.player.position()).distance(initial.position()) < 0.0001
                        && client.player.getYRot() == initial.yaw() && client.player.getXRot() == initial.pitch(),
                        "Underwater take changed the player pose");
                });
                context.waitTicks(1);
            }
            for (int view = 0; view < 8 && context.computeOnClient(client -> AfkCinematics.underwater()); view++) next(context);
            context.runOnClient(client -> {
                require(!AfkCinematics.underwater(), "Shoreline sequence never returned to a dry view");
                require(camera(client).getFluidInCamera() != FogType.WATER, "Dry destination retained the water environment");
                AmbientWaterChecks.verify(client);
                require(waterLoops > 0 && waterTransitions == 0, "Camera cuts must change ambience without water splashes");
            });
            context.waitTicks(25);
            context.runOnClient(client -> require(waterLoop != null && waterLoop.isStopped(), "Underwater loop did not fade out above water"));
            context.takeScreenshot(TestScreenshotOptions.of("shoreline-dry-view").withDestinationDir(artifacts));
            world.getServer().runOnServer(server -> {
                var player = server.getPlayerList().getPlayers().getFirst();
                require(player.position().distanceToSqr(WorldGeometry.vector(initial.position())) < 0.0001,
                    "Underwater take moved the server player");
            });
            context.runOnClient(client -> {
                AfkCinematics.stop();
                checkWaterAudio = false;
                AfkCinematics.config().shots = EnumSet.of(Shot.Type.TRAIL);
                AfkCinematics.config().pace = CinematicConfig.Pace.LONG;
            });
            BlockPos surface = origin.get().offset(12, 0, 0);
            world.getServer().runOnServer(server -> {
                var player = server.getPlayerList().getPlayers().getFirst();
                player.teleportTo(surface.getX() + .5, surface.getY() + .2, surface.getZ() + .5);
                player.setDeltaMovement(0, 0, 0);
            });
            context.waitFor(client -> client.player.isInWater() && !client.player.onGround());
            manual(context);
            var owner = (CinematicSession)context.computeOnClient(client -> cameraOwner());
            long swimCut = context.computeOnClient(client -> AfkCinematics.cameraCut());
            int swimTake = context.computeOnClient(client -> owner.take());
            key(context, InputConstants.KEY_SPACE, InputConstants.PRESS);
            for (int hop = 0; hop < 4; hop++) {
                final double z = surface.getZ() + .5 + hop * .5;
                for (boolean wet : new boolean[]{false, true}) {
                    // Cross the real fluid boundary predictably without relying on a random jump phase.
                    world.getServer().runOnServer(server -> {
                        var player = server.getPlayerList().getPlayers().getFirst();
                        player.teleportTo(surface.getX() + .5, surface.getY() + (wet ? .2 : 1.7), z);
                        player.setDeltaMovement(0, 0, 0);
                    });
                    context.waitFor(client -> client.player.isInWater() == wet && !client.player.onGround(), 40);
                    context.waitTicks(2);
                    context.runOnClient(client -> {
                        require(client.options.keyJump.isDown(), "Surface crossing lost the held jump input");
                        require(AfkCinematics.showing() && cameraOwner() == owner, "A surface hop replaced the manual session");
                        require(owner.take() == swimTake && AfkCinematics.cameraCut() == swimCut,
                            "Crossing the water surface restarted a clear swim shot");
                    });
                }
            }
            key(context, InputConstants.KEY_SPACE, InputConstants.RELEASE);
            world.getServer().runOnServer(server -> {
                var player = server.getPlayerList().getPlayers().getFirst();
                for (BlockPos block : BlockPos.betweenClosed(surface.offset(-1, 0, -1), surface.offset(1, 0, 1)))
                    player.level().setBlock(block, Blocks.GRASS_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
                player.teleportTo(surface.getX() + .5, surface.getY() + 1, surface.getZ() + .5);
                player.setDeltaMovement(0, 0, 0);
            });
            context.waitFor(client -> client.player.onGround() && !client.player.isInWater(), 60);
            context.waitFor(client -> {
                require(AfkCinematics.showing() && cameraOwner() == owner, "Reaching dry land replaced the manual session");
                return owner.take() > swimTake;
            }, 100);
        } finally {
            key(context, InputConstants.KEY_SPACE, InputConstants.RELEASE);
            context.runOnClient(client -> { AfkCinematics.stop(); focused = null; checkWaterAudio = false; waterLoop = null; });
        }
    }

    private static void checkDeepChannel(ClientLevel level, WorldGeometry geometry, Vec anchor, Pose entry, BlockPos surface) {
        // Probe 9 points east at a bearing of 45 degrees. All nine columns are over the channel.
        Scene deep = geometry.scenery(anchor, entry, 45, 9);
        require(deep != null && deep.kind() == Scene.Kind.WATER && deep.focus().y() < surface.getY() - 12,
            "The deep channel supplied no view of its floor");
        WorldGeometry wet = geometry.forScene(deep);
        Vec eye = deep.vantage();
        require(wet.clear(eye, eye) && wet.visible(eye, deep.focus()), "The channel view was obstructed");
        Vec waterline = new Vec(eye.x(), surface.getY() + .75, eye.z());
        require(!wet.clear(waterline, waterline), "A partially exposed camera passed the submerged volume check");
        // Block the center and both lateral positions, so the search has to try another row.
        BlockPos obstruction = BlockPos.containing(WorldGeometry.vector(eye));
        BlockPos row = new BlockPos(obstruction.getX(), obstruction.getY(), surface.getZ());
        var barrier = BlockPos.betweenClosed(row.north(3), row.south(7));
        int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
        for (BlockPos block : barrier) require(level.getBlockState(block).is(Blocks.WATER), "Expected a clear channel");
        try {
            for (BlockPos block : barrier) level.setBlock(block, Blocks.LAVA.defaultBlockState(), flags);
            require(!wet.clear(eye, eye), "A lava pocket was counted as surrounding water");
            Scene other = geometry.scenery(anchor, entry, 45, 9);
            require(other != null && other.kind() == Scene.Kind.WATER && other.vantage().x() != eye.x()
                    && wet.clear(other.vantage(), other.vantage()) && wet.visible(other.vantage(), other.focus()),
                "An obstructed channel lost its clear neighboring views");
        } finally {
            for (BlockPos block : barrier) level.setBlock(block, Blocks.WATER.defaultBlockState(), flags);
        }
    }

    private static void next(ClientGameTestContext context) {
        long cut = context.computeOnClient(client -> AfkCinematics.cameraCut());
        context.runOnClient(client -> AfkCinematics.nextShot());
        context.waitFor(client -> AfkCinematics.showing() && AfkCinematics.cameraCut() > cut, 200);
    }
}
