package dev.ohneb.afkcinematics.core.config;

import com.google.gson.Gson;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import dev.ohneb.afkcinematics.core.Shot;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;

import static org.junit.jupiter.api.Assertions.*;

class ConfigDraftTest {
    @TempDir Path directory;

    @Test void editsRemainPrivateUntilSaveSucceedsEvenAfterRetry() throws Exception {
        Path path = directory.resolve("settings.json");
        var store = new ConfigStore(path);
        var live = store.config();
        var originalShots = live.shots;
        var draft = live.copy();
        draft.enabled = false;
        draft.music = true;
        draft.shots.remove(Shot.Type.ARC);
        assertTrue(live.enabled && !live.music && live.shots.contains(Shot.Type.ARC));

        Files.createDirectory(path);
        var marker = Files.writeString(path.resolve("preserved"), "unchanged");
        assertFalse(store.save(draft));
        assertFalse(store.error().isEmpty());
        assertTrue(live.enabled && !live.music && live.shots.contains(Shot.Type.ARC));
        assertEquals("unchanged", Files.readString(marker));
        try (var files = Files.list(directory)) {
            assertEquals(1, files.count(), "Temporary file leaked after a failed move");
        }

        Files.move(path, directory.resolve("preserved"));
        assertTrue(store.save(draft));
        assertTrue(store.error().isEmpty());
        assertSame(live, store.config());
        assertSame(originalShots, live.shots);
        assertFalse(live.enabled);
        assertTrue(live.music);
        assertFalse(live.shots.contains(Shot.Type.ARC));
        draft.shots.clear();
        draft.music = false;
        assertTrue(live.music);
        assertEquals(new ConfigStore(path).config().shots, live.shots);
    }

    @Test void everySettingSurvivesCopyAndSave() throws Exception {
        var path = directory.resolve("settings.json");
        var store = new ConfigStore(path);
        var draft = store.config().copy();
        draft.enabled = draft.automatic = draft.autoFishing = draft.frontTravel = false;
        draft.idleSeconds = 72;
        draft.motion = CinematicConfig.Motion.REDUCED;
        draft.subject = CinematicConfig.Subject.SCENERY;
        draft.playerShare = 43;
        draft.pace = CinematicConfig.Pace.QUICK;
        draft.transition = CinematicConfig.Transition.FADE;
        draft.shots = EnumSet.of(Shot.Type.OVERLOOK, Shot.Type.CAST_LINE);
        draft.useGameFov = draft.hideHud = draft.hidePlayerNames = false;
        draft.customFov = 115;
        draft.cinematicFps = 144;
        draft.letterbox = draft.music = draft.unfocused = true;
        draft.soundtrack = CinematicConfig.Soundtrack.CUSTOM;
        draft.musicVolume = 67;
        draft.customMusic = "example:evening";
        draft.keepChat = draft.wildlife = false;
        var gson = new Gson();
        var expected = gson.toJsonTree(draft);
        assertEquals(expected, gson.toJsonTree(draft.copy()));
        assertTrue(store.save(draft));
        assertEquals(expected, gson.toJsonTree(store.config()));
        assertEquals(expected, gson.toJsonTree(new ConfigStore(path).config()));
        var written = JsonParser.parseString(Files.readString(path)).getAsJsonObject();
        assertEquals("reduced", written.get("motion").getAsString());
        assertEquals("fade", written.get("transition").getAsString());
        assertEquals("custom", written.get("soundtrack").getAsString());
        assertTrue(written.getAsJsonArray("shots").contains(new JsonPrimitive("cast_line")));
        assertTrue(written.getAsJsonArray("knownShots").contains(new JsonPrimitive("pass_by")));
        assertEquals(expected.getAsJsonObject().size() + 1, written.size());
    }

    @Test void savedBoundsMatchTheLiveValuesWithoutChangingTheDraft() {
        var path = directory.resolve("settings.json");
        var store = new ConfigStore(path);
        var draft = store.config().copy();
        draft.customFov = draft.musicVolume = draft.cinematicFps = 999;
        draft.playerShare = draft.idleSeconds = -10;
        draft.shots.clear();
        assertTrue(store.save(draft));
        assertEquals(999, draft.cinematicFps);
        assertTrue(draft.shots.isEmpty());
        for (var settings : new CinematicConfig[]{store.config(), new ConfigStore(path).config()}) {
            assertEquals(240, settings.cinematicFps);
            assertEquals(140, settings.customFov);
            assertEquals(100, settings.musicVolume);
            assertEquals(10, settings.idleSeconds);
            assertEquals(0, settings.playerShare);
            assertEquals(EnumSet.allOf(Shot.Type.class), settings.shots);
        }
    }

