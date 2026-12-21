package dev.cozywinter.config;

import java.util.Locale;

public enum GroundMode {
    /** Weg B: Rein client-seitiges Biom-Spoofing + fallender Schnee, kein Schnee/Eis am Boden (0 MSPT, 100% spurlos). */
    NONE,
    /** Echter Schnee & begehbares Eis als Server-Bloecke (100% Survival-tauglich, gedrosselt + Auto-Tauwetter). */
    SERVER_BLOCKS;

    public static GroundMode fromString(String value, GroundMode fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        try {
            return GroundMode.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            return fallback;
        }
    }
}
