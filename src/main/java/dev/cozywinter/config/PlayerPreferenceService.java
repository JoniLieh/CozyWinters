package dev.cozywinter.config;

import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Thread-safe per-player winter opt-out storage (persisted in player-prefs.yml, never touches config.yml).
 * Lock-free O(1) lookup safe for Netty I/O threads and main server thread.
 */
public final class PlayerPreferenceService {

    private final JavaPlugin plugin;
    private final ConfigManager configManager;
    private final File prefsFile;
    private final Set<UUID> optedOut = ConcurrentHashMap.newKeySet();

    public PlayerPreferenceService(JavaPlugin plugin, ConfigManager configManager) {
        this.plugin = plugin;
        this.configManager = configManager;
        this.prefsFile = new File(plugin.getDataFolder(), "player-prefs.yml");
    }

    public void load() {
        optedOut.clear();
        if (!prefsFile.exists()) {
            return;
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(prefsFile);
        for (String raw : yaml.getStringList("opted-out")) {
            try {
                optedOut.add(UUID.fromString(raw));
            } catch (IllegalArgumentException ignored) {
                // Ignore malformed UUID entries
            }
        }
    }

    /**
     * Returns true if per-player toggling is enabled in config and the player has opted out.
     */
    public boolean isOptedOut(UUID uuid) {
        return uuid != null && configManager.get().allowPlayerToggle() && optedOut.contains(uuid);
    }

    /**
     * Toggles winter effects for a player.
     *
     * @return true if winter is now ENABLED for this player, false if DISABLED (opted out).
     */
    public boolean toggle(UUID uuid) {
        boolean nowEnabled;
        if (optedOut.remove(uuid)) {
            nowEnabled = true;
        } else {
            optedOut.add(uuid);
            nowEnabled = false;
        }
        save();
        return nowEnabled;
    }

    private void save() {
        YamlConfiguration yaml = new YamlConfiguration();
        List<String> list = new ArrayList<>(optedOut.size());
        for (UUID uuid : optedOut) {
            list.add(uuid.toString());
        }
        yaml.set("opted-out", list);
        try {
            if (!plugin.getDataFolder().exists()) {
                plugin.getDataFolder().mkdirs();
            }
            yaml.save(prefsFile);
        } catch (IOException ex) {
            plugin.getLogger().warning("Could not save player-prefs.yml: " + ex.getMessage());
        }
    }
}
