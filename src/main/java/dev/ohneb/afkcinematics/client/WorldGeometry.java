package dev.ohneb.afkcinematics.client;

import dev.ohneb.afkcinematics.core.Geometry;
import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Projection;
import dev.ohneb.afkcinematics.core.Scene;
import dev.ohneb.afkcinematics.core.Vec;
import dev.ohneb.afkcinematics.core.scenery.ViewQuality;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

public final class WorldGeometry implements Geometry {
    /** Inside this radius vanilla can omit the selected player model. */
    public static final double DETACH_DISTANCE = .8;
    private enum Medium { DRY, SUBMERGED, PLAYER }
    private static final Direction.Axis[] AXES = Direction.Axis.values();
    private final ClientLevel level;
    private final Medium medium;
    private final WorldGeometry[] views;
    private Vec renderedPlayer;
    private java.util.List<Mob> animals = java.util.List.of();

    public WorldGeometry(ClientLevel level) { this(level, false); }

    public WorldGeometry(ClientLevel level, boolean water) {
        this(level, water ? Medium.SUBMERGED : Medium.DRY, new WorldGeometry[Medium.values().length]);
    }

    private WorldGeometry(ClientLevel level, Medium medium, WorldGeometry[] views) {
        this.level = level;
        this.medium = medium;
        this.views = views;
        views[medium.ordinal()] = this;
    }

    @Override public WorldGeometry forScene(Scene scene) {
        // A player view may straddle the surface; underwater scenery must remain submerged.
        Medium selected = scene != null && scene.kind() == Scene.Kind.SLEEP ? Medium.DRY
            : scene == null || !scene.scenery() ? Medium.PLAYER
            : scene.kind() == Scene.Kind.WATER ? Medium.SUBMERGED : Medium.DRY;
        var view = views[selected.ordinal()];
        return view != null ? view : new WorldGeometry(level, selected, views);
    }

    @Override public Scene scenery(Vec anchor, Pose original, double bearing, int probe) {
        return WorldScenery.probe(level, this, anchor, original, bearing, probe);
    }

    private static boolean eligible(Mob animal) {
        var category = animal.getType().getCategory();
        return (category == MobCategory.CREATURE || category == MobCategory.AMBIENT)
            && animal.isAlive() && !animal.isInvisible() && !animal.isPassenger() && !animal.hasCustomName()
            && animal.getTarget() == null && !animal.isInWater();
    }

    private static String species(Mob animal) {
        return BuiltInRegistries.ENTITY_TYPE.getKey(animal.getType()).toString();
    }

    @Override public Scene wildlife(Vec anchor, double bearing, String lastSpecies, int probe) {
        if (probe == 0) {
            var area = new AABB(vector(anchor), vector(anchor)).inflate(18, 8, 18);
            animals = level.getEntitiesOfClass(Mob.class, area, animal -> eligible(animal)
                && animal.getDeltaMovement().lengthSqr() < .025 && !species(animal).equals(lastSpecies))
                .stream().limit(8).toList();
        }
        if (animals.isEmpty()) return null;
        Mob animal = animals.get(probe % animals.size());
        var live = target(animal);
        Vec focus = live.focus();
        Vec camera = live.vantage(bearing, probe);
        if (!clear(camera, camera) || !visible(camera, focus, .15)) return null;
        double quality = WorldScenery.quality(level, Pose.lookingAt(camera, focus), false, false);
        if (quality < 4) return null;
        return new Scene(focus, camera, Scene.Kind.WILDLIFE, quality,
            new Scene.Animal(animal.getId(), animal.getUUID(), species(animal)));
    }

    @Override public boolean available(Scene scene, Vec camera) {
        if (scene != null && scene.kind() == Scene.Kind.SLEEP)
            return frames(camera, scene.focus(), scene.focus(), 1.8, .6);
        if (scene == null || scene.animal() == null) return true;
        var live = wildlifeTarget(scene, camera);
        return live != null && frames(camera, scene.focus(), live.center(), live.width(), live.height());
    }

    private static WildlifeTarget target(Mob animal) {
        return new WildlifeTarget(point(animal.getBoundingBox().getCenter()), animal.getBbWidth(), animal.getBbHeight());
    }

