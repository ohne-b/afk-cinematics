package dev.ohneb.afkcinematics.client.settings;

import com.mojang.blaze3d.platform.InputConstants;
import dev.ohneb.afkcinematics.client.AfkCinematics;
import dev.ohneb.afkcinematics.client.CinematicMusic;
import dev.ohneb.afkcinematics.core.Shot;
import dev.ohneb.afkcinematics.core.config.CinematicConfig;
import dev.ohneb.afkcinematics.core.config.ConfigStore;
import dev.ohneb.afkcinematics.mixin.input.KeyMappingAccess;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.options.controls.KeyBindsScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.network.chat.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.Locale;
import java.util.function.Predicate;

import static dev.ohneb.afkcinematics.client.TestSupport.require;

@SuppressWarnings("UnstableApiUsage")
public final class SettingsGameTest implements FabricClientGameTest {
    private static final KeyEvent SPACE = new KeyEvent(InputConstants.KEY_SPACE, 0, 0);
    private static final KeyEvent SHIFT_SPACE = new KeyEvent(InputConstants.KEY_SPACE, 0, 1);

    @Override public void runTest(ClientGameTestContext context) {
        try {
            var artifacts = Files.createDirectories(Path.of(System.getProperty("afkcinematics.test.artifacts")));
            var directory = Files.createTempDirectory(artifacts, "settings-");
            var path = directory.resolve("settings.json");
            var fixture = new ConfigStore(path);
            Files.createDirectory(path);
            var marker = Files.writeString(path.resolve("preserved.txt"), "Keep this file.");
            var unreadable = new ConfigStore(path);
            var previous = AfkCinematics.store();
            var conflict = AfkCinematics.conflict();
            var parent = context.computeOnClient(client -> AfkCinematics.screen());
            try {
                var screen = context.computeOnClient(client -> {
                    install(unreadable, "Test Camera");
                    var locked = new SettingsScreen(parent);
                    AfkCinematics.showScreen(locked);
                    require(!button(locked, "Enabled: OFF").active && locked.status().equals(text("read_error")),
                        "A conflict obscured the unreadable configuration");
                    press(locked, "Done");
                    require(AfkCinematics.screen() == parent, "Unreadable settings trapped the user");
                    install(fixture, "");
                    var discarded = new SettingsScreen(parent);
                    AfkCinematics.showScreen(discarded);
                    press(discarded, "Enabled: ON");
                    press(discarded, "Done");
                    press(discarded, "Cancel");
                    require(AfkCinematics.screen() == parent && fixture.config().enabled, "Cancel applied an unsaved edit");
                    require(CinematicMusic.enabled(true) == 0 && !fixture.config().music, "Failed music command changed playback");
                    var settings = new SettingsScreen(parent);
                    AfkCinematics.showScreen(settings);
                    return settings;
                });
                context.takeScreenshot(TestScreenshotOptions.of("settings-home").withDestinationDir(artifacts));
                context.runOnClient(client -> {
                    generalAndNumbers(screen, fixture);
                    shots(screen);
                    require(fixture.config().shots.equals(EnumSet.allOf(Shot.Type.class)),
                        "Editing shot groups reached the live selection");
                });
                context.takeScreenshot(TestScreenshotOptions.of("shot-settings").withDestinationDir(artifacts));
                context.runOnClient(client -> {
                    shotAdvice(screen);
                    camera(screen);
                });
                context.takeScreenshot(TestScreenshotOptions.of("camera-settings").withDestinationDir(artifacts));
                context.runOnClient(client -> music(screen));
                context.takeScreenshot(TestScreenshotOptions.of("sound-settings").withDestinationDir(artifacts));
                context.runOnClient(client -> narrowLayout(screen));
                context.takeScreenshot(TestScreenshotOptions.of("shot-settings-narrow").withDestinationDir(artifacts));
                context.runOnClient(client -> {
                    install(fixture, "Test Camera");
                    click(screen, button(screen, "Done"));
                    screen.tick();
                    require(AfkCinematics.screen() == screen && screen.getFocused() == button(screen, "Retry"),
                        "A failed save should focus Retry");
                    require(screen.status().equals(text("save_error")), "Conflict hid the save failure");
                    var live = fixture.config();
                    require(!live.music && live.autoFishing && live.autoSleep && live.idleSeconds == 30 && live.cinematicFps == 60
                        && live.transition == CinematicConfig.Transition.CUT && live.customFov == 90,
                        "A failed save changed the live settings");
                    go(screen, "AFK");
                    field(screen, "seconds idle").setValue("0");
                    press(screen, "Retry");
                    screen.tick();
                    require(screen.status().equals(text("number.invalid", 10, 600, text("delay.input"))),
                        "A stale save error hid the invalid field");
                    field(screen, "seconds idle").setValue("47");
                    go(screen, "General");
                    bindings(screen);
                });
                require(Files.readString(marker).equals("Keep this file."), "Failed save damaged existing data");
                Files.move(path, directory.resolve("preserved"));
                context.runOnClient(client -> {
                    press(screen, "Retry");
                    require(AfkCinematics.screen() == parent, "Retry did not close the screen after a successful save");
                    savedValues(fixture.config());
                });
                savedValues(new ConfigStore(path).config());
                context.runOnClient(client -> require(CinematicMusic.enabled(false) == 1 && !fixture.config().music,
                    "Successful music command was not applied"));
                require(!new ConfigStore(path).config().music, "Music command did not persist");
            } finally {
                context.runOnClient(client -> {
                    install(previous, conflict);
                    if (AfkCinematics.screen() != parent) AfkCinematics.showScreen(parent);
                });
            }
        } catch (Exception exception) { throw new AssertionError(exception); }
    }

