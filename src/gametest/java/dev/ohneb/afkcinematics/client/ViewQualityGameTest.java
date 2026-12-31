package dev.ohneb.afkcinematics.client;

import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Scene;
import dev.ohneb.afkcinematics.core.Shot;
import dev.ohneb.afkcinematics.core.Vec;
import dev.ohneb.afkcinematics.core.config.CinematicConfig;
import dev.ohneb.afkcinematics.core.director.CinematicSession;
import dev.ohneb.afkcinematics.core.scenery.ViewQuality;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.world.level.block.Blocks;

import static dev.ohneb.afkcinematics.client.TestSupport.*;

@SuppressWarnings("UnstableApiUsage")
public final class ViewQualityGameTest implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext context) {
        configure(context);
        try (var world = context.worldBuilder().create()) {
            context.waitTicks(30);
            context.runOnClient(client -> {
                var block = client.player.blockPosition().above(15).east(1);
                var old = client.level.getBlockState(block);
                Vec vantage = new Vec(block.getX() - 1, block.getY() + 0.5, block.getZ() + 0.5);
                Vec direction = new Vec(1, 0, 0);
                Pose view = Pose.lookingAt(vantage, vantage.add(direction.scale(12)));
                require(WorldScenery.depth(client.level, vantage, direction, false) == ViewQuality.RANGE,
                    "Open view did not reach the bounded sampling distance");
                double open = WorldScenery.quality(client.level, view, true, false);
                require(open > 0, "Loaded open view was rejected");
                try {
                    client.level.setBlock(block, Blocks.STONE.defaultBlockState(), 3);
                    require(Math.abs(WorldScenery.depth(client.level, vantage, direction, false) - 1) < 0.001,
                        "Depth sample missed the close wall");
                    require(WorldScenery.quality(client.level, view, true, false) < open,
                        "Close foreground wall outranked the open view");
                    client.level.setBlock(block, Blocks.WATER.defaultBlockState(), 3);
                    require(WorldScenery.depth(client.level, vantage, direction, false) < 2,
                        "Depth sample treated water as empty scenery");
                } finally {
                    client.level.setBlock(block, old, 3);
                }
                Vec unloaded = vantage.add(new Vec(1_000_000, 0, 0));
                var geometry = new WorldGeometry(client.level);
                require(!geometry.clear(unloaded, unloaded), "Camera clearance accepted an unloaded chunk");
                require(!geometry.visible(unloaded, unloaded.add(direction.scale(8)), 0.1),
                    "Swept visibility accepted unloaded terrain");
                require(WorldScenery.depth(client.level, unloaded, direction, false) == -1,
                    "Unloaded terrain was counted as distant scenery");
                int chunkX = client.player.blockPosition().getX() >> 4;
                int chunkZ = client.player.blockPosition().getZ() >> 4;
                int edge = chunkX;
                while (edge < chunkX + 32 && client.level.getChunkSource().hasChunk(edge, chunkZ)) edge++;
                require(edge > chunkX && edge < chunkX + 32, "Fixture did not find the loaded chunk boundary");
                Vec border = new Vec((edge << 4) - 0.6, vantage.y(), (chunkZ << 4) + 4);
                require(!geometry.clear(border, border), "Camera owner halo crossed into an unloaded chunk");
                require(!geometry.visible(border, border.add(new Vec(0, 0, 2)), 0.2),
                    "Expanded sightline accepted an unloaded neighboring shape origin");
                Vec inside = new Vec(Math.nextDown((double)(edge << 4)), border.y(), border.z());
                require(WorldScenery.depth(client.level, inside, new Vec(-1, 0, 0), false) == -1,
                    "Inward depth ray ignored vanilla's extension across the loaded chunk boundary");
            });
            world.getServer().runOnServer(server -> {
                var player = server.getPlayerList().getPlayers().getFirst();
                floor(player);
                //? if >=26.2 {
                /*var cow = net.minecraft.world.entity.EntityTypes.COW.create(player.level(), net.minecraft.world.entity.EntitySpawnReason.COMMAND);
                *///?} else {
                var cow = net.minecraft.world.entity.EntityType.COW.create(player.level(), net.minecraft.world.entity.EntitySpawnReason.COMMAND);
                //?}
                require(cow != null, "Missing wildlife fixture");
                cow.snapTo(player.getX() + 4, player.getY(), player.getZ() + 3, 110, 0);
                cow.setNoAi(true);
                player.level().addFreshEntity(cow);
            });
            context.waitTicks(30);
            context.runOnClient(client -> {
                var geometry = new WorldGeometry(client.level);
                Vec eye = WorldGeometry.point(client.player.getEyePosition());
                require(geometry.clear(eye, eye), "The cramped first-person fallback was rejected");
                Vec body = WorldGeometry.point(client.player.position().add(0, .65, 0));
                Vec left = body.add(new Vec(-2, 0, 0)), right = body.add(new Vec(2, 0, 0));
                require(geometry.clear(left, left) && geometry.clear(right, right), "The crossing endpoints are obstructed");
                require(!geometry.clear(left, right), "A scenery pass crossed the rendered player model");
                Vec low = eye.add(new Vec(0, -.707, 0));
                require(!geometry.clear(low, low.add(new Vec(.28, 0, .28))),
                    "A low pass detached inside the player on leaving first person");
                var config = AfkCinematics.config();
                config.subject = CinematicConfig.Subject.SCENERY;
                config.shots = java.util.EnumSet.of(Shot.Type.DRIFT);
                config.wildlife = false;
            });
            start(context);
            for (int i = 0; i < 3; i++) {
                context.waitFor(client -> cameraOwner() instanceof CinematicSession session && session.settled(), 240);
                if (i == 2) break;
                int take = context.computeOnClient(client -> ((CinematicSession)cameraOwner()).take());
                context.runOnClient(client -> AfkCinematics.nextShot());
                context.waitFor(client -> cameraOwner() instanceof CinematicSession session && session.take() > take, 240);
            }
            context.runOnClient(client -> {
                AfkCinematics.config().wildlife = true;
                try {
                    var field = AfkCinematics.class.getDeclaredField("RANDOM");
                    field.setAccessible(true);
                    ((java.util.Random)field.get(null)).setSeed(3);
                } catch (ReflectiveOperationException exception) { throw new AssertionError(exception); }
                AfkCinematics.nextShot();
            });
            context.waitFor(client -> scene() != null && scene().animal() != null, 240);
            Scene wildlife = context.computeOnClient(client -> scene());
            context.runOnClient(client -> {
                var geometry = new WorldGeometry(client.level);
                require(geometry.available(wildlife, WorldGeometry.point(camera(client).position())), "Revealed wildlife has no live visible animal");
                var config = AfkCinematics.config();
                boolean gameLens = config.useGameFov;
                int fov = config.customFov;
                try {
                    config.useGameFov = false;
                    config.customFov = 30;
                    Vec live = wildlife.focus();
                    Vec previous = live.add(new Vec(2.35, 0, 0));
                    Vec eye = previous.add(new Vec(0, 0, -4.25));
                    var displaced = new Scene(previous, eye, Scene.Kind.WILDLIFE, 1, wildlife.animal());
                    require(geometry.visible(eye, live), "Displaced animal fixture has a blocked sightline");
                    require(!geometry.available(displaced, eye), "A clear ray allowed an animal outside the frame");
                } finally {
                    config.useGameFov = gameLens;
                    config.customFov = fov;
                }
                Vec anchor = WorldGeometry.point(client.player.position().add(0, client.player.getBbHeight() * .65, 0));
                for (int probe = 0; probe < 8; probe++) require(geometry.wildlife(anchor, 0, wildlife.animal().species(), probe) == null,
                    "The same species remained eligible for the next wildlife view");
            });
            context.takeScreenshot(net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions.of("afk-wildlife")
                .withDestinationDir(java.nio.file.Path.of(System.getProperty("afkcinematics.test.artifacts"))));
            // Move across the rendered frame. Looking at the old patch of ground must fail this check.
            Vec step = context.computeOnClient(client -> {
                double yaw = Math.toRadians(camera(client).yRot());
                return new Vec(Math.cos(yaw), 0, Math.sin(yaw));
            });
            world.getServer().runOnServer(server -> {
                var animal = server.overworld().getEntity(wildlife.animal().uuid());
                require(animal != null, "Wildlife fixture lost its server animal");
                animal.snapTo(animal.getX() + step.x(), animal.getY(), animal.getZ() + step.z(),
                    animal.getYRot(), animal.getXRot());
            });
            context.waitFor(client -> {
                require(scene() == wildlife, "A one-block step replaced the wildlife take");
                var animal = client.level.getEntity(wildlife.animal().id());
                require(animal != null && animal.getUUID().equals(wildlife.animal().uuid()), "Wildlife identity changed");
                Vec center = WorldGeometry.point(animal.getBoundingBox().getCenter());
                if (center.distance(wildlife.focus()) < .9) return false;
                var camera = camera(client);
                Pose view = new Pose(WorldGeometry.point(camera.position()), camera.yRot(), camera.xRot());
                var window = client.getWindow();
                double aspect = (double)window.getWidth() / Math.max(1, window.getHeight());
                require(ViewQuality.frames(view, center, animal.getBbWidth(), animal.getBbHeight(),
                    fieldOfView(client, true), aspect, AfkCinematics.config().letterbox), "The moving cow was cropped");
                return view.lookAhead(view.position().distance(center)).distance(center) < .2;
            }, 120);
            world.getServer().runOnServer(server -> {
                var animal = server.overworld().getEntity(wildlife.animal().uuid());
                require(animal != null, "Wildlife fixture lost its server animal");
                animal.discard();
            });
            context.waitFor(client -> scene() != null && scene().animal() == null && AfkCinematics.showing(), 240);
        } finally {
            context.runOnClient(client -> { AfkCinematics.stop(); focused = null; });
        }
    }

    private static Scene scene() {
        if (cameraOwner() == null) return null;
        try {
            var field = CinematicSession.class.getDeclaredField("scene");
            field.setAccessible(true);
            return (Scene)field.get(cameraOwner());
        } catch (ReflectiveOperationException exception) { throw new AssertionError(exception); }
    }
}
