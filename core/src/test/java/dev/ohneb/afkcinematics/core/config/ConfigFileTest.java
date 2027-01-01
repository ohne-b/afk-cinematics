package dev.ohneb.afkcinematics.core.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class ConfigFileTest {
    @TempDir Path directory;

    @Test void firstSavePreservesAFileCreatedByAnotherInstance() throws Exception {
        var path = directory.resolve("config/settings.json");
        var first = new ConfigStore(path);
        var second = new ConfigStore(path);
        first.config().automatic = false;
        assertTrue(first.save());
        var saved = Files.readString(path);
        var draft = second.config().copy();
        draft.music = true;
        assertFalse(second.save(draft));
        assertFalse(second.config().music);
        assertEquals(saved, Files.readString(path));
    }

    @Test void changedSettingsBlockStaleDraftsUntilTheSavedFileIsRestored() throws Exception {
        var path = directory.resolve("settings.json");
        String original = "{\"idleSeconds\":42}";
        String edited = "{\"idleSeconds\":73}";
        Files.writeString(path, original);
        var modified = Files.getLastModifiedTime(path);
        var store = new ConfigStore(path);
        var draft = store.config().copy();
        draft.music = true;

        Files.writeString(path, edited);
        Files.setLastModifiedTime(path, modified);
        assertFalse(store.save(draft));
        assertFalse(store.error().isEmpty());
        assertFalse(store.config().music);
        assertEquals(edited, Files.readString(path));
        try (var files = Files.list(directory)) {
            assertEquals(1, files.count());
        }

        Files.writeString(path, original);
        assertTrue(store.save(draft));
        assertTrue(store.error().isEmpty());
        assertTrue(store.config().music);
        assertTrue(store.save());
        Files.writeString(path, "{broken");
        assertFalse(store.save());
        assertEquals("{broken", Files.readString(path));
    }

    @Test void deletingTheFileDoesNotRestoreStaleSettingsOnSave() throws Exception {
        var path = directory.resolve("settings.json");
        var store = new ConfigStore(path);
        assertTrue(store.save());
        Files.delete(path);
        assertFalse(store.save());
        assertFalse(Files.exists(path));
    }

    @Test @DisabledOnOs(OS.WINDOWS) // Creating links on Windows can require additional privileges.
    void updatesTheLinkedFileWithoutReplacingItsLink() throws Exception {
        var target = Files.writeString(directory.resolve("shared.json"), "{\"music\":true}");
        var path = Files.createSymbolicLink(directory.resolve("settings.json"), target.getFileName());
        var store = new ConfigStore(path);
        assertTrue(store.config().music);
        store.config().music = false;
        assertTrue(store.save());
        assertTrue(Files.isSymbolicLink(path));
        assertFalse(new ConfigStore(target).config().music);

        Files.delete(target);
        var dangling = new ConfigStore(path);
        assertFalse(dangling.readable());
        assertFalse(dangling.save());
        assertTrue(Files.isSymbolicLink(path));
        assertFalse(Files.exists(target));
    }

    @Test @DisabledOnOs(OS.WINDOWS)
    void redirectingALinkBlocksSavingToEitherFile() throws Exception {
        var first = Files.writeString(directory.resolve("first.json"), "{}");
        var second = Files.writeString(directory.resolve("second.json"), "{}");
        var path = Files.createSymbolicLink(directory.resolve("settings.json"), first);
        var store = new ConfigStore(path);
        Files.delete(path);
        Files.createSymbolicLink(path, second);
        assertFalse(store.save());
        assertTrue(Files.isSameFile(path, second));
        assertEquals("{}", Files.readString(first));
        assertEquals("{}", Files.readString(second));
    }
}