    @Override public WildlifeTarget wildlifeTarget(Scene scene, Vec camera) {
        if (scene == null || scene.animal() == null || !(level.getEntity(scene.animal().id()) instanceof Mob animal)
            || !animal.getUUID().equals(scene.animal().uuid()) || !eligible(animal)) return null;
        var block = animal.blockPosition();
        if (!level.getChunkSource().hasChunk(block.getX() >> 4, block.getZ() >> 4)) return null;
        var live = target(animal);
        if (live.center().distance(scene.focus()) >= 2.5 || !visible(camera, live.center())) return null;
        return live;
    }

    private static boolean frames(Vec camera, Vec focus, Vec center, double width, double height) {
        var client = Minecraft.getInstance();
        var window = client.getWindow();
        double aspect = (double)window.getWidth() / Math.max(1, window.getHeight());
        var config = AfkCinematics.config();
        return ViewQuality.frames(Pose.lookingAt(camera, focus), center, width, height,
            config.fieldOfView(WorldLens.narrowest(client)), aspect, config.letterbox);
    }

    @Override public double baseFov() { return Minecraft.getInstance().options.fov().get(); }

    void renderedPlayer(Vec point) { forScene(null).renderedPlayer = point; }

    @Override public Vec playerSubject(Vec original) {
        Vec live = forScene(null).renderedPlayer;
        return live == null ? original : live;
    }

    @Override public Vec[] playerTargets(Vec subject, boolean fullBody) {
        var player = Minecraft.getInstance().player;
        if (player == null || player.level() != level) return Geometry.super.playerTargets(subject, fullBody);
        // The subject is 65% of the way up the rendered body, which can differ
        // from the latest tick position while the player floats in water.
        double height = player.getBbHeight();
        Vec eyes = subject.add(new Vec(0, player.getEyeHeight() - Projection.PLAYER_ANCHOR * height, 0));
        if (!fullBody) return new Vec[]{subject, eyes};
        // Check just above the feet so the padded sightline can clear the floor.
        Vec shins = subject.add(new Vec(0, -.5 * height, 0));
        return new Vec[]{subject, eyes, shins};
    }

    @Override public double viewQuality(Pose view) {
        Vec point = view.position();
        BlockPos block = BlockPos.containing(point.x(), point.y(), point.z());
        if (!level.getChunkSource().hasChunk(block.getX() >> 4, block.getZ() >> 4)) return 0;
        var fluid = level.getFluidState(block);
        boolean water = fluid.is(FluidTags.WATER) && point.y() < block.getY() + fluid.getHeight(level, block);
        return WorldScenery.quality(level, view, level.canSeeSky(block), water);
    }

    @Override
    public boolean clear(Vec from, Vec to, double margin) {
        var client = Minecraft.getInstance();
        var window = client.getWindow();
        double aspect = (double)window.getWidth() / Math.max(1, window.getHeight());
        double radius = AfkCinematics.config().cameraRadius(aspect, WorldLens.widest(client));
        if (radius > 1) return false; // Avoid unbounded volume scans in an extremely flat window.
        Vec3 start = vector(from), end = vector(to);
        double distance = start.distanceTo(end);
        if (distance > 16 || !(margin >= 0 && margin <= 16)) return false;
        double padding = radius + margin;
        // A scenery pass can sweep through the idle player even in empty terrain.
        // Keep the eye-level fallback while the entire segment stays in first person.
        var player = client.player;
        if (medium != Medium.PLAYER && player != null && player.level() == level
            && intersects(player.getBoundingBox().inflate(padding), start, end)) {
            Vec3 eye = player.getEyePosition();
            if (client.getCameraEntity() != player
                || Math.max(eye.distanceTo(start), eye.distanceTo(end)) + margin >= DETACH_DISTANCE) return false;
        }
        return level.getWorldBorder().isWithinBounds(new AABB(start, end).inflate(padding))
            && trace(start, end, distance, padding, medium == Medium.SUBMERGED);
    }

    @Override
    public boolean visible(Vec camera, Vec subject, double margin) {
        Vec3 start = vector(camera), end = vector(subject);
        double distance = start.distanceTo(end);
        return margin >= 0 && distance + 2 * margin <= 32 && trace(start, end, distance, margin, false);
    }