    private static void install(ConfigStore store, String conflict) {
        try {
            var field = AfkCinematics.class.getDeclaredField("store");
            field.setAccessible(true);
            field.set(null, store);
            var reason = AfkCinematics.class.getDeclaredField("conflict");
            reason.setAccessible(true);
            reason.set(null, conflict);
        } catch (ReflectiveOperationException exception) { throw new AssertionError(exception); }
    }

    private static void generalAndNumbers(SettingsScreen screen, ConfigStore fixture) {
        press(screen, "Front travel shots: ON");
        require(fixture.config().frontTravel, "A pending edit reached the live config");
        go(screen, "Shots");
        showShotSet(screen, Shot.Type.LEAD);
        require(!button(screen, "Leading shot: ON").active, "Front-only shot remained selectable");
        click(screen, button(screen, "Trailing shot: ON"), 1);
        button(screen, "Side follow: OFF");
        require(!button(screen, "Leading shot: ON").active, "Isolating a shot changed a locked choice");
        go(screen, "General");
        press(screen, "Front travel shots: OFF");
        go(screen, "Shots");
        press(screen, "Leading shot: ON");
        go(screen, "General");
        press(screen, "Front travel shots: ON");
        go(screen, "Shots");
        press(screen, "Enable all");
        require(!button(screen, "Leading shot: OFF").active, "Enable all changed a disabled front shot");
        go(screen, "General");
        press(screen, "Front travel shots: OFF");
        go(screen, "Shots");
        press(screen, "Leading shot: OFF");
        go(screen, "General");
        press(screen, "Start when fishing: ON");
        press(screen, "Start when sleeping: ON");
        require(fixture.config().autoSleep, "An unsaved sleep edit reached the live config");
        go(screen, "AFK");
        field(screen, "seconds idle").setValue("45");
        var fps = field(screen, "FPS while AFK");
        fps.setValue("");
        fps.insertText("1440");
        require(fps.getValue().equals("1440"), "A paste became a valid FPS prefix");
        int width = screen.width, height = screen.height;
        screen.setFocused(fps);
        fps.setFocused(true);
        screen.resize(220, 140);
        require(screen.getFocused() == fps && screen.children().contains(fps),
            "Shrinking settings lost the active numeric editor");
        screen.mouseScrolled(0, 0, 0, -1);
        require(screen.getFocused() == fps && screen.children().contains(fps),
            "Scrolling a visible editor discarded focus");
        go(screen, "General");
        bindings(screen);
        screen.resize(220, 140);
        click(screen, button(screen, "Done"));
        screen.tick();
        require(AfkCinematics.screen() == screen && screen.getFocused() instanceof EditBox focused
            && focused.getValue().equals("1440"), "A hidden invalid number was lost or did not regain focus");
        field(screen, "FPS while AFK").setValue("144");
        require(field(screen, "seconds idle").getValue().equals("45"), "Returning from key bindings lost a valid edit");
        screen.resize(width, height);

        var subject = button(screen, "Subject: Mixed");
        screen.setFocused(subject);
        subject.setFocused(true);
        subject.onPress(SPACE);
        require(screen.getFocused() == button(screen, "Subject: Player"), "Cycling subject lost keyboard focus");
        require(!button(screen, "Occasional wildlife: ON").active, "Player-only AFK retained wildlife");
        button(screen, "Subject: Player").onPress(SHIFT_SPACE);
        click(screen, button(screen, "Subject: Mixed"));
        require(screen.getFocused() == button(screen, "Subject: Player"), "Cycling subject lost mouse focus");
        button(screen, "Subject: Player").onPress(SHIFT_SPACE);
    }

