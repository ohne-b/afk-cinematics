package dev.ohneb.afkcinematics.smoke;

import dev.ohneb.afkcinematics.client.AfkCinematics;
import dev.ohneb.afkcinematics.client.settings.SettingsScreen;
import dev.ohneb.afkcinematics.core.config.CinematicConfig.Soundtrack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

import java.nio.file.Files;
import java.nio.file.Path;

final class SmokeProbe {
    private static int ticks;
    private static boolean opened;

    private SmokeProbe() { }

    static void tick(String loader) {
        if (SceneProbe.started()) { SceneProbe.tick(loader); return; }
        if (!Minecraft.getInstance().isGameLoadFinished()) return;
        if (AfkCinematics.screen() == null || ++ticks < 50) return;
        try {
            if (!opened) {
                for (String name : new String[]{"net.minecraft.client.Camera", "net.minecraft.client.KeyboardHandler",
                    "net.minecraft.client.MouseHandler", "net.minecraft.client.Options", "net.minecraft.client.sounds.MusicManager"})
                    Class.forName(name).getDeclaredMethods();
                AfkCinematics.showScreen(new SettingsScreen(null));
                opened = true;
                ticks = 0;
            } else {
                if (!(AfkCinematics.screen() instanceof SettingsScreen) || AfkCinematics.ownsCamera())
                    throw new AssertionError("Invalid settings or camera state");
                //? if <=1.21.4 {
                /*var result = Path.of(System.getProperty("afkcinematics.smoke.result"));
                Files.createDirectories(result.getParent());
                try (var image = net.minecraft.client.Screenshot.takeScreenshot(Minecraft.getInstance().getMainRenderTarget())) {
                    image.writeToFile(result.resolveSibling(result.getFileName() + "-settings.png"));
                }
                *///?}
                checkChoices();
                if (System.getProperty("afkcinematics.smoke.world") != null) SceneProbe.start();
                else finish("Startup, mixin targets and settings render passed (" + loader + ").");
            }
        } catch (Exception exception) { throw new AssertionError("Startup smoke test failed", exception); }
    }

    private static void checkChoices() {
        var config = AfkCinematics.config();
        var previous = config.soundtrack;
        boolean music = config.music;
        try {
            config.music = true;
            config.soundtrack = Soundtrack.CREATIVE;
            var screen = new SettingsScreen(null);
            AfkCinematics.showScreen(screen);
            press(button(screen, Component.translatable("ohneb_afk_cinematics.page.music")));
            press(playlist(screen, "creative"));
            press(playlist(screen, "discs"));
            var choice = playlist(screen, "custom");
            choice.mouseScrolled(0, 0, 0, 1);
            playlist(screen, "custom");
            screen.setFocused(choice);
            choice.setFocused(true);
            //? if >=1.21.9 {
            screen.keyPressed(new net.minecraft.client.input.KeyEvent(com.mojang.blaze3d.platform.InputConstants.KEY_LEFT, 0, 0));
            //?} else {
            /*screen.keyPressed(com.mojang.blaze3d.platform.InputConstants.KEY_LEFT, 0, 0);
            *///?}
            playlist(screen, "discs");
            if (config.soundtrack != Soundtrack.CREATIVE)
                throw new AssertionError("An unsaved playlist change reached the live settings");
        } finally {
            config.soundtrack = previous;
            config.music = music;
            AfkCinematics.showScreen(new SettingsScreen(null));
        }
    }

    private static Button playlist(SettingsScreen screen, String value) {
        return button(screen, Component.translatable("options.generic_value",
            Component.translatable("ohneb_afk_cinematics.soundtrack"),
            Component.translatable("ohneb_afk_cinematics.soundtrack." + value)));
    }

    private static Button button(SettingsScreen screen, Component label) {
        return screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
            .filter(button -> button.getMessage().equals(label)).findFirst()
            .orElseThrow(() -> new AssertionError("Missing settings button: " + label.getString()));
    }

    private static void press(Button button) {
        //? if >=1.21.9 {
        button.onPress(new net.minecraft.client.input.KeyEvent(com.mojang.blaze3d.platform.InputConstants.KEY_SPACE, 0, 0));
        //?} else {
        /*button.onPress();
        *///?}
    }

    static void finish(String message) throws Exception {
        Path result = Path.of(System.getProperty("afkcinematics.smoke.result"));
        Files.createDirectories(result.getParent());
        Files.writeString(result, message + "\n");
        Minecraft.getInstance().stop();
    }
}
