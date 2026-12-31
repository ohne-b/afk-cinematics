package dev.ohneb.afkcinematics.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.ohneb.afkcinematics.client.settings.SettingsScreen;
import dev.ohneb.afkcinematics.core.Pose;
import dev.ohneb.afkcinematics.core.Scene;
import dev.ohneb.afkcinematics.core.config.CinematicConfig;
import dev.ohneb.afkcinematics.core.config.ConfigStore;
import dev.ohneb.afkcinematics.core.input.IdleTimer;
import net.minecraft.client.Camera;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.Random;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;

public final class AfkCinematics {
    public static final String ID = "ohneb_afk_cinematics";
    private static final Logger LOGGER = LoggerFactory.getLogger(ID);
    //? if >=1.21.9 {
    private static final KeyMapping.Category CATEGORY = KeyMapping.Category.register(Identifier.parse(ID + ":controls"));
    //?} else {
    /*private static final String CATEGORY = "key.categories.ohneb_afk_cinematics";
    *///?}
    public static final KeyMapping TOGGLE = new KeyMapping("key.ohneb_afk_cinematics.toggle", InputConstants.KEY_F6, CATEGORY);
    public static final KeyMapping SETTINGS = new KeyMapping("key.ohneb_afk_cinematics.settings", InputConstants.UNKNOWN.getValue(), CATEGORY);
    public static final KeyMapping NEXT = new KeyMapping("key.ohneb_afk_cinematics.next", InputConstants.UNKNOWN.getValue(), CATEGORY);
    private static final int START_WAIT_TICKS = 20;
    private static final IdleTimer IDLE = new IdleTimer();
    private static final Random RANDOM = new Random();
    private static ConfigStore store;
    private static PlayerContext context;
    private static volatile ActiveCinematic active;
    private static long cameraCut;
    private static boolean focused;
    private static int manualWait;
    private static String conflict = "";
    private static boolean pendingSettings;

    private AfkCinematics() { }

    public static void initialize(Path configDirectory, Predicate<String> installed) {
        store = new ConfigStore(configDirectory.resolve("ohneb-afk-cinematics.json"));
        for (String id : new String[]{"replaymod", "cameraoverhaul", "shouldersurfing", "betterthirdperson", "afk_cinematics", "afkcinematics"}) {
            if (installed.test(id)) { conflict = id; break; }
        }
        if (!store.readable()) LOGGER.warn(store.error());
        IDLE.reset(System.nanoTime());
        focused = false;
    }

    public static CinematicConfig config() { return store.config(); }
    public static ConfigStore store() { return store; }
    public static String conflict() { return conflict; }
    static ActiveCinematic active() { return active; }
    static void recordInput() { IDLE.reset(System.nanoTime()); }
    static boolean allowsLook() { return manualControl() || active != null && active.fishing(); }

    public static boolean ownsCamera() { return active != null; }
    public static boolean showing() { return active != null && active.session.showing(); }
    public static boolean sleeping() { return active != null && active.sleeping(); }
    public static boolean hideSleepOverlay() { return sleeping() && active.applied() && showing() && eligible(); }
    public static boolean manualControl() {
        return (manualWait > 0 || active != null && active.manual)
            && context != null && context.current(Minecraft.getInstance());
    }

    public static boolean hideHud() { return showing() && config().hideHud; }
    public static boolean hidePlayerNames() { return showing() && config().hidePlayerNames; }
    public static long cameraCut() { return cameraCut; }
    public static double fadeOpacity() { return active == null ? 0 : active.session.fadeOpacity(); }
    public static void coveredFrame(long cut) {
        if (active != null && cameraCut == cut) active.session.coveredFrame();
    }
    public static boolean capturing() { return active != null && active.session.capturing(); }
    public static boolean scenery() { return active != null && active.session.scenery(); }
    public static boolean underwater() { return active != null && active.session.underwater(); }

    public static void passengerTurn(Entity passenger, double degrees) {
        if (context != null) context.passengerTurn(passenger, degrees);
    }

    public static int frameLimit() {
        if (!showing() || active.manual || active.fishing() || sleeping() || CinematicInput.chatting() || !eligible()) return 0;
        var client = Minecraft.getInstance();
        //? if >=1.21.5 {
        if (client.getFramerateLimitTracker().getThrottleReason()
            == com.mojang.blaze3d.platform.FramerateLimitTracker.FramerateThrottleReason.WINDOW_ICONIFIED) return 0;
        //?} else if >=1.21.2 {
        /*if (client.getWindow().isIconified()) return 0;
        *///?} else {
        /*if (org.lwjgl.glfw.GLFW.glfwGetWindowAttrib(window(), org.lwjgl.glfw.GLFW.GLFW_ICONIFIED) == org.lwjgl.glfw.GLFW.GLFW_TRUE) return 0;
        *///?}
        return Math.clamp(config().cinematicFps, 20, 240);
    }

