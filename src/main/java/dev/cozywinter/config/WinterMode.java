package dev.cozywinter.config;

import java.util.Locale;

public enum WinterMode {
    AUTO,
    ON,
    OFF;

    public static WinterMode fromString(String value, WinterMode fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        try {
            return WinterMode.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            return fallback;
        }
    }
}
