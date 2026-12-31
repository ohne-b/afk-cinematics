package dev.ohneb.afkcinematics.client;

import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Scene;
import dev.ohneb.afkcinematics.core.Vec;
import dev.ohneb.afkcinematics.core.ViewQuality;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraft.world.phys.HitResult;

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
        if (index < 24) return surface(level, geometry, anchor, bearing, index);
        Vec vantage;
        double angle;
        if (index < 32) {
            vantage = original.position();
            angle = Math.toRadians(bearing + (index - 24) * 45);
        } else {
            int local = (index - 32) / 2;
            angle = Math.toRadians(bearing + local * 137.5);
            double radius = 6 + local % 3 * 3;
            vantage = anchor.add(new Vec(Math.sin(angle) * radius, (local / 3 % 3 - 1) * 8, Math.cos(angle) * radius));
            // A useful cavern viewpoint can face a wall on one side and open space on the other.
            angle += index % 2 == 0 ? Math.PI / 2 : -Math.PI / 2;
        }
        if (!inside(level, vantage) || !geometry.clear(vantage, vantage)) return null;
        Vec direction = new Vec(Math.sin(angle), -0.08, Math.cos(angle));
        direction = direction.scale(1 / direction.length());
        double distance = Math.min(12, depth(level, vantage, direction, false) - 0.5);
        if (distance < 3) return null;
        Vec focus = vantage.add(direction.scale(distance));
        if (!inside(level, focus) || !geometry.visible(vantage, focus)) return null;
        double quality = quality(level, vantage, focus, false, false);
        var scene = new Scene(focus, vantage, Scene.Kind.LANDSCAPE, quality);
        return quality > 0 && scene.near(anchor) ? scene : null;
    }

    private static Scene surface(ClientLevel level, WorldGeometry geometry, Vec anchor, double bearing, int index) {
        double angle = Math.toRadians(bearing + index % 8 * 45);
        double radius = index >= 16 ? 14 : index < 8 ? 8 : 16;
        int centerX = (int)Math.floor(anchor.x() + Math.sin(angle) * radius);
        int centerZ = (int)Math.floor(anchor.z() + Math.cos(angle) * radius);
        double viewAngle = angle + Math.PI + Math.toRadians(25);
        Vec direction = new Vec(Math.sin(viewAngle), 0, Math.cos(viewAngle));

        // On similar terrain prefer the center and two lateral views, then try the outer columns.
        boolean eastWest = Math.abs(direction.x()) > Math.abs(direction.z());
        var candidates = new ArrayList<Scene>(COLUMNS.length);
        for (int[] offset : COLUMNS) {
            int x = centerX + (eastWest ? offset[1] : offset[0]);
            int z = centerZ + (eastWest ? offset[0] : offset[1]);
            Scene scene = surfaceAt(level, anchor, x, z, index, direction);
            if (scene != null && scene.near(anchor) && inside(level, scene.vantage())) candidates.add(scene);
        }
        candidates.sort(Comparator.comparingDouble(Scene::interest).reversed());

        Scene best = null;
        int sampled = 0;
        for (Scene scene : candidates) {
            WorldGeometry view = geometry.forScene(scene);
            Vec eye = scene.vantage();
            if (!view.clear(eye, eye) || !view.visible(eye, scene.focus())) continue;
            boolean water = scene.kind() == Scene.Kind.WATER;
            double quality = quality(level, eye, scene.focus(), !water, water);
            double score = scene.interest() + quality;
            if (quality > 0 && (best == null || score > best.interest()))
                best = new Scene(scene.focus(), eye, scene.kind(), score);
            // Only clear candidates count towards the limit on nine-ray grids.
            if (++sampled == MAX_SURFACE_VIEWS) break;
        }
        return best;
    }

    private static Scene surfaceAt(ClientLevel level, Vec anchor, int x, int z, int index, Vec direction) {
        if (!level.getChunkSource().hasChunk(x >> 4, z >> 4)) return null;
        // WORLD_SURFACE is sent with the chunk; this does not build a new heightmap.
        int y = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1;
        if (Math.abs(y - anchor.y()) > 51) return null;
        BlockPos block = new BlockPos(x, y, z);
        BlockState state = level.getBlockState(block);
        if (state.isAir() || state.is(Blocks.BEDROCK)) return null;
        FluidState fluid = state.getFluidState();
        if (!fluid.isEmpty() && !fluid.is(FluidTags.WATER)) return null;
        boolean aerial = index >= 16;
        boolean low = !aerial && index % 2 == 1;
        if (low) {
            if (fluid.is(FluidTags.WATER)) return underwater(level, block, direction);
            block = ground(level, block);
            if (block == null) return null;
            state = level.getBlockState(block);
        }
        var shape = state.getVisualShape(level, block, CollisionContext.empty());
        double top = shape.isEmpty() ? .3 : shape.max(Direction.Axis.Y);
        if (!fluid.isEmpty()) top = Math.max(top, fluid.getHeight(level, block));
        Vec target = new Vec(x + .5, block.getY() + top + .35, z + .5);
        double distance = aerial ? (index % 2 == 0 ? 18 : 22) : low ? 8 : 12;
        double elevation = aerial ? (index % 2 == 0 ? 10 : 14) : low ? .3 : 2;
        Vec eye = target.add(direction.scale(distance));
        BlockPos column = BlockPos.containing(eye.x(), eye.y(), eye.z());
        if (!level.getChunkSource().hasChunk(column.getX() >> 4, column.getZ() >> 4)) return null;
        double floor = level.getHeight(Heightmap.Types.WORLD_SURFACE, column.getX(), column.getZ());
        if (low) {
            BlockPos ground = ground(level, new BlockPos(column.getX(), (int)floor - 1, column.getZ()));
            if (ground == null) return null;
            var floorShape = level.getBlockState(ground).getVisualShape(level, ground, CollisionContext.empty());
            floor = ground.getY() + (floorShape.isEmpty() ? 1 : floorShape.max(Direction.Axis.Y));
        }
        Vec vantage = new Vec(eye.x(), Math.max(eye.y() + elevation, floor + (low ? .6 : 1.5)), eye.z());
        Scene.Kind kind = aerial ? Scene.Kind.AERIAL : low ? Scene.Kind.GROUND : Scene.Kind.LANDSCAPE;
        return new Scene(target, vantage, kind, interest(state) * .08 + (low ? .75 : 0));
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

    private static Scene underwater(ClientLevel level, BlockPos surface, Vec direction) {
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
            Vec focus = new Vec(block.getX() + .5, floor + 1, block.getZ() + .5);
            Vec eye = focus.add(direction.scale(6));
            Vec vantage = new Vec(eye.x(), Math.min(waterTop - 1.2, focus.y() + 1.3), eye.z());
            return new Scene(focus, vantage, Scene.Kind.WATER, 1.5);
        }
        return null;
    }

    static double quality(ClientLevel level, Vec vantage, Vec focus, boolean outdoors, boolean water) {
        var client = Minecraft.getInstance();
        var window = client.getWindow();
        Pose pose = Pose.lookingAt(vantage, focus);
        double aspect = (double)window.getWidth() / Math.max(1, window.getHeight());
        Vec[] rays = ViewQuality.directions(pose, AfkCinematics.config().fieldOfView(client.options.fov().get()),
            aspect, AfkCinematics.config().letterbox);
        double[] depths = new double[rays.length];
        for (int i = 0; i < rays.length; i++) {
            double distance = depth(level, vantage, rays[i], water);
            depths[i] = ViewQuality.forwardDepth(rays[4], rays[i], distance);
        }
        return ViewQuality.score(depths, pose.pitch(), outdoors);
    }

    static double depth(ClientLevel level, Vec vantage, Vec direction, boolean water) {
        Vec end = vantage.add(direction.scale(ViewQuality.RANGE));
        int minX = (int)Math.floor(Math.min(vantage.x(), end.x())) >> 4;
        int maxX = (int)Math.floor(Math.max(vantage.x(), end.x())) >> 4;
        int minZ = (int)Math.floor(Math.min(vantage.z(), end.z())) >> 4;
        int maxZ = (int)Math.floor(Math.max(vantage.z(), end.z())) >> 4;
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                if (!level.getChunkSource().hasChunk(x, z)) return -1;
            }
        }
        // These bounded rays rank the view; WorldGeometry independently proves safety.
        var hit = level.clip(new ClipContext(WorldGeometry.vector(vantage), WorldGeometry.vector(end),
            ClipContext.Block.VISUAL, ClipContext.Fluid.ANY, CollisionContext.empty()) {
            @Override public VoxelShape getFluidShape(FluidState fluid, BlockGetter world, BlockPos position) {
                return water && fluid.is(FluidTags.WATER) ? Shapes.empty() : super.getFluidShape(fluid, world, position);
            }
        });
        return hit.getType() == HitResult.Type.MISS ? ViewQuality.RANGE
            : hit.getLocation().distanceTo(WorldGeometry.vector(vantage));
    }

    private static boolean inside(ClientLevel level, Vec point) {
        BlockPos block = BlockPos.containing(point.x(), point.y(), point.z());
        return !level.isOutsideBuildHeight(block) && level.getChunkSource().hasChunk(block.getX() >> 4, block.getZ() >> 4);
    }

    private static double interest(BlockState state) {
        if (state.getFluidState().is(FluidTags.WATER)) return 6;
        if (state.is(BlockTags.LEAVES) || state.is(BlockTags.FLOWERS)) return 5;
        if (state.is(BlockTags.LOGS)) return 4;
        if (state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.MOSS_BLOCK) || state.is(Blocks.SNOW_BLOCK)
            || state.is(Blocks.SAND) || state.is(Blocks.ICE)) return 3;
        return 1;
    }
}