    public static double fieldOfView(Camera camera, double normal) {
        return active == null ? normal : active.fieldOfView(camera, normal);
    }

    public static void tick() {
        if (store == null) return;
        if (pendingSettings) { pendingSettings = false; openSettings(); }
        Minecraft client = Minecraft.getInstance();
        updateContext(client);
        updateFocus(client.isWindowActive());
        if (context != null) tickPlayer(client);
        CinematicMusic.tick();
    }

    private static void updateContext(Minecraft client) {
        boolean inWorld = client.player != null && client.level != null;
        if (context != null) {
            if (context.current(client)) return;
            // Finish cleanup against the old owner, even during a direct player replacement.
            stop();
            CinematicMusic.clear();
        } else if (!inWorld) return;

        CinematicInput.resetHeld();
        context = inWorld ? new PlayerContext(client) : null;
        if (inWorld) recordInput();
    }

    private static void updateFocus(boolean focus) {
        if (focus == focused) return;
        // On regain, keyboard restoration and controller presses can precede this end-of-tick check.
        if (!focus) CinematicInput.resetHeld();
        if (focus || !config().unfocused) stop();
        focused = focus;
    }

    static void observeSleep() {
        if (context == null || !context.current(Minecraft.getInstance()) || !context.sleepChanged()) return;
        stop();
        // The bed data, chat screen and first vanilla camera pose may arrive on different ticks.
        if (context.player.isSleeping() && config().enabled && config().autoSleep) context.sleepWait = START_WAIT_TICKS;
    }

    private static void tickPlayer(Minecraft client) {
        observeSleep();
        long now = System.nanoTime();
        boolean eligible = eligible();
        CinematicInput.openPendingChat(client, eligible);
        boolean inBed = context.player.isSleeping();
        if (active != null) {
            boolean steady = context.observe(inBed || active.canMove(), inBed || allowsLook());
            if (!eligible || !steady) stop();
            else {
                active.tick(now);
                if (active.session.ended()) stopInvalidView();
            }
            IDLE.reset(now);
        } else if (inBed || manualWait > 0) {
            // A settling sleeper and a manual request both permit movement and look.
            boolean steady = context.observe(true, true);
            IDLE.reset(now);
            tickPendingStart(inBed, eligible && steady && context.vanillaPose != null);
        } else tickAutomatic(now, eligible);
    }

    private static void tickPendingStart(boolean inBed, boolean ready) {
        if (inBed) {
            if (context.sleepWait <= 0) return;
            if (ready) start(false);
            else context.sleepWait--;
        } else if (ready) {
            start(true);
            manualWait = 0;
        } else if (--manualWait == 0) {
            Component problem = startProblem();
            message(problem.getString().isEmpty() ? Component.translatable("ohneb_afk_cinematics.unavailable") : problem);
        }
    }

    private static void tickAutomatic(long now, boolean eligible) {
        Scene.Kind activity = context.activity(false, null);
        boolean steady = context.observe(activity.travel() || context.player.isPassenger(), false);
        if (activity == Scene.Kind.FISHING) {
            // activity() already verified the live hook. Waking must not restart this cast.
            if (steady && eligible && config().autoFishing && context.player.fishing != context.lastCast) start(false);
            IDLE.reset(now);
        } else if (IDLE.ready(now, config().idleSeconds, steady && eligible && config().automatic)) start(false);
    }

    private static boolean eligible() {
        Minecraft client = Minecraft.getInstance();
        if (context == null || !context.current(client) || !config().enabled || !conflict.isEmpty()) return false;
        if (screen() != null && !CinematicInput.chatting()) return false;
        if (client.isPaused() || !client.isWindowActive() && !config().unfocused) return false;
        //? if >=26.2 {
        /*if (client.gui.overlay() != null) return false;
        *///?} else {
        if (client.getOverlay() != null) return false;
        //?}
        var player = context.player;
        if (!player.isAlive() || player.isSpectator()) return false;
        boolean inBed = player.isSleeping();
        if (active != null && active.sleeping() != inBed) return false;
        if (!inBed && manualControl()) return true;

        if (player.isInLava() || player.isOnFire() || player.hurtTime != 0) return false;
        if (inBed) {
            if (!CinematicInput.bedScreen(screen())) return false;
            if (active == null) return context.sleepWait > 0 && context.bed() != null;
        } else if (player.isUsingItem() || CinematicInput.busy(player)) return false;
        return active == null || active.validActivity();
    }