    private static void bindings(SettingsScreen screen) {
        var key = ((KeyMappingAccess)AfkCinematics.TOGGLE).afkCinematics$key();
        try {
            AfkCinematics.TOGGLE.setKey(InputConstants.UNKNOWN);
            require(SettingsScreen.bindingHelp().equals(text("key.unbound"))
                && !SettingsScreen.bindingHelp().getString().contains("F6"), "Unbound hint promised a default key");
        } finally { AfkCinematics.TOGGLE.setKey(key); }
        var binding = button(screen, text("toggle.binding", AfkCinematics.TOGGLE.getTranslatedKeyMessage()).getString());
        click(screen, binding);
        require(AfkCinematics.screen() instanceof KeyBindsScreen, "A draft blocked the key bindings screen");
        AfkCinematics.screen().onClose();
        screen.tick();
        require(AfkCinematics.screen() == screen && screen.getFocused() == binding, "Did not return to the binding control");
    }

    private static void shots(SettingsScreen screen) {
        go(screen, "Shots");
        for (Shot.Type type : Shot.Type.values()) {
            if (type == Shot.Type.PAN) continue;
            showShotSet(screen, type);
            press(screen, shotLabel(type));
        }
        showShotSet(screen, Shot.Type.PAN);
        require(!button(screen, "Panorama: ON").active, "Last shot could be disabled");
        press(screen, "Moving only");
        var pan = button(screen, "Panorama: OFF");
        screen.setFocused(pan);
        pan.setFocused(true);
        require(screen.keyPressed(SHIFT_SPACE), "Could not isolate a shot from the keyboard");
        require(!button(screen, "Panorama: ON").active, "Shift-Space failed to isolate a disabled shot");
        button(screen, "Orbit: OFF");
        showShotSet(screen, Shot.Type.TRAIL);
        button(screen, "Trailing shot: OFF");
        for (Shot.Type type : new Shot.Type[]{Shot.Type.PAN, Shot.Type.TRAIL, Shot.Type.ANGLER}) {
            showShotSet(screen, type);
            press(screen, "Enable all");
        }
        showShotSet(screen, Shot.Type.ARC);
        click(screen, button(screen, "Orbit: ON"), 1);
        button(screen, "Push / pull: OFF");
        showShotSet(screen, Shot.Type.TRAIL);
        button(screen, "Trailing shot: ON");
        showShotSet(screen, Shot.Type.ANGLER);
        button(screen, "Along the bank: ON");
        showShotSet(screen, Shot.Type.ARC);
        button(screen, "Orbit: ON");
    }

    private static void shotAdvice(SettingsScreen screen) {
        press(screen, "Orbit: ON");
        require(screen.status().equals(text("shots.need_afk", text("shots.set.scenery"))),
            "An empty AFK group had no guidance");
        press(screen, "Overhead: OFF");
        require(screen.status().getString().isEmpty(), "Mixed did not allow a scenery-only selection");
        go(screen, "AFK");
        press(screen, "Subject: Mixed");
        var playerWarning = text("shots.need_player", text("shot.arc"));
        require(screen.status().equals(playerWarning), "Player accepted a scenery-only selection");
        press(screen, "AFK auto-start: ON");
        require(screen.status().getString().isEmpty(), "Inactive AFK settings obscured other controls");
        press(screen, "AFK auto-start: OFF");
        go(screen, "Shots");
        require(screen.status().equals(playerWarning), "Changing tabs lost the incompatible subject warning");
        button(screen, "Portrait: OFF").onPress(SHIFT_SPACE);
        require(screen.status().getString().isEmpty(), "Portrait was unavailable for player shots");
        go(screen, "AFK");
        press(screen, "Subject: Player");
        require(screen.status().equals(text("shots.need_scenery", text("shot.fly_through"))),
            "Scenery accepted a portrait-only selection");
        go(screen, "Shots");
        press(screen, "Enable all");
        require(screen.status().getString().isEmpty(), "A preset left a stale selection warning");
        go(screen, "AFK");
        press(screen, "Subject: Scenery");
    }

