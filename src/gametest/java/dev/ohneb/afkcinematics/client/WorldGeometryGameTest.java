package dev.ohneb.afkcinematics.client;

import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Shot;
import dev.ohneb.afkcinematics.core.Vec;
import dev.ohneb.afkcinematics.core.scenery.ViewQuality;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.piston.MovingPistonBlock;
import net.minecraft.world.phys.Vec3;

import static dev.ohneb.afkcinematics.client.TestSupport.*;

@SuppressWarnings("UnstableApiUsage")
public final class WorldGeometryGameTest implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext context) {
        configure(context);
        try (var world = context.worldBuilder().create()) {
            // The fluid checks cast a full-length ray east. World entry guarantees
            // the spawn chunk before it guarantees the far end of that ray.
            context.waitFor(client -> {
                var start = Vec3.atCenterOf(client.player.blockPosition().above(5));
                return WorldGeometry.loadedForClip(client.level, start, start.add(ViewQuality.RANGE, 0, 0));
            }, 200);
            context.runOnClient(client -> {
                var origin = client.player.blockPosition().above(5);
                var oldState = client.level.getBlockState(origin);
                var point = new Vec(origin.getX() - 0.5, origin.getY() + 0.5, origin.getZ() + 0.5);
                var geometry = new WorldGeometry(client.level);
                require(geometry.clear(point, point), "Fixture did not start in empty air");
                require(geometry.visible(point, point), "A stationary point in empty air was occluded");
                require(!geometry.visible(point, point, -0.1) && !geometry.clear(point, point, Double.NaN),
                    "Invalid padding bypassed terrain validation");
                checkChunkBoundary(client.level, geometry, origin);
                try {
                    checkPiston(client.level, origin, geometry, point);
                    client.level.removeBlockEntity(origin);
                    Vec center = point.add(new Vec(1, 0, 0));
                    checkFluids(client.level, origin, geometry, point, center);
                    client.level.setBlock(origin, Blocks.STONE.defaultBlockState(), 3);
                    require(!geometry.visible(center, center), "Zero-length sightline inside a solid was accepted");
                    require(!geometry.visible(center, center.add(new Vec(1e-8, 0, 0))), "Very short sightline missed a solid");
                    require(!geometry.visible(point, point.add(new Vec(.5, 0, 0))), "Sightline ended on a solid face");
                    require(!geometry.visible(center, center, 0.1), "Zero-length sightline inside a block was accepted");
                    require(!geometry.visible(center, center.add(new Vec(2, 0, 0)), 0.1),
                        "Sightline starting inside a block was accepted");
                    var tangent = new Vec(origin.getX() + 1.125, origin.getY() + 0.5, origin.getZ() - 1);
                    require(!geometry.visible(tangent, tangent.add(new Vec(0, 0, 3)), 0.125),
                        "Sightline grazing an expanded shape boundary was accepted");
                    var window = client.getWindow();
                    double aspect = (double)window.getWidth() / Math.max(1, window.getHeight());
                    checkCorner(geometry, center, AfkCinematics.config().cameraRadius(aspect, WorldLens.widest(client)));
                    checkDiagonals(geometry, center, false);
                    Shot shot = checkCrane(geometry, origin);
                    client.level.setBlock(origin, Blocks.AIR.defaultBlockState(), 3);
                    checkDiagonals(geometry, center, true);
                    require(geometry.valid(shot, shot.start()), "Unobstructed crane shot was rejected");
                } finally {
                    client.level.removeBlockEntity(origin);
                    client.level.setBlock(origin, oldState, 3);
                }
            });
        }
        context.runOnClient(client -> focused = null);
    }

    private static void checkPiston(ClientLevel level, BlockPos origin, WorldGeometry geometry, Vec point) {
        var moving = Blocks.MOVING_PISTON.defaultBlockState().setValue(MovingPistonBlock.FACING, Direction.EAST);
        level.setBlock(origin, moving, 3);
        level.setBlockEntity(MovingPistonBlock.newMovingBlockEntity(origin, moving,
            Blocks.STONE.defaultBlockState(), Direction.EAST, true, false));
        require(!geometry.clear(point, point), "Camera missed a piston shape extending from the adjacent block");
        require(!geometry.clear(point.add(new Vec(0, 0, -2)), point.add(new Vec(0, 0, 2))),
            "A moving camera crossed an extended piston");
        require(!geometry.visible(point.add(new Vec(0, 0, -2)), point.add(new Vec(0, 0, 2))),
            "Sightline missed a moving shape whose owning block is outside the ray");
        require(!geometry.visible(point.add(new Vec(0, 0, -2)), point.add(new Vec(0, 0, 2)), 0.1),
            "Swept sightline missed a moving shape from the neighboring block");
    }

    private static void checkFluids(ClientLevel level, BlockPos origin, WorldGeometry geometry, Vec point, Vec wet) {
        level.setBlock(origin, Blocks.WATER.defaultBlockState(), 3);
        require(geometry.clear(point, point), "Adjacent water blocked a camera volume outside the fluid");
        require(!geometry.clear(point, point, 0.3), "Curved camera margin missed adjacent water");
        require(geometry.visible(point.add(new Vec(0, 0, -2)), point.add(new Vec(0, 0, 2))),
            "Adjacent water blocked an outside sightline");
        require(!geometry.visible(point.add(new Vec(0, 0, -2)), point.add(new Vec(0, 0, 2)), 0.6),
            "Swept sightline margin missed adjacent water");
        require(!geometry.clear(wet, wet), "Camera volume was allowed inside water");
        require(!geometry.visible(wet, wet), "A dry sightline inside water was accepted");
        var underwater = new WorldGeometry(level, true);
        require(underwater.clear(wet, wet), "Underwater volume rejected clear water");
        require(underwater.visible(wet, wet.add(new Vec(0.1, 0, 0)), 0.05), "Water blocked an underwater sightline");
        var nearSurface = wet.add(new Vec(0, 0.2, 0));
        require(!underwater.clear(wet, nearSurface), "Camera corners breached the water inside a partially filled cell");
        require(geometry.forScene(null).clear(wet, nearSurface), "A player camera could not straddle the waterline");
        require(!underwater.clear(wet, wet.add(new Vec(0, 0.5, 0))), "Underwater drive breached the surface");
        require(!underwater.clear(wet, wet, 0.3), "Curve margin escaped its water volume");
        require(!underwater.clear(point, point), "Underwater volume accepted air");
        double depth = WorldScenery.depth(level, wet, new Vec(1, 0, 0), true);
        require(depth > 1, "Expected clear water along the loaded ray, got depth " + depth);
        level.setBlock(origin, Blocks.LAVA.defaultBlockState(), 3);
        require(!underwater.clear(wet, wet) && !underwater.visible(wet, wet.add(new Vec(0.1, 0, 0)), 0.05),
            "Underwater geometry accepted lava");
        require(WorldScenery.depth(level, wet, new Vec(1, 0, 0), true) < 1,
            "Underwater ranking ignored lava");
        level.setBlock(origin, Blocks.OAK_SLAB.defaultBlockState()
            .setValue(net.minecraft.world.level.block.SlabBlock.WATERLOGGED, true), 3);
        require(!underwater.clear(wet, wet), "Underwater volume clipped a waterlogged solid");
        Vec aboveSlab = wet.add(new Vec(0, .2, 0));
        require(underwater.visible(aboveSlab, aboveSlab, .1), "Water above a slab counted as solid");
        require(!underwater.visible(aboveSlab, aboveSlab, .25), "Padded sightline crossed the slab below it");
    }

    private static Shot checkCrane(WorldGeometry geometry, BlockPos origin) {
        var shift = new Vec(origin.getX() - 2, origin.getY() - 70, origin.getZ() + 15);
        var focus = new Vec(2.5, 70.35, -16.5).add(shift);
        // A recorded crane shot grazed a leaf corner between the sixteen planning samples.
        var shot = new Shot(Shot.Type.CRANE,
            new Vec(-0.23616114660534882, 72.85, -8.982459033712733).add(shift),
            new Vec(-0.04822262244816722, 73.68999999999998, -8.914055005047599).add(shift),
            new Vec(0.13971590170901482, 74.05, -8.845650976382466).add(shift),
            focus, focus, 14.8045577545392);
        for (int sample = 0; sample <= 16; sample++) {
            require(geometry.visible(recordedPoint(shot, sample / 16.0), focus),
                "Fixture no longer falls between the original visibility samples");
        }
        require(!geometry.visible(recordedPoint(shot, 0.525), focus),
            "Fixture did not reproduce the brief corner occlusion");
        require(!geometry.valid(shot, shot.start()), "Planner accepted an occlusion between samples");
        return shot;
    }

    private static void checkChunkBoundary(ClientLevel level, WorldGeometry geometry, BlockPos origin) {
        int x = origin.getX() >> 4, z = origin.getZ() >> 4;
        int edge = x;
        while (edge > x - 64 && level.getChunkSource().hasChunk(edge - 1, z)) edge--;
        require(edge > x - 64, "Fixture did not find the west edge of the chunk cache");
        Vec interior = new Vec((edge << 4) + 8.5, origin.getY() + 10, (z << 4) + 8.5);
        Vec lastCell = interior.subtract(new Vec(8, 0, 0));
        require(geometry.clear(interior, interior), "Fixture did not start inside the loaded area");
        require(WorldScenery.depth(level, interior, new Vec(-1, 0, 0), true) == -1,
            "An unloaded depth ray was treated as a measured surface");
        require(!geometry.clear(interior, lastCell), "Camera sweep ignored an unloaded shape owner at its destination");
        require(!geometry.visible(interior, lastCell), "Sightline ignored an unloaded shape owner at its destination");
        Vec tangent = lastCell.add(new Vec(.5, 0, 0));
        require(!geometry.visible(interior, tangent), "Sightline did not check both owners at a grid plane");
    }

    private static void checkCorner(WorldGeometry geometry, Vec center, double radius) {
        // The exact sweep misses the corner by .05 on each axis. A box around one step overlaps it.
        Vec closest = center.subtract(new Vec(.55 + radius, 0, .55 + radius));
        Vec diagonal = new Vec(1.6, 0, -1.6);
        Vec from = closest.subtract(diagonal), to = closest.add(diagonal);
        require(geometry.clear(from, to) && geometry.clear(to, from), "A safe diagonal was blocked near a corner");
        require(!geometry.clear(from, to, .1), "The swept curve margin clipped a corner");
        require(geometry.visible(from, to, radius) && !geometry.visible(from, to, radius + .1),
            "The padded sightline missed the corner threshold");
    }

    private static void checkDiagonals(WorldGeometry geometry, Vec center, boolean open) {
        for (int x : new int[]{-3, 3}) {
            for (int z : new int[]{-4, 4}) {
                Vec offset = new Vec(x, 2, z);
                Vec from = center.subtract(offset), to = center.add(offset);
                require(geometry.clear(from, to) == open && geometry.clear(to, from) == open,
                    "Wrong camera sweep along " + offset);
                require(geometry.visible(from, to) == open && geometry.visible(to, from) == open,
                    "Wrong sightline along " + offset);
            }
        }
    }

    private static Vec recordedPoint(Shot shot, double time) {
        // Preserve the original failure's timing independently of the current motion profile.
        return shot.path().at(Pose.ease(time));
    }
}
