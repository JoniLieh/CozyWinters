package dev.cozywinter.season;

import dev.cozywinter.config.ConfigManager;
import dev.cozywinter.config.WinterMode;
import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.time.LocalDate;
import java.time.MonthDay;

public final class SeasonService {

    private final JavaPlugin plugin;
    private final ConfigManager configManager;
    private final Runnable onWinterStateFlipped;

    private volatile boolean winterActive;
    private volatile boolean christmasActive;
    private BukkitTask checkTask;

    public SeasonService(JavaPlugin plugin, ConfigManager configManager, Runnable onWinterStateFlipped) {
        this.plugin = plugin;
        this.configManager = configManager;
        this.onWinterStateFlipped = onWinterStateFlipped;
    }

    public void start() {
        evaluate(false);
        // Check every 5 minutes asynchronously (6000 ticks) for AUTO mode date transitions
        this.checkTask = Bukkit.getScheduler().runTaskTimerAsynchronously(plugin, () -> {
            if (evaluate(true) && onWinterStateFlipped != null) {
                Bukkit.getScheduler().runTask(plugin, onWinterStateFlipped);
            }
        }, 6000L, 6000L);
    }

    public void stop() {
        if (checkTask != null) {
            checkTask.cancel();
            checkTask = null;
        }
    }

    /**
     * Re-evaluates winter & christmas flags from current config and real-life date.
     *
     * @return true if winterActive changed compared to its previous value.
     */
    public boolean evaluate(boolean notifyChange) {
        ConfigManager.Settings settings = configManager.get();
        LocalDate today = LocalDate.now(settings.timezone());
        MonthDay currentMd = MonthDay.from(today);

        boolean newWinter = switch (settings.mode()) {
            case ON -> true;
            case OFF -> false;
            case AUTO -> isInRange(currentMd, settings.winterStart(), settings.winterEnd());
        };

        boolean newChristmas = settings.christmasEnabled()
                && newWinter
                && isInRange(currentMd, settings.christmasStart(), settings.christmasEnd());

        boolean changed = (newWinter != this.winterActive);
        this.winterActive = newWinter;
        this.christmasActive = newChristmas;

        if (changed && notifyChange) {
            plugin.getLogger().info("Winter-Status automatisch gewechselt: " + (newWinter ? "AKTIV" : "INAKTIV"));
        }
        return changed;
    }

    public boolean isWinterActive() {
        return winterActive;
    }

    public boolean isChristmasActive() {
        return christmasActive;
    }

    public LocalDate currentDate() {
        return LocalDate.now(configManager.get().timezone());
    }

    /**
     * Handles both normal ranges (e.g. 12-20..12-26) and year-wrapping ranges (e.g. 12-01..02-28).
     */
    public static boolean isInRange(MonthDay current, MonthDay start, MonthDay end) {
        if (!start.isAfter(end)) {
            return !current.isBefore(start) && !current.isAfter(end);
        }
        // Wraps across New Year (e.g., Dec 1 -> Feb 28)
        return !current.isBefore(start) || !current.isAfter(end);
    }
}
