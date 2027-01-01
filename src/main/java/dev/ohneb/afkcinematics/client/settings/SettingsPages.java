package dev.ohneb.afkcinematics.client.settings;

import dev.ohneb.afkcinematics.client.CinematicMusic;
import dev.ohneb.afkcinematics.core.config.CinematicConfig;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;

import java.util.List;

import static dev.ohneb.afkcinematics.client.settings.SettingsWidgets.*;

/**
 * Keep the editors alive across layout changes and trips to vanilla key bindings.
 * Invalid text must survive even when it cannot go into the typed draft.
 */
final class SettingsPages {
    enum Page { GENERAL, AFK, CAMERA, SHOTS, MUSIC }

    private final CinematicConfig draft;
    private final NumberField delay, fps;
    private final EditBox sound;
    private boolean missingSound;

    private final List<List<AbstractWidget>> general, afk, camera, music;
    final ShotSettings shots;

    SettingsPages(Font font, CinematicConfig draft, Button binding, Runnable changeGroup) {
        this.draft = draft;
        delay = new NumberField(font, "delay", CinematicConfig.IDLE_SECONDS, draft.idleSeconds, value -> draft.idleSeconds = value);
        fps = new NumberField(font, "fps", CinematicConfig.FPS, draft.cinematicFps, value -> draft.cinematicFps = value);
        sound = new EditBox(font, 120, 20, text("customMusic"));

        general = column(generalControls(binding));
        afk = column(afkControls());
        camera = column(cameraControls());
        music = column(musicControls());
        shots = new ShotSettings(draft, changeGroup);
    }

    List<List<AbstractWidget>> rows(Page page, Font font, int width) {
        return switch (page) {
            case GENERAL -> general;
            case AFK -> afk;
            case CAMERA -> camera;
            case SHOTS -> shots.rows(font, width);
            case MUSIC -> {
                checkSound();
                yield music;
            }
        };
    }

    private static List<List<AbstractWidget>> column(List<AbstractWidget> widgets) {
        return widgets.stream().map(List::of).toList();
    }

    int generalRows() { return general.size(); }
    int afkRow(NumberField field) { return afk.indexOf(List.of(field)); }

    NumberField invalid() {
        if (!delay.valid()) return delay;
        return fps.valid() ? null : fps;
    }

    boolean missingSound() {
        return draft.music && sound.active && missingSound;
    }

    private List<AbstractWidget> generalControls(Button binding) {
        return List.of(
            toggle("enabled", () -> draft.enabled, value -> draft.enabled = value),
            binding,
            toggle("frontTravel", () -> draft.frontTravel, value -> draft.frontTravel = value),
            toggle("autoFishing", () -> draft.autoFishing, value -> draft.autoFishing = value),
            toggle("autoSleep", () -> draft.autoSleep, value -> draft.autoSleep = value),
            toggle("hideHud", () -> draft.hideHud, value -> draft.hideHud = value),
            toggle("hidePlayerNames", () -> draft.hidePlayerNames, value -> draft.hidePlayerNames = value),
            toggle("letterbox", () -> draft.letterbox, value -> draft.letterbox = value)
        );
    }

    private List<AbstractWidget> afkControls() {
        var share = slider("playerShare", CinematicConfig.PERCENT, draft.playerShare, value -> draft.playerShare = value);
        var wildlife = toggle("wildlife", () -> draft.wildlife, value -> draft.wildlife = value);
        share.active = draft.subject == CinematicConfig.Subject.MIXED;
        wildlife.active = draft.subject != CinematicConfig.Subject.PLAYER;
        return List.of(
            toggle("automatic", () -> draft.automatic, value -> draft.automatic = value),
            delay,
            new Choice<>("subject", draft.subject, value -> text(name(value)), value -> {
                draft.subject = value;
                share.active = value == CinematicConfig.Subject.MIXED;
                wildlife.active = value != CinematicConfig.Subject.PLAYER;
            }),
            share, wildlife, fps,
            toggle("keepChat", () -> draft.keepChat, value -> draft.keepChat = value),
            toggle("unfocused", () -> draft.unfocused, value -> draft.unfocused = value)
        );
    }

    private List<AbstractWidget> cameraControls() {
        var fov = slider("customFov", CinematicConfig.FOV, draft.customFov, value -> draft.customFov = value);
        fov.active = !draft.useGameFov;
        return List.of(
            new Choice<>("transition", draft.transition, value -> text("transition." + name(value)), value -> draft.transition = value),
            new Choice<>("motion", draft.motion, value -> text(name(value)), value -> draft.motion = value),
            new Choice<>("pace", draft.pace, value -> text("pace.range", (int)value.minimumSeconds, (int)value.maximumSeconds),
                value -> draft.pace = value, value -> text("pace.help", (int)value.minimumSeconds, (int)value.maximumSeconds)),
            toggle("useGameFov", () -> draft.useGameFov, value -> {
                draft.useGameFov = value;
                fov.active = !value;
            }),
            fov
        );
    }

    private List<AbstractWidget> musicControls() {
        sound.setMaxLength(CinematicConfig.MAX_CUSTOM_MUSIC_LENGTH);
        sound.setHint(text("customMusic.hint"));
        sound.setTooltip(Tooltip.create(text("customMusic.help")));
        sound.setResponder(value -> {
            draft.customMusic = value.strip();
            checkSound();
        });
        sound.setValue(draft.customMusic);
        sound.active = draft.soundtrack == CinematicConfig.Soundtrack.CUSTOM;
        return List.of(
            toggle("music", () -> draft.music, value -> draft.music = value),
            new Choice<>("soundtrack", draft.soundtrack, value -> text("soundtrack." + name(value)), value -> {
                draft.soundtrack = value;
                sound.active = value == CinematicConfig.Soundtrack.CUSTOM;
                sound.setEditable(sound.active);
            }),
            slider("musicVolume", CinematicConfig.PERCENT, draft.musicVolume, value -> draft.musicVolume = value),
            sound
        );
    }

    private void checkSound() {
        missingSound = !CinematicMusic.customAvailable(draft.customMusic);
        sound.setTextColor(missingSound ? 0xFFFF7777 : 0xFFFFFFFF);
    }
}
