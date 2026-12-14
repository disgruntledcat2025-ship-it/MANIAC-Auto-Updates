package com.maniacgamemod;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * Writes the existing server-settings JSON without exposing a partially
 * written destination file.
 */
public final class ManiacServerSettingsStore {
    private ManiacServerSettingsStore() {
    }

    public static void writeAtomically(Path target, String json) {
        if (target == null || json == null) {
            ManiacGameMod.LOGGER.error("Cannot save MANIAC server settings: target path or JSON content is null.");
            return;
        }

        Path temporary = null;
        try {
            Path parent = target.getParent();
            if (parent == null) {
                throw new IOException("MANIAC server settings path has no parent directory: " + target);
            }

            Files.createDirectories(parent);
            temporary = Files.createTempFile(
                    parent,
                    target.getFileName().toString() + ".",
                    ".tmp"
            );

            Files.writeString(temporary, json, StandardCharsets.UTF_8);

            try {
                Files.move(
                        temporary,
                        target,
                        StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING
                );
                temporary = null;
            } catch (AtomicMoveNotSupportedException exception) {
                throw new IOException(
                        "Atomic replacement is not supported for MANIAC server settings; the previous file was left untouched.",
                        exception
                );
            }
        } catch (IOException | RuntimeException exception) {
            ManiacGameMod.LOGGER.error(
                    "Unable to atomically save MANIAC server settings to " + target + ". The previous file was left untouched.",
                    exception
            );
        } finally {
            if (temporary != null) {
                try {
                    Files.deleteIfExists(temporary);
                } catch (IOException | RuntimeException cleanupException) {
                    ManiacGameMod.LOGGER.warn(
                            "Unable to remove temporary MANIAC server settings file " + temporary,
                            cleanupException
                    );
                }
            }
        }
    }
}