    // Intersect the entire segment with expanded shapes. Short sections only bound the block search.
    private boolean trace(Vec3 start, Vec3 end, double distance, double padding, boolean submerged) {
        int steps = Math.max(1, (int)Math.ceil(distance));
        var block = new BlockPos.MutableBlockPos();
        Bounds visited = null;
        Vec3 previous = start;
        for (int step = 1; step <= steps; step++) {
            Vec3 next = step == steps ? end : start.lerp(end, (double)step / steps);
            Bounds bounds = new Bounds(new AABB(previous, next).inflate(padding));
            if (!bounds.loaded(level)) return false;
            for (int x = bounds.minX; x <= bounds.maxX; x++) {
                for (int z = bounds.minZ; z <= bounds.maxZ; z++) {
                    for (int y = bounds.minY; y <= bounds.maxY; y++) {
                        // Bounds advance monotonically on each axis, so cells cannot re-enter.
                        if (visited != null && visited.contains(x, y, z)) continue;
                        if (blocked(block.set(x, y, z), start, end, padding, submerged)) return false;
                    }
                }
            }
            visited = bounds;
            previous = next;
        }
        return true;
    }

    private boolean blocked(BlockPos block, Vec3 start, Vec3 end, double padding, boolean submerged) {
        var state = level.getBlockState(block);
        if (state.isAir() && !submerged) return false;
        if (intersects(state.getVisualShape(level, block, CollisionContext.empty()), block, start, end, padding)) return true;
        var fluid = state.getFluidState();
        if (submerged) {
            // The part above the water surface is forbidden, including a whole cell of air or lava.
            double height = fluid.is(FluidTags.WATER) ? fluid.getHeight(level, block) : 0;
            return height < 1 && intersects(new AABB(block).setMinY(block.getY() + height).inflate(padding), start, end);
        }
        return !fluid.isEmpty() && (medium == Medium.DRY || !fluid.is(FluidTags.WATER))
            && intersects(fluid.getShape(level, block), block, start, end, padding);
    }

    // Vanilla extends the ends of a clip just past grid planes. Check the same
    // neighboring columns as a sightline before it reads any blocks.
    static boolean loadedForClip(ClientLevel level, Vec3 start, Vec3 end) {
        return new Bounds(new AABB(start, end)).loaded(level);
    }

    // Include owners of shapes such as moving pistons that extend into neighboring cells.
    private record Bounds(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        Bounds(AABB box) {
            // On a grid plane both adjacent cells can touch the closed sweep.
            this(Mth.floor(Math.nextDown(box.minX)) - 1, Mth.floor(Math.nextDown(box.minY)) - 1,
                Mth.floor(Math.nextDown(box.minZ)) - 1,
                Mth.floor(box.maxX) + 1, Mth.floor(box.maxY) + 1, Mth.floor(box.maxZ) + 1);
        }

        boolean loaded(ClientLevel level) {
            for (int x = minX >> 4; x <= (maxX >> 4); x++) {
                for (int z = minZ >> 4; z <= (maxZ >> 4); z++) {
                    if (!level.getChunkSource().hasChunk(x, z)) return false;
                }
            }
            return true;
        }

        boolean contains(int x, int y, int z) {
            return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
        }
    }

    private static boolean intersects(VoxelShape shape, BlockPos block, Vec3 start, Vec3 end, double margin) {
        if (shape.isEmpty()) return false;
        if (shape == Shapes.block()) return intersects(new AABB(block).inflate(margin), start, end);
        for (AABB part : shape.toAabbs()) {
            AABB expanded = part.move(block.getX(), block.getY(), block.getZ()).inflate(margin);
            if (intersects(expanded, start, end)) return true;
        }
        return false;
    }

    private static boolean intersects(AABB box, Vec3 start, Vec3 end) {
        double enter = 0, leave = 1;
        for (Direction.Axis axis : AXES) {
            double origin = start.get(axis), direction = end.get(axis) - origin;
            if (direction == 0) {
                if (origin < box.min(axis) || origin > box.max(axis)) return false;
            } else {
                double first = (box.min(axis) - origin) / direction;
                double last = (box.max(axis) - origin) / direction;
                enter = Math.max(enter, Math.min(first, last));
                leave = Math.min(leave, Math.max(first, last));
                if (enter > leave) return false;
            }
        }
        return true;
    }

    public static Vec3 vector(Vec point) { return new Vec3(point.x(), point.y(), point.z()); }
    public static Vec point(Vec3 vector) { return new Vec(vector.x, vector.y, vector.z); }
}