    @Test void invalidContainersAreNotCoercedToEnumChoices() throws Exception {
        var path = directory.resolve("settings.json");
        Files.writeString(path, """
            {"motion":["still"],"subject":["player"],"pace":["quick"],"transition":["fade"],
             "soundtrack":["custom"],"shots":[["pan"],"CRANE",0,true,{},null],"customMusic":["ignored"]}
            """);
        var store = new ConfigStore(path);
        assertTrue(store.readable());
        var settings = store.config();
        var defaults = new CinematicConfig();
        assertEquals(defaults.motion, settings.motion);
        assertEquals(defaults.subject, settings.subject);
        assertEquals(defaults.pace, settings.pace);
        assertEquals(defaults.transition, settings.transition);
        assertEquals(defaults.soundtrack, settings.soundtrack);
        assertEquals(defaults.customMusic, settings.customMusic);
        assertEquals(EnumSet.of(Shot.Type.CRANE), settings.shots);
    }

    @Test void preservesFutureSelectionsAndDisabledChoicesAcrossSaves() throws Exception {
        var path = directory.resolve("settings.json");
        Files.writeString(path, """
            {"future":{"value":null},"shots":["pan","future_selected"],
             "knownShots":["pan","arc","future_selected","future_disabled"]}
            """);
        var store = new ConfigStore(path);
        assertFalse(store.config().shots.contains(Shot.Type.ARC));
        assertTrue(store.config().shots.contains(Shot.Type.OVERLOOK));
        var draft = store.config().copy();
        draft.shots = EnumSet.of(Shot.Type.TRAIL);
        assertTrue(store.save(draft));
        assertTrue(store.save());
        var json = JsonParser.parseString(Files.readString(path)).getAsJsonObject();
        assertTrue(json.getAsJsonObject("future").get("value").isJsonNull());
        var selected = json.getAsJsonArray("shots");
        var known = json.getAsJsonArray("knownShots");
        assertEquals(2, selected.size());
        assertEquals(Shot.Type.values().length + 2, known.size());
        assertTrue(selected.contains(new JsonPrimitive("future_selected")));
        assertFalse(selected.contains(new JsonPrimitive("future_disabled")));
        assertTrue(known.contains(new JsonPrimitive("future_selected")));
        assertTrue(known.contains(new JsonPrimitive("future_disabled")));
        assertEquals(draft.shots, new ConfigStore(path).config().shots);
    }

    @Test void savingOtherSettingsPreservesAnEntirelyNewerShotSelection() throws Exception {
        var path = directory.resolve("settings.json");
        var data = JsonParser.parseString("""
            {"shots":["future_selected"],"knownShots":["future_selected","future_disabled"]}
            """).getAsJsonObject();
        for (var type : Shot.Type.values()) data.getAsJsonArray("knownShots").add(type.name());
        Files.writeString(path, data.toString());
        var store = new ConfigStore(path);
        assertEquals(EnumSet.allOf(Shot.Type.class), store.config().shots);
        var draft = store.config().copy();
        draft.idleSeconds = 120;
        assertTrue(store.save(draft));
        var saved = JsonParser.parseString(Files.readString(path)).getAsJsonObject();
        assertEquals(data.get("shots"), saved.get("shots"));
        assertEquals(data.get("knownShots"), saved.get("knownShots"));
        var reload = new ConfigStore(path);
        assertEquals(120, reload.config().idleSeconds);
        assertEquals(store.config().shots, reload.config().shots);

        draft.shots = EnumSet.of(Shot.Type.PAN);
        assertTrue(reload.save(draft));
        assertEquals(draft.shots, new ConfigStore(path).config().shots);
        saved = JsonParser.parseString(Files.readString(path)).getAsJsonObject();
        assertTrue(saved.getAsJsonArray("shots").contains(new JsonPrimitive("future_selected")));
    }

    @Test void overlongSoundEventsCannotAlterASavedConfig() throws Exception {
        var path = directory.resolve("settings.json");
        var store = new ConfigStore(path);
        assertTrue(store.save());
        String saved = Files.readString(path);
        var draft = store.config().copy();
        draft.music = true;
        draft.customMusic = "x".repeat(CinematicConfig.MAX_CUSTOM_MUSIC_LENGTH + 1);
        assertFalse(store.save(draft));
        assertEquals(saved, Files.readString(path));
        assertFalse(store.config().music);
        draft.customMusic = "x".repeat(CinematicConfig.MAX_CUSTOM_MUSIC_LENGTH);
        assertTrue(store.save(draft));
        assertEquals(draft.customMusic, new ConfigStore(path).config().customMusic);
    }

    @Test void malformedDocumentsCannotBeReplacedByADraft() throws Exception {
        var path = Files.writeString(directory.resolve("settings.json"), "{bad");
        var store = new ConfigStore(path);
        var draft = store.config().copy();
        draft.enabled = true;
        assertFalse(store.save(draft));
        assertFalse(store.config().enabled);
        assertEquals("{bad", Files.readString(path));
    }
}
