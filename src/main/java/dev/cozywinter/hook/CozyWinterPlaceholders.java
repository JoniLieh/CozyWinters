package dev.cozywinter.hook;

import dev.cozywinter.CozyWinterPlugin;
import dev.cozywinter.config.ConfigManager;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * Optional PlaceholderAPI expansion (%cozywinters_<placeholder>%).
 * Persists across /papi reload and introduces zero overhead when PAPI is not installed.
 */
public final class CozyWinterPlaceholders extends PlaceholderExpansion {

    private static final DateTimeFormatter MONTH_DAY_FMT = DateTimeFormatter.ofPattern("MM-dd");

    private final CozyWinterPlugin plugin;

    public CozyWinterPlaceholders(CozyWinterPlugin plugin) {
        this.plugin = plugin;
    }

    /**
     * Registers this expansion and returns an unregister callback.
     * Isolated here so CozyWinterPlugin bytecode never references PlaceholderExpansion directly.
     */
    public static Runnable tryRegister(CozyWinterPlugin plugin) {
        CozyWinterPlaceholders expansion = new CozyWinterPlaceholders(plugin);
        if (expansion.register()) {
            return expansion::unregister;
        }
        return null;
    }

    @Override
    public @NotNull String getIdentifier() {
        return "cozywinters";
    }

    @Override
    public @NotNull String getAuthor() {
        return "JoniLieh";
    }

    @Override
    public @NotNull String getVersion() {
        return plugin.getPluginMeta().getVersion();
    }

    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public boolean canRegister() {
        return true;
    }

    @Override
    public @Nullable String onRequest(@Nullable OfflinePlayer offlinePlayer, @NotNull String params) {
        ConfigManager.Settings settings = plugin.getConfigManager().get();
        boolean winterActive = plugin.getSeasonService().isWinterActive();

        return switch (params.toLowerCase(Locale.ROOT)) {
            case "active" -> String.valueOf(winterActive);
            case "status" -> {
                boolean german = "de".equals(settings.language());
                yield winterActive ? (german ? "Aktiv" : "Active") : (german ? "Inaktiv" : "Inactive");
            }
            case "mode" -> settings.mode().name();
            case "preset" -> settings.preset().name();
            case "christmas" -> String.valueOf(plugin.getSeasonService().isChristmasActive());
            case "window" -> settings.winterStart().format(MONTH_DAY_FMT)
                    + " - " + settings.winterEnd().format(MONTH_DAY_FMT);
            case "personal" -> {
                if (offlinePlayer == null) {
                    yield "true";
                }
                yield String.valueOf(!plugin.getPlayerPreferenceService().isOptedOut(offlinePlayer.getUniqueId()));
            }
            case "effective" -> {
                if (!winterActive) {
                    yield "false";
                }
                if (offlinePlayer == null) {
                    yield "true";
                }
                if (plugin.getPlayerPreferenceService().isOptedOut(offlinePlayer.getUniqueId())) {
                    yield "false";
                }
                if (offlinePlayer instanceof Player online) {
                    yield String.valueOf(settings.enabledWorlds().contains(online.getWorld().getName()));
                }
                yield "true";
            }
            default -> null;
        };
    }
}
