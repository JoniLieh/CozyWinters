package dev.cozywinter.weather;

import dev.cozywinter.config.ConfigManager;
import dev.cozywinter.season.SeasonService;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.weather.ThunderChangeEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Optional cozy winter weather controller:
 * - Optionally suppresses thunderstorms during winter in enabled worlds.
 * - Separate day and night snowfall probabilities; checks nightfall promptly so snowfall
 *   can start right at sunset (e.g. snow-chance-night-percent: 100 = every winter night).
 */
public final class WeatherService implements Listener {

    private static final long NIGHT_START_TIME = 13000L;
    private static final long NIGHT_END_TIME = 23000L;
    private static final long NIGHT_CHECK_PERIOD_TICKS = 300L; // 15 seconds

    private final JavaPlugin plugin;
    private final ConfigManager configManager;
    private final SeasonService seasonService;

    private final Map<UUID, Long> lastNightRollDay = new HashMap<>();
    private BukkitTask dayWeatherTask;
    private BukkitTask nightOnsetTask;
    private BukkitTask longerNightTask;

    public WeatherService(JavaPlugin plugin, ConfigManager configManager, SeasonService seasonService) {
        this.plugin = plugin;
        this.configManager = configManager;
        this.seasonService = seasonService;
    }

    public void restart() {
        stop();
        lastNightRollDay.clear();
        ConfigManager.Settings settings = configManager.get();
        if (settings.weatherEnabled() && settings.gentleSnowEnabled()) {
            long dayPeriodTicks = settings.weatherCheckIntervalSec() * 20L;
            this.dayWeatherTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickDaySnow, dayPeriodTicks, dayPeriodTicks);
            this.nightOnsetTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickNightOnsetSnow, 100L, NIGHT_CHECK_PERIOD_TICKS);
        }
        if (settings.longerNightsEnabled() && settings.nightExtensionPercent() > 0) {
            long nudgeEveryTicks = Math.max(2L, Math.round(100.0 / settings.nightExtensionPercent()));
            this.longerNightTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickLongerNights, nudgeEveryTicks, nudgeEveryTicks);
        }
    }

    public void stop() {
        if (dayWeatherTask != null) {
            dayWeatherTask.cancel();
            dayWeatherTask = null;
        }
        if (nightOnsetTask != null) {
            nightOnsetTask.cancel();
            nightOnsetTask = null;
        }
        if (longerNightTask != null) {
            longerNightTask.cancel();
            longerNightTask = null;
        }
    }

    private void tickLongerNights() {
        if (!seasonService.isWinterActive()) {
            return;
        }
        ConfigManager.Settings settings = configManager.get();
        if (!settings.longerNightsEnabled()) {
            return;
        }
        for (String worldName : settings.enabledWorlds()) {
            World world = Bukkit.getWorld(worldName);
            if (world == null || world.getPlayers().isEmpty() || world.isFixedTime()) {
                continue;
            }
            long time = world.getTime();
            if (time > NIGHT_START_TIME && time < NIGHT_END_TIME) {
                // CRITICAL: use setFullTime(fullTime - 1) instead of setTime(time - 1)!
                // CraftBukkit's setTime(time - 1) adds +23999 ticks (+1 full day), breaking moon phases & local difficulty!
                long fullTime = world.getFullTime();
                if (fullTime > 0L) {
                    world.setFullTime(fullTime - 1L);
                }
            }
        }
    }

    private void tickDaySnow() {
        if (!seasonService.isWinterActive()) {
            return;
        }
        ConfigManager.Settings settings = configManager.get();
        if (!settings.weatherEnabled() || !settings.gentleSnowEnabled()) {
            return;
        }
        int chance = settings.snowChanceDayPercent();
        if (chance <= 0) {
            return;
        }

        for (String worldName : settings.enabledWorlds()) {
            World world = Bukkit.getWorld(worldName);
            if (world == null || world.getPlayers().isEmpty() || world.hasStorm()) {
                continue;
            }
            long time = world.getTime();
            if (time >= NIGHT_START_TIME && time <= NIGHT_END_TIME) {
                continue; // Handled by night onset check
            }
            if (chance >= 100 || ThreadLocalRandom.current().nextInt(100) < chance) {
                startGentleSnow(world, settings.snowDurationSec());
            }
        }
    }

    private void tickNightOnsetSnow() {
        if (!seasonService.isWinterActive()) {
            return;
        }
        ConfigManager.Settings settings = configManager.get();
        if (!settings.weatherEnabled() || !settings.gentleSnowEnabled()) {
            return;
        }
        int nightChance = settings.snowChanceNightPercent();
        if (nightChance <= 0) {
            return;
        }

        for (String worldName : settings.enabledWorlds()) {
            World world = Bukkit.getWorld(worldName);
            if (world == null || world.getPlayers().isEmpty()) {
                continue;
            }
            long time = world.getTime();
            if (time < NIGHT_START_TIME || time > NIGHT_END_TIME) {
                continue;
            }

            long currentDay = world.getFullTime() / 24000L;
            Long prevDay = lastNightRollDay.get(world.getUID());
            if (prevDay != null && prevDay == currentDay) {
                continue; // Already rolled for tonight
            }
            lastNightRollDay.put(world.getUID(), currentDay);

            if (!world.hasStorm() && (nightChance >= 100 || ThreadLocalRandom.current().nextInt(100) < nightChance)) {
                startGentleSnow(world, settings.snowDurationSec());
            }
        }
    }

    private static void startGentleSnow(World world, int durationSec) {
        world.setStorm(true);
        world.setThundering(false);
        world.setWeatherDuration(durationSec * 20);
    }

    /**
     * Toggles calm snowfall in the specified world (for /winter snow).
     *
     * @return true if snowfall was started, false if it was stopped.
     */
    public boolean toggleSnow(World world) {
        if (world.hasStorm()) {
            world.setStorm(false);
            world.setThundering(false);
            return false;
        }
        startGentleSnow(world, configManager.get().commandSnowDurationSec());
        return true;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onThunderChange(ThunderChangeEvent event) {
        if (!event.toThunderState() || !seasonService.isWinterActive()) {
            return;
        }
        ConfigManager.Settings settings = configManager.get();
        if (!settings.weatherEnabled() || !settings.suppressThunder()) {
            return;
        }
        if (settings.enabledWorlds().contains(event.getWorld().getName())) {
            event.setCancelled(true);
        }
    }
}
