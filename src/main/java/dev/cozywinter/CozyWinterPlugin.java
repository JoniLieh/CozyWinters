package dev.cozywinter;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerCommon;
import dev.cozywinter.biome.BiomeMappingCache;
import dev.cozywinter.command.WinterCommand;
import dev.cozywinter.config.ConfigManager;
import dev.cozywinter.config.PlayerPreferenceService;
import dev.cozywinter.events.CalendarEventService;
import dev.cozywinter.extras.CozyExtrasService;
import dev.cozywinter.ground.GroundWinterService;
import dev.cozywinter.packet.ChunkBiomeSpoofer;
import dev.cozywinter.packet.PlayerWorldTracker;
import dev.cozywinter.refresh.ChunkRefreshService;
import dev.cozywinter.season.SeasonService;
import dev.cozywinter.weather.WeatherService;
import dev.cozywinter.wildlife.WinterWildlifeService;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import org.bukkit.Bukkit;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.List;

public final class CozyWinterPlugin extends JavaPlugin {

    private ConfigManager configManager;
    private PlayerPreferenceService playerPreferenceService;
    private SeasonService seasonService;
    private BiomeMappingCache biomeMappingCache;
    private PlayerWorldTracker playerWorldTracker;
    private ChunkRefreshService chunkRefreshService;
    private WeatherService weatherService;
    private GroundWinterService groundWinterService;
    private CozyExtrasService cozyExtrasService;
    private WinterWildlifeService wildlifeService;
    private CalendarEventService calendarEventService;
    private ChunkBiomeSpoofer chunkBiomeSpoofer;
    private PacketListenerCommon packetListenerHandle;

    @Override
    public void onEnable() {
        this.configManager = new ConfigManager(this);
        this.configManager.load();

        this.playerPreferenceService = new PlayerPreferenceService(this, configManager);
        this.playerPreferenceService.load();

        this.chunkRefreshService = new ChunkRefreshService(this, configManager);
        this.seasonService = new SeasonService(this, configManager, () -> {
            chunkRefreshService.refreshAllEnabledWorlds();
            if (groundWinterService != null) {
                groundWinterService.onWinterStateChanged();
            }
        });
        this.biomeMappingCache = new BiomeMappingCache(this, configManager);
        this.playerWorldTracker = new PlayerWorldTracker(configManager);
        this.weatherService = new WeatherService(this, configManager, seasonService);
        this.groundWinterService = new GroundWinterService(this, configManager, seasonService, playerPreferenceService);
        this.cozyExtrasService = new CozyExtrasService(this, configManager, seasonService, playerPreferenceService);
        this.wildlifeService = new WinterWildlifeService(this, configManager, seasonService, playerPreferenceService);
        this.calendarEventService = new CalendarEventService(this, configManager, playerPreferenceService);

        this.biomeMappingCache.rebuild();
        this.seasonService.start();
        this.playerWorldTracker.refreshAllOnlinePlayers();
        this.weatherService.restart();
        this.groundWinterService.restart();
        this.cozyExtrasService.restart();
        this.wildlifeService.restart();
        this.calendarEventService.restart();

        PluginManager pm = Bukkit.getPluginManager();
        pm.registerEvents(playerWorldTracker, this);
        pm.registerEvents(weatherService, this);
        pm.registerEvents(cozyExtrasService, this);
        pm.registerEvents(wildlifeService, this);
        pm.registerEvents(calendarEventService, this);

        this.chunkBiomeSpoofer = new ChunkBiomeSpoofer(seasonService, biomeMappingCache, playerWorldTracker, playerPreferenceService);
        this.packetListenerHandle = PacketEvents.getAPI().getEventManager().registerListener(this.chunkBiomeSpoofer);

        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event ->
                event.registrar().register(
                        "winter",
                        "Manage CozyWinters status and winter atmosphere",
                        List.of("cozywinters", "cozywinter"),
                        new WinterCommand(this)
                )
        );

        getLogger().info("CozyWinters enabled | Mode: " + configManager.get().mode()
                + " | Preset: " + configManager.get().preset()
                + " | Language: " + configManager.get().language()
                + " | Winter: " + (seasonService.isWinterActive() ? "ACTIVE" : "INACTIVE"));
    }

    @Override
    public void onDisable() {
        // Wichtig: config.yml wird beim Shutdown NIEMALS ueberschrieben.
        if (packetListenerHandle != null) {
            PacketEvents.getAPI().getEventManager().unregisterListener(packetListenerHandle);
            packetListenerHandle = null;
        }
        if (calendarEventService != null) {
            calendarEventService.stop();
        }
        if (wildlifeService != null) {
            wildlifeService.stop();
        }
        if (cozyExtrasService != null) {
            cozyExtrasService.stop();
        }
        if (groundWinterService != null) {
            groundWinterService.stop();
        }
        if (weatherService != null) {
            weatherService.stop();
        }
        if (chunkRefreshService != null) {
            chunkRefreshService.stop();
        }
        if (seasonService != null) {
            seasonService.stop();
        }
    }

    public ChunkRefreshService.RefreshSummary reloadPlugin() {
        configManager.load();
        playerPreferenceService.load();
        seasonService.evaluate(false);
        biomeMappingCache.rebuild();
        playerWorldTracker.refreshAllOnlinePlayers();
        weatherService.restart();
        groundWinterService.restart();
        cozyExtrasService.restart();
        wildlifeService.restart();
        calendarEventService.restart();
        return chunkRefreshService.refreshAllEnabledWorlds();
    }

    public ConfigManager getConfigManager() {
        return configManager;
    }

    public PlayerPreferenceService getPlayerPreferenceService() {
        return playerPreferenceService;
    }

    public SeasonService getSeasonService() {
        return seasonService;
    }

    public ChunkRefreshService getChunkRefreshService() {
        return chunkRefreshService;
    }

    public WeatherService getWeatherService() {
        return weatherService;
    }

    public GroundWinterService getGroundWinterService() {
        return groundWinterService;
    }

    public BiomeMappingCache getBiomeMappingCache() {
        return biomeMappingCache;
    }

    public ChunkBiomeSpoofer getChunkBiomeSpoofer() {
        return chunkBiomeSpoofer;
    }
}
