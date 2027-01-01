package dev.ohneb.afkcinematics.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Shot;
import dev.ohneb.afkcinematics.core.Vec;
import dev.ohneb.afkcinematics.core.config.CinematicConfig;
import dev.ohneb.afkcinematics.core.scenery.ViewQuality;
import dev.ohneb.afkcinematics.testmixin.KeyboardInvoker;
import dev.ohneb.afkcinematics.testmixin.MouseInvoker;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;

@SuppressWarnings("UnstableApiUsage")
public final class TestSupport {
    public static Boolean focused;
    public static int heldKey = -1;
    public static boolean simulateControlClick;
    public static java.util.List<String> sceneryFrames;
    public static java.util.List<String> cameraTimings;
    public static boolean recordingFrames;
    public static String cameraStop;
    public static Shot revealedShot;
    public static boolean checkTransitions;
    public static int directCuts;
    public static final java.util.Set<Integer> opaqueTakes = new java.util.HashSet<>();
    public static int fadedCuts;
    public static int playerNameFrames;
    public static boolean checkScreenshotView;
    public static int cinematicScreenshots;
    public static boolean checkWaterAudio;
    public static int waterLoops, waterTransitions;
    public static net.minecraft.client.resources.sounds.TickableSoundInstance waterLoop;
    public static java.util.List<net.minecraft.client.resources.sounds.SoundInstance> waterAudioHistory;

    private TestSupport() { }

    public static void configure(ClientGameTestContext context) {
        context.runOnClient(client -> {
            focused = true;
            client.options.pauseOnLostFocus = false;
            var config = AfkCinematics.config();
            config.enabled = true;
            config.automatic = false;
            config.autoFishing = false;
            config.autoSleep = false;
            config.unfocused = true;
            config.music = false;
            config.motion = CinematicConfig.Motion.GENTLE;
            config.subject = CinematicConfig.Subject.PLAYER;
            config.pace = CinematicConfig.Pace.RELAXED;
            config.transition = CinematicConfig.Transition.CUT;
            config.shots = java.util.EnumSet.allOf(Shot.Type.class);
        });
    }

    public static void floor(ServerPlayer player) {
        BlockPos floor = player.blockPosition().below();
        for (BlockPos block : BlockPos.betweenClosed(floor.offset(-9, 0, -9), floor.offset(9, 6, 9)))
            player.level().setBlockAndUpdate(block, (block.getY() == floor.getY() ? Blocks.STONE : Blocks.AIR).defaultBlockState());
        player.teleportTo(floor.getX() + 0.5, floor.getY() + 1, floor.getZ() + 0.5);
    }

    public static void start(ClientGameTestContext context) {
        context.waitTicks(3);
        context.runOnClient(client -> {
            AfkCinematics.stop();
            AfkCinematics.start(false);
        });
        // Mixed mode may exhaust every player angle before finding its scenery fallback.
        context.waitFor(client -> AfkCinematics.showing(), 240);
    }

    public static void manual(ClientGameTestContext context) {
        context.waitTicks(3);
        context.runOnClient(client -> AfkCinematics.requestStart());
        context.waitFor(client -> AfkCinematics.showing(), 240);
    }

    public static Object cameraOwner() {
        var active = AfkCinematics.active();
        return active == null ? null : active.session;
    }

    public static void key(ClientGameTestContext context, int key, int action) {
        context.runOnClient(client -> ((KeyboardInvoker)client.keyboardHandler).press(AfkCinematics.window(), action, new KeyEvent(key, 0, 0)));
    }

    public static InputConstants.Key keyboardKey(int key) { return InputConstants.getKey(new KeyEvent(key, 0, 0)); }

    public static void mouse(ClientGameTestContext context, int button, int action) {
        mouse(context, button, action, 0);
    }

    public static void mouse(ClientGameTestContext context, int button, int action, int modifiers) {
        context.runOnClient(client -> ((MouseInvoker)client.mouseHandler).press(AfkCinematics.window(), new MouseButtonInfo(button, modifiers), action));
    }

    public static long screenshots(Minecraft client) {
        var path = client.gameDirectory.toPath().resolve("screenshots");
        if (!java.nio.file.Files.isDirectory(path)) return 0;
        try (var files = java.nio.file.Files.list(path)) { return files.filter(file -> file.toString().endsWith(".png")).count(); }
        catch (java.io.IOException exception) { throw new AssertionError(exception); }
    }

    public static Camera camera(Minecraft client) {
        //? if >=26.2 {
        /*return client.gameRenderer.mainCamera();
        *///?} else {
        return client.gameRenderer.getMainCamera();
        //?}
    }

    static Pose cameraPose(Minecraft client) {
        var camera = camera(client);
        return new Pose(WorldGeometry.point(camera.position()), camera.yRot(), camera.xRot());
    }

    static void checkPlayerFrame(Minecraft client, WorldGeometry geometry, Pose view) {
        require(!AfkCinematics.manualControl() && !AfkCinematics.scenery(), "Expected an automatic player view");
        var player = client.player;
        var window = client.getWindow();
        double aspect = (double)window.getWidth() / Math.max(1, window.getHeight());
        double fov = fieldOfView(client, true);
        Vec center = WorldGeometry.point(player.getBoundingBox().getCenter());
        require(ViewQuality.frames(view, center, player.getBbWidth(), player.getBbHeight(), fov, aspect, AfkCinematics.config().letterbox),
            "Rendered camera cropped the body at FOV " + fov + " from " + view);
        require(geometry.visible(view.position(), WorldGeometry.point(player.getEyePosition())),
            "Terrain hid the player's eyes from " + view);
        if (AfkCinematics.active().session.type() == Shot.Type.PORTRAIT) {
            Vec shins = WorldGeometry.point(player.position().add(0, player.getBbHeight() * .15, 0));
            require(geometry.visible(view.position(), shins), "Foreground cropped the player portrait from " + view);
        }
    }

    public static boolean hidden(Minecraft client) {
        //? if >=26.2 {
        /*return ((dev.ohneb.afkcinematics.testmixin.HudStateAccess)client.gui.hud).afkCinematics$storedHidden();
        *///?} else {
        return client.options.hideGui;
        //?}
    }

    public static void hide(Minecraft client, boolean hidden) {
        //? if >=26.2 {
        /*if (hidden(client) != hidden) client.gui.hud.toggle();
        *///?} else {
        client.options.hideGui = hidden;
        //?}
    }

    public static void require(boolean valid, String message) { if (!valid) throw new AssertionError(message); }

    static double fieldOfView(Minecraft client, boolean world) {
        try {
            //? if >=26.1 {
            /*var method = Camera.class.getDeclaredMethod(world ? "calculateFov" : "calculateHudFov", float.class);
            method.setAccessible(true);
            return ((Number)method.invoke(camera(client), 1F)).doubleValue();
            *///?} else {
            var method = client.gameRenderer.getClass().getDeclaredMethod("getFov", Camera.class, float.class, boolean.class);
            method.setAccessible(true);
            return ((Number)method.invoke(client.gameRenderer, camera(client), 1F, world)).doubleValue();
            //?}
        } catch (ReflectiveOperationException exception) { throw new AssertionError(exception); }
    }
}
