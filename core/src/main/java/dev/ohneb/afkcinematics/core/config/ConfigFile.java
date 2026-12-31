package dev.ohneb.afkcinematics.core.config;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** The file and exact text from which the current settings were loaded. */
record ConfigFile(Path path, Path target, String contents) {
    static ConfigFile load(Path path) throws IOException {
        // A dangling link is an unreadable configuration, not a free slot for a new file.
        if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) return new ConfigFile(path, null, null);
        Path target = path.toRealPath();
        return new ConfigFile(path, target, read(target));
    }

    private static String read(Path target) throws IOException {
        if (!Files.isRegularFile(target)) throw new IOException("Expected a regular settings file.");
        return Files.readString(target);
    }

    ConfigFile write(String updated) throws IOException {
        Path destination = target;
        if (destination == null) {
            Path directory = Files.createDirectories(path.toAbsolutePath().getParent());
            destination = directory.toRealPath().resolve(path.getFileName());
        }
        Path temporary = Files.createTempFile(destination.getParent(), "afk-cinematics-", ".tmp");
        try {
            Files.writeString(temporary, updated);
            if (target == null) {
                // ATOMIC_MOVE may replace an existing file even without REPLACE_EXISTING.
                Files.move(temporary, destination);
            } else {
                if (!target.equals(path.toRealPath()) || !contents.equals(read(target)))
                    throw new IOException("Settings changed on disk.");
                replace(temporary, target);
            }
        } catch (IOException | RuntimeException failure) {
            try { Files.deleteIfExists(temporary); }
            catch (IOException | RuntimeException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
        return new ConfigFile(path, destination, updated);
    }

    private static void replace(Path temporary, Path target) throws IOException {
        try {
            Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException exception) {
            Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
