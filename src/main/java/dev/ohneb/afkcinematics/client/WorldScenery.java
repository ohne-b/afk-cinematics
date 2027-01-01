package dev.ohneb.afkcinematics.client;

import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Scene;
import dev.ohneb.afkcinematics.core.Vec;
import dev.ohneb.afkcinematics.core.scenery.LocalProbe;
import dev.ohneb.afkcinematics.core.scenery.SurfaceProbe;
import dev.ohneb.afkcinematics.core.scenery.SurfaceProbe.Column;
import dev.ohneb.afkcinematics.core.scenery.SurfaceProbe.Cover;
import dev.ohneb.afkcinematics.core.scenery.ViewQuality;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.ArrayList;
import java.util.Comparator;

final class WorldScenery {
    private static final int MAX_SURFACE_VIEWS = 3;
    private static final int MAX_WATER_DEPTH = 32;
    private static final int[][] COLUMNS = {
        {0, 0}, {-2, 0}, {2, 0}, {0, -2}, {0, 2}, {-2, -2}, {2, 2}, {-2, 2}, {2, -2}
    };

    private WorldScenery() { }

    static Scene probe(ClientLevel level, WorldGeometry geometry, Vec anchor, Pose original, double bearing, int index) {
        if (index < SurfaceProbe.COUNT) return surface(level, geometry, anchor, SurfaceProbe.at(anchor, bearing, index));
        LocalProbe probe = LocalProbe.at(anchor, original, bearing, index);
        Vec vantage = probe.vantage();
        if (!inside(level, vantage) || !geometry.clear(vantage, vantage)) return null;
        double center = depth(level, vantage, probe.direction(), false);
        Vec focus = probe.focus(center);
        if (focus == null || !inside(level, focus) || !geometry.visible(vantage, focus)) return null;
        double quality = quality(level, Pose.lookingAt(vantage, focus), false, false, center);
        if (quality <= 0) return null;
        // Favor pools of torch, lava or glowstone light in a cavern. Skylight gets no bonus.
        int light = level.getBrightness(LightLayer.BLOCK, BlockPos.containing(focus.x(), focus.y(), focus.z()));
        var scene = new Scene(focus, vantage, Scene.Kind.LANDSCAPE, quality + light / 15.0);
        return scene.near(anchor) ? scene : null;
    }

    private static Scene surface(ClientLevel level, WorldGeometry geometry, Vec anchor, SurfaceProbe probe) {
        int centerX = (int)Math.floor(probe.center().x());
        int centerZ = (int)Math.floor(probe.center().z());
        // On similar terrain prefer the center and two lateral views, then try the outer columns.
        boolean eastWest = Math.abs(probe.direction().x()) > Math.abs(probe.direction().z());
        var patch = new ArrayList<Column>(COLUMNS.length);
        for (int[] offset : COLUMNS) {
            int x = centerX + (eastWest ? offset[1] : offset[0]);
            int z = centerZ + (eastWest ? offset[0] : offset[1]);
            Column column = surfaceAt(level, anchor, x, z, probe.kind() == Scene.Kind.GROUND);
            if (column != null) patch.add(column);
        }
        var candidates = new ArrayList<Scene>(patch.size());
        for (Column point : patch) candidates.add(probe.frame(point, patch));
        candidates.sort(Comparator.comparingDouble(Scene::interest).reversed());

        Scene best = null;
        int sampled = 0;
        for (Scene candidate : candidates) {
            if (!candidate.near(anchor) || !inside(level, candidate.vantage())) continue;
            Scene scene = aboveTerrain(level, candidate);
            if (scene == null || !scene.near(anchor) || !inside(level, scene.vantage())) continue;
            WorldGeometry view = geometry.forScene(scene);
            Vec eye = scene.vantage();
            if (!view.clear(eye, eye) || !view.visible(eye, scene.focus())) continue;
            boolean water = scene.kind() == Scene.Kind.WATER;
            double quality = quality(level, Pose.lookingAt(eye, scene.focus()), !water, water);
            double score = scene.interest() + quality;
            if (quality > 0 && (best == null || score > best.interest()))
                best = new Scene(scene.focus(), eye, scene.kind(), score);
            // Only clear candidates count towards the limit on nine-ray grids.
            if (++sampled == MAX_SURFACE_VIEWS) break;
        }
        return best;
    }

    private static Column surfaceAt(ClientLevel level, Vec anchor, int x, int z, boolean low) {
        if (!level.getChunkSource().hasChunk(x >> 4, z >> 4)) return null;
        // WORLD_SURFACE is sent with the chunk; this does not build a new heightmap.
        int y = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1;
        if (Math.abs(y - anchor.y()) > 51) return null;
        BlockPos block = new BlockPos(x, y, z);
        BlockState state = level.getBlockState(block);
        if (state.isAir() || state.is(Blocks.BEDROCK)) return null;
        FluidState fluid = state.getFluidState();
        if (!fluid.isEmpty() && !fluid.is(FluidTags.WATER)) return null;
        if (low) {
            if (fluid.is(FluidTags.WATER)) return underwater(level, block);
            block = ground(level, block);
            if (block == null) return null;
            state = level.getBlockState(block);
        }
        var shape = state.getVisualShape(level, block, CollisionContext.empty());
        double top = shape.isEmpty() ? .3 : shape.max(Direction.Axis.Y);
        if (!fluid.isEmpty()) top = Math.max(top, fluid.getHeight(level, block));
        return new Column(new Vec(x + .5, block.getY() + top, z + .5), cover(state));
    }