    static void start(boolean manual) {
        if (active != null || !eligible() || context.vanillaPose == null) return;
        context.sleepWait = 0;
        active = new ActiveCinematic(context, manual, config(), RANDOM, System.nanoTime());
        if (active.session.ended()) stopInvalidView();
    }

    public static Component startProblem() {
        var client = Minecraft.getInstance();
        String key;
        if (store == null || !store.readable()) key = "read_error";
        else if (!config().enabled) key = "start.disabled";
        else if (!conflict.isEmpty()) return Component.translatable("ohneb_afk_cinematics.conflict", conflict);
        else if (client.level == null || client.player == null) key = "start.world";
        else if (client.player.isSpectator()) key = "start.spectator";
        else if (!client.player.isAlive() || client.player.isSleeping()) key = "start.unsafe";
        else return Component.empty();
        return Component.translatable("ohneb_afk_cinematics." + key);
    }

    public static void requestStart() {
        stop();
        if (store == null) return;
        Component problem = startProblem();
        if (problem.getString().isEmpty()) manualWait = START_WAIT_TICKS;
        else message(problem);
    }

    private static void stopInvalidView() {
        if (active.manual && active.session.take() == 0) message("no_view");
        stop();
    }

    public static void stop() {
        if (context != null) context.sleepWait = 0;
        if (manualControl()) context.dismissCast();
        if (active != null && active.finishedCast() && context.current(Minecraft.getInstance()))
            CinematicMusic.finishCast(context);
        active = null;
        RenderScope.cameraChanged();
        manualWait = 0;
        CinematicInput.stopped();
        recordInput();
    }

    public static void nextShot() { if (active != null) active.session.nextShot(); }

    public static Runnable holdForScreenshot() {
        ActiveCinematic owner = active;
        if (owner == null || !owner.session.showing()) return () -> { };
        owner.session.beginCapture(System.nanoTime());
        var released = new AtomicBoolean();
        return () -> {
            if (released.compareAndSet(false, true)) Minecraft.getInstance().execute(() -> {
                if (active == owner) owner.session.endCapture(System.nanoTime());
            });
        };
    }

    public static Pose cameraFrame(Camera camera, float delta) {
        var client = Minecraft.getInstance();
        // Other render passes may set up a private camera while the main lens is still in use.
        //? if >=26.2 {
        /*if (camera != client.gameRenderer.mainCamera()) return null;
        *///?} else {
        if (camera != client.gameRenderer.getMainCamera()) return null;
        //?}
        observeSleep();
        if (active == null) {
            if (context == null || !context.current(client)) return null;
            //? if >1.21.10 {
            context.vanillaPose = new Pose(WorldGeometry.point(camera.position()), camera.yRot(), camera.xRot());
            //?} else {
            /*context.vanillaPose = new Pose(WorldGeometry.point(camera.getPosition()), camera.getYRot(), camera.getXRot());
            *///?}
            return null;
        }
        long now = System.nanoTime();
        if (!eligible() || !active.prepareFrame(client, delta, now)) {
            stop();
            return null;
        }
        int cuts = active.cuts();
        Pose pose = active.frame(camera, now);
        if (pose == null && (active.session.ended() || active.session.showing())) stopInvalidView();
        else if (pose != null && active.cuts() != cuts) {
            cameraCut++;
            RenderScope.cameraChanged();
        }
        return pose;
    }

    public static void cameraApplied(Camera camera) {
        if (active != null) active.applied(camera);
    }

    public static void openSettings() {
        stop();
        showScreen(new SettingsScreen(screen()));
    }

    public static void scheduleSettings() { pendingSettings = true; }

    public static Screen screen() {
        //? if >=26.2 {
        /*return Minecraft.getInstance().gui.screen();
        *///?} else {
        return Minecraft.getInstance().screen;
        //?}
    }

    public static void showScreen(Screen screen) {
        //? if >=26.2 {
        /*Minecraft.getInstance().gui.setScreen(screen);
        *///?} else {
        Minecraft.getInstance().setScreen(screen);
        //?}
    }

    public static long window() {
        //? if >=1.21.9 {
        return Minecraft.getInstance().getWindow().handle();
        //?} else {
        /*return Minecraft.getInstance().getWindow().getWindow();
        *///?}
    }

    public static void message(String key) { message(Component.translatable("ohneb_afk_cinematics." + key)); }

    private static void message(Component text) {
        if (Minecraft.getInstance().player == null) return;
        //? if >=26.2 {
        /*Minecraft.getInstance().gui.hud.setOverlayMessage(text, false);
        *///?} else {
        Minecraft.getInstance().gui.setOverlayMessage(text, false);
        //?}
    }
}
