package dev.ohneb.afkcinematics.core.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.google.gson.JsonSerializer;
import dev.ohneb.afkcinematics.core.Shot;

import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.ReadOnlyFileSystemException;
import java.util.EnumSet;
import java.util.Locale;

public final class ConfigStore {
    private static final Gson JSON = new GsonBuilder()
        .registerTypeHierarchyAdapter(Enum.class, (JsonSerializer<Enum<?>>) (value, type, context) ->
            new JsonPrimitive(value.name().toLowerCase(Locale.ROOT)))
        .setPrettyPrinting().serializeNulls().create();

    private final CinematicConfig config = new CinematicConfig();
    private final JsonObject unknownChoiceFallbacks = new JsonObject();
    private JsonObject document = new JsonObject();
    private ConfigFile file;
    private String error = "";

    public ConfigStore(Path path) {
        try {
            var loaded = ConfigFile.load(path);
            if (loaded.contents() != null) {
                document = JsonParser.parseString(loaded.contents()).getAsJsonObject();
                read();
            }
            file = loaded;
        } catch (IOException | RuntimeException exception) {
            config.enabled = false;
            error = "Could not read settings. The existing file was preserved.";
        }
    }

    public CinematicConfig config() { return config; }
    public boolean readable() { return file != null; }
    public String error() { return error; }

    private void read() {
        config.enabled = bool("enabled", config.enabled);
        config.automatic = bool("automatic", config.automatic);
        config.autoFishing = bool("autoFishing", config.autoFishing);
        config.autoSleep = bool("autoSleep", config.autoSleep);
        config.frontTravel = bool("frontTravel", config.frontTravel);
        config.idleSeconds = integer("idleSeconds", config.idleSeconds);
        config.motion = choice("motion", config.motion);
        config.subject = choice("subject", config.subject);
        config.playerShare = integer("playerShare", config.playerShare);
        config.pace = choice("pace", config.pace);
        config.transition = choice("transition", config.transition);
        config.shots = shots();
        config.useGameFov = bool("useGameFov", config.useGameFov);
        config.customFov = integer("customFov", config.customFov);
        config.cinematicFps = integer("cinematicFps", config.cinematicFps);
        config.hideHud = bool("hideHud", config.hideHud);
        config.hidePlayerNames = bool("hidePlayerNames", config.hidePlayerNames);
        config.letterbox = bool("letterbox", config.letterbox);
        config.music = bool("music", config.music);
        config.soundtrack = choice("soundtrack", config.soundtrack);
        config.musicVolume = integer("musicVolume", config.musicVolume);
        String event = string(document.get("customMusic"));
        if (event != null && event.length() <= CinematicConfig.MAX_CUSTOM_MUSIC_LENGTH) config.customMusic = event;
        config.unfocused = bool("unfocused", config.unfocused);
        config.keepChat = bool("keepChat", config.keepChat);
        config.wildlife = bool("wildlife", config.wildlife);
        config.normalize();
    }

    private boolean bool(String key, boolean fallback) {
        var value = document.get(key);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isBoolean() ? value.getAsBoolean() : fallback;
    }

    private int integer(String key, int fallback) {
        var value = document.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) return fallback;
        try {
            return value.getAsBigDecimal().intValueExact();
        } catch (ArithmeticException | NumberFormatException exception) {
            return fallback;
        }
    }

    private static String string(JsonElement value) {
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString() ? value.getAsString() : null;
    }

    private <T extends Enum<T>> T choice(String key, T fallback) {
        String name = string(document.get(key));
        T choice = parse(fallback.getDeclaringClass(), name);
        if (name != null && choice == null) unknownChoiceFallbacks.add(key, JSON.toJsonTree(fallback));
        return choice == null ? fallback : choice;
    }

    private static <T extends Enum<T>> T parse(Class<T> type, String value) {
        if (value == null) return null;
        try {
            return Enum.valueOf(type, value.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private EnumSet<Shot.Type> shots() {
        var selected = types("shots");
        if (selected.isEmpty() || !(document.get("knownShots") instanceof JsonArray catalog)) return selected;
        // A broken catalog cannot distinguish newly available shots from disabled ones.
        for (var item : catalog) {
            String name = string(item);
            if (name == null || name.isBlank()) return selected;
        }
        var known = types("knownShots");
        if (known.containsAll(selected)) selected.addAll(EnumSet.complementOf(known));
        return selected;
    }

    private EnumSet<Shot.Type> types(String key) {
        var types = EnumSet.noneOf(Shot.Type.class);
        if (document.get(key) instanceof JsonArray list) {
            for (var item : list) {
                Shot.Type type = parse(Shot.Type.class, string(item));
                if (type != null) types.add(type);
            }
        }
        return types;
    }

    private JsonObject encode(CinematicConfig snapshot) {
        var updated = JSON.toJsonTree(snapshot).getAsJsonObject();
        // Keep a newer version's choice on disk while this version uses its fallback.
        for (var entry : unknownChoiceFallbacks.entrySet()) {
            if (entry.getValue().equals(updated.get(entry.getKey()))) updated.remove(entry.getKey());
        }
        // The runtime enables a fallback if every selected shot comes from a newer version.
        // Saving an unrelated setting must preserve both original lists in that case.
        if (snapshot.shots.size() == Shot.Type.values().length && onlyUnknownShots()) {
            updated.remove("shots");
        } else {
            updated.add("knownShots", JSON.toJsonTree(Shot.Type.values()));
            keepUnknownShots(updated, "shots");
            keepUnknownShots(updated, "knownShots");
        }
        for (var entry : document.entrySet()) {
            if (!updated.has(entry.getKey())) updated.add(entry.getKey(), entry.getValue());
        }
        return updated;
    }

    private boolean onlyUnknownShots() {
        if (!(document.get("shots") instanceof JsonArray existing) || !types("shots").isEmpty()) return false;
        for (var item : existing) if (string(item) != null) return true;
        return false;
    }

    // Retaining the two lists independently preserves disabled choices from newer versions.
    private void keepUnknownShots(JsonObject updated, String key) {
        if (!(document.get(key) instanceof JsonArray existing)) return;
        var list = updated.getAsJsonArray(key);
        for (var item : existing) {
            String name = string(item);
            if (name != null && parse(Shot.Type.class, name) == null) list.add(name);
        }
    }

    public boolean save() { return save(config); }

    /** Publish the persisted snapshot in place, keeping active sessions bound to the same config. */
    public boolean save(CinematicConfig draft) {
        if (!readable()) return false;
        if (draft == null || draft.shots == null || config.shots == null || draft.motion == null
            || draft.subject == null || draft.pace == null || draft.transition == null || draft.soundtrack == null) {
            error = "Incomplete settings.";
            return false;
        }
        if (draft.customMusic == null || draft.customMusic.length() > CinematicConfig.MAX_CUSTOM_MUSIC_LENGTH) {
            error = "Invalid custom sound event.";
            return false;
        }
        var snapshot = draft.copy();
        snapshot.normalize();
        var updated = encode(snapshot);
        try {
            file = file.write(JSON.toJson(updated) + "\n");
        } catch (IOException | SecurityException | ReadOnlyFileSystemException exception) {
            error = "Could not save settings.";
            return false;
        }
        // Only a successful replacement retires an unknown choice.
        unknownChoiceFallbacks.keySet().removeIf(key -> !document.get(key).equals(updated.get(key)));
        document = updated;
        config.copyFrom(snapshot);
        error = "";
        return true;
    }
}