    private static Scene aboveTerrain(ClientLevel level, Scene scene) {
        if (scene.kind() == Scene.Kind.WATER) return scene;
        Vec eye = scene.vantage();
        BlockPos column = BlockPos.containing(eye.x(), eye.y(), eye.z());
        double floor = level.getHeight(Heightmap.Types.WORLD_SURFACE, column.getX(), column.getZ());
        boolean low = scene.kind() == Scene.Kind.GROUND;
        if (low) {
            BlockPos ground = ground(level, new BlockPos(column.getX(), (int)floor - 1, column.getZ()));
            if (ground == null) return null;
            var floorShape = level.getBlockState(ground).getVisualShape(level, ground, CollisionContext.empty());
            floor = ground.getY() + (floorShape.isEmpty() ? 1 : floorShape.max(Direction.Axis.Y));
        }
        double minimum = floor + (low ? .6 : 1.5);
        if (eye.y() >= minimum) return scene;
        return new Scene(scene.focus(), new Vec(eye.x(), minimum, eye.z()), scene.kind(), scene.interest());
    }

    private static BlockPos ground(ClientLevel level, BlockPos top) {
        for (int depth = 0; depth < 24; depth++) {
            BlockPos block = top.below(depth);
            if (level.isOutsideBuildHeight(block)) return null;
            BlockState state = level.getBlockState(block);
            if (!state.getFluidState().isEmpty()) return null;
            if (!state.is(BlockTags.LEAVES) && !state.is(BlockTags.LOGS)
                && !state.getCollisionShape(level, block, CollisionContext.empty()).isEmpty()) return block;
        }
        return null;
    }

    private static Column underwater(ClientLevel level, BlockPos surface) {
        double waterTop = surface.getY() + level.getFluidState(surface).getHeight(level, surface);
        // Follow a continuous column of water down to a visible floor, even beyond the shallows.
        for (int depth = 1; depth <= MAX_WATER_DEPTH; depth++) {
            BlockPos block = surface.below(depth);
            if (level.isOutsideBuildHeight(block)) return null;
            BlockState state = level.getBlockState(block);
            FluidState fluid = state.getFluidState();
            if (fluid.is(FluidTags.WATER)) continue;
            if (depth < 3 || !fluid.isEmpty()) return null;
            var shape = state.getVisualShape(level, block, CollisionContext.empty());
            if (shape.isEmpty()) return null;
            double floor = block.getY() + shape.max(Direction.Axis.Y);
            return new Column(new Vec(block.getX() + .5, waterTop, block.getZ() + .5), Cover.WATER, floor);
        }
        return null;
    }

    static double quality(ClientLevel level, Pose pose, boolean outdoors, boolean water) {
        return quality(level, pose, outdoors, water, Double.NaN);
    }

    private static double quality(ClientLevel level, Pose pose, boolean outdoors, boolean water, double center) {
        var client = Minecraft.getInstance();
        var window = client.getWindow();
        double aspect = (double)window.getWidth() / Math.max(1, window.getHeight());
        Vec[] rays = ViewQuality.directions(pose, AfkCinematics.config().fieldOfView(client.options.fov().get()),
            aspect, AfkCinematics.config().letterbox);
        double[] depths = new double[rays.length];
        for (int i = 0; i < rays.length; i++) {
            // Local probes already clipped the center ray when placing their focus.
            double distance = i == 4 && Double.isFinite(center) ? center : depth(level, pose.position(), rays[i], water);
            depths[i] = ViewQuality.forwardDepth(rays[4], rays[i], distance);
        }
        return ViewQuality.score(depths, pose.pitch(), outdoors);
    }

    static double depth(ClientLevel level, Vec vantage, Vec direction, boolean water) {
        var start = WorldGeometry.vector(vantage);
        var end = WorldGeometry.vector(vantage.add(direction.scale(ViewQuality.RANGE)));
        if (!WorldGeometry.loadedForClip(level, start, end)) return -1;
        // These bounded rays rank the view; WorldGeometry independently proves safety.
        var hit = level.clip(new ClipContext(start, end, ClipContext.Block.VISUAL, ClipContext.Fluid.ANY,
            CollisionContext.empty()) {
            @Override public VoxelShape getFluidShape(FluidState fluid, BlockGetter world, BlockPos position) {
                return water && fluid.is(FluidTags.WATER) ? Shapes.empty() : super.getFluidShape(fluid, world, position);
            }
        });
        return hit.getType() == HitResult.Type.MISS ? ViewQuality.RANGE : hit.getLocation().distanceTo(start);
    }

    private static boolean inside(ClientLevel level, Vec point) {
        BlockPos block = BlockPos.containing(point.x(), point.y(), point.z());
        return !level.isOutsideBuildHeight(block) && level.getChunkSource().hasChunk(block.getX() >> 4, block.getZ() >> 4);
    }

    private static Cover cover(BlockState state) {
        if (state.getFluidState().is(FluidTags.WATER)) return Cover.WATER;
        if (state.is(BlockTags.LEAVES) || state.is(BlockTags.LOGS)) return Cover.TREES;
        return state.is(BlockTags.FLOWERS) ? Cover.FLOWERS : Cover.GROUND;
    }
}