    private static void camera(SettingsScreen screen) {
        go(screen, "Camera");
        require(!button(screen, "Camera").active, "Sidebar did not mark the current category");
        int width = screen.width, height = screen.height;
        screen.resize(480, 320);
        var transition = button(screen, "Transition: Cut");
        screen.mouseScrolled(transition.getX() + 5, transition.getY() + 5, 0, -1);
        require(transition == button(screen, "Transition: Cut"), "Scrolling changed the transition");
        screen.setFocused(transition);
        transition.setFocused(true);
        screen.keyPressed(new KeyEvent(InputConstants.KEY_RIGHT, 0, 0));
        button(screen, "Transition: Fade");
        screen.keyPressed(new KeyEvent(InputConstants.KEY_LEFT, 0, 0));
        press(screen, "Transition: Cut");
        var fov = control(screen, AbstractSliderButton.class, value -> true, "FOV");
        require(!fov.active, "Custom FOV did not start disabled");
        press(screen, "Use game FOV: ON");
        require(fov.active, "Custom FOV could not be enabled");
        screen.mouseClicked(new MouseButtonEvent(fov.getX() + fov.getWidth() - 1, fov.getY() + 8,
            new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0)), false);
        go(screen, "General");
        go(screen, "Camera");
        require(fov.getMessage().equals(text("customFov", 140)), "Changing pages reset the lens");
        screen.resize(width, height);
    }

    private static void music(SettingsScreen screen) {
        go(screen, "Music");
        press(screen, "Cinematic music: OFF");
        press(screen, "Playlist: Game music");
        press(screen, "Playlist: Creative music");
        press(screen, "Playlist: Music discs");
        var event = field(screen, "Sound event");
        require(event.active, "Custom sound field stayed disabled");
        int width = screen.width, height = screen.height;
        screen.resize(220, 140);
        event = field(screen, "Sound event");
        event.setValue("example:evening_ambient_sound_1234");
        event.setHighlightPos(8);
        var selected = event.getHighlighted();
        screen.resize(480, 320);
        require(event.getHighlighted().equals(selected) && !selected.isEmpty(), "Resizing lost the sound selection");
        try {
            var start = EditBox.class.getDeclaredField("displayPos");
            start.setAccessible(true);
            require(start.getInt(event) == 0, "A widened sound field still clipped its prefix");
        } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
        screen.resize(width, height);
        event.setValue("missing:test");
        require(screen.status().equals(text("customMusic.missing")), "Missing sound warning used live settings");
        event.setValue("minecraft:music_disc.cat");
        go(screen, "Camera");
        go(screen, "Music");
        require(field(screen, "Sound event").getValue().equals("minecraft:music_disc.cat"), "Lost the custom sound");
    }

    private static void narrowLayout(SettingsScreen screen) {
        screen.resize(320, 240);
        go(screen, "General");
        require(screen.children().stream().noneMatch(widget -> widget instanceof Button button
            && button.getMessage().getString().equals("↓")), "General required scrolling at the standard GUI height");
        checkBounds(screen);
        screen.resize(220, 106);
        checkBounds(screen);
        screen.resize(220, 140);
        for (int step = 0; step < 8; step++) screen.mouseScrolled(0, 0, 0, 1);
        click(screen, button(screen, "↓"));
        screen.tick();
        require(screen.getFocused() == button(screen, "↓") && button(screen, "↓").active,
            "Scrolling left focus on a detached arrow");
        for (String section : new String[]{"General", "Camera", "AFK", "Music", "Shots"}) {
            go(screen, section);
            for (int i = 0; i < 20; i++) {
                checkBounds(screen);
                screen.mouseScrolled(0, 0, 0, -1);
            }
        }
        var selector = screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
            .filter(button -> button.getMessage().getString().startsWith("For: ")).findFirst().orElseThrow(
                () -> new AssertionError("The shot group scrolled out of view"));
        int y = selector.getY();
        require(screen.keyPressed(new KeyEvent(InputConstants.KEY_PAGEUP, 0, 0)), "Page Up did not scroll");
        screen.tick();
        require(screen.getFocused() != selector && screen.children().contains(screen.getFocused()),
            "Paging lost the first visible setting");
        require(screen.children().contains(selector) && selector.getY() == y, "Paging moved the shot group");
        for (Shot.Type type : Shot.Type.values()) {
            showShotSet(screen, type);
            button(screen, shotLabel(type));
            checkBounds(screen);
        }
    }

    private static void checkBounds(SettingsScreen screen) {
        var widgets = screen.children().stream().filter(AbstractWidget.class::isInstance).map(AbstractWidget.class::cast).toList();
        for (var widget : widgets) {
            require(widget.getX() >= 0 && widget.getX() + widget.getWidth() <= screen.width
                && widget.getY() >= 0 && widget.getY() + widget.getHeight() <= screen.height, "Narrow settings clipped a control");
            require(widget.getY() + widget.getHeight() <= screen.height - 46 || widget.getY() >= screen.height - 24,
                "A control overlaps the error text: " + widget.getMessage().getString());
            for (var other : widgets) {
                if (other == widget) continue;
                require(widget.getX() >= other.getX() + other.getWidth() || other.getX() >= widget.getX() + widget.getWidth()
                    || widget.getY() >= other.getY() + other.getHeight() || other.getY() >= widget.getY() + widget.getHeight(),
                    "Narrow settings overlapped controls");
            }
        }
    }

    private static void savedValues(CinematicConfig config) {
        require(!config.autoFishing && !config.autoSleep, "Retry lost automatic start settings");
        require(config.idleSeconds == 47 && config.cinematicFps == 144, "Retry lost numeric edits");
        require(config.shots.equals(EnumSet.allOf(Shot.Type.class)), "Retry lost shot selections");
        require(config.transition == CinematicConfig.Transition.FADE && !config.useGameFov && config.customFov == 140,
            "Retry lost camera edits");
        require(config.music && config.soundtrack == CinematicConfig.Soundtrack.CUSTOM
            && config.customMusic.equals("minecraft:music_disc.cat"), "Retry lost music edits");
    }

    private static String shotLabel(Shot.Type type) {
        return text("shot." + type.name().toLowerCase(Locale.ROOT)).getString() + ": ON";
    }

    private static Component text(String key, Object... args) {
        return Component.translatable("ohneb_afk_cinematics." + key, args);
    }

    private static void showShotSet(SettingsScreen screen, Shot.Type type) {
        String target = "For: " + (type.travelOnly() ? "Following" : type.fishingOnly() ? "Fishing" : "Player & scenery");
        for (int step = 0; step < 3; step++) {
            var selector = control(screen, Button.class, label -> label.startsWith("For: "), "shot set");
            if (selector.getMessage().getString().equals(target)) return;
            screen.setFocused(selector);
            selector.setFocused(true);
            selector.onPress(SPACE);
            require(screen.getFocused() == selector, "Switching sets lost keyboard focus");
        }
        throw new AssertionError("Missing shot set: " + target);
    }

    private static <T extends AbstractWidget> T control(SettingsScreen screen, Class<T> type, Predicate<String> match, String label) {
        for (int direction : new int[]{1, -1}) for (int step = 0; step <= Shot.Type.values().length + 3; step++) {
            var found = screen.children().stream().filter(type::isInstance).map(type::cast)
                .filter(widget -> match.test(widget.getMessage().getString())).findFirst();
            if (found.isPresent()) return found.get();
            screen.mouseScrolled(0, 0, 0, direction);
        }
        throw new AssertionError("Missing settings control: " + label);
    }

    private static EditBox field(SettingsScreen screen, String label) {
        return control(screen, EditBox.class, label::equals, label);
    }

    private static Button button(SettingsScreen screen, String label) {
        return control(screen, Button.class, label::equals, label);
    }

    private static void go(SettingsScreen screen, String label) {
        var tab = button(screen, label);
        if (tab.active) tab.onPress(SPACE);
        screen.tick();
    }

    private static void press(SettingsScreen screen, String label) {
        var button = button(screen, label);
        require(button.active, "Unexpectedly disabled: " + label);
        button.onPress(SPACE);
    }

    private static void click(SettingsScreen screen, AbstractWidget widget) {
        click(screen, widget, 0);
    }

    private static void click(SettingsScreen screen, AbstractWidget widget, int modifiers) {
        screen.mouseClicked(new MouseButtonEvent(widget.getX() + 5, widget.getY() + 5,
            new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, modifiers)), false);
    }
}
