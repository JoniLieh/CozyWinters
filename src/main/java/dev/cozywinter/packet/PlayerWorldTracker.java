package dev.cozywinter.packet;

import dev.cozywinter.config.ConfigManager;
import io.papermc.paper.event.player.AsyncPlayerSpawnLocationEvent;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Maintains a thread-safe map of whether each online player is currently in an enabled world.
 * Updates before initial/cross-world chunks are sent so the Netty PacketListener never calls Bukkit API.
 */
public final class PlayerWorldTracker implements Listener {

    private final ConfigManager configManager;
    private final ConcurrentHashMap<UUID, Boolean> enabledPlayers = new ConcurrentHashMap<>();

    public PlayerWorldTracker(ConfigManager configManager) {
        this.configManager = configManager;
    }

    public boolean isInEnabledWorld(UUID uuid) {
        if (uuid == null) {
            return false;
        }
        return Boolean.TRUE.equals(enabledPlayers.get(uuid));
    }

    public void refreshAllOnlinePlayers() {
        Set<String> enabledWorlds = configManager.get().enabledWorlds();
        enabledPlayers.clear();
        for (Player player : Bukkit.getOnlinePlayers()) {
            enabledPlayers.put(player.getUniqueId(), enabledWorlds.contains(player.getWorld().getName()));
        }
    }

    private void update(UUID uuid, World world) {
        if (uuid == null || world == null) {
            return;
        }
        enabledPlayers.put(uuid, configManager.get().enabledWorlds().contains(world.getName()));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onSpawnLocation(AsyncPlayerSpawnLocationEvent event) {
        Location loc = event.getSpawnLocation();
        UUID uuid = event.getConnection().getProfile().getId();
        if (uuid != null && loc != null && loc.getWorld() != null) {
            update(uuid, loc.getWorld());
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent event) {
        update(event.getPlayer().getUniqueId(), event.getPlayer().getWorld());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        Location to = event.getTo();
        if (to != null && to.getWorld() != null && !to.getWorld().equals(event.getFrom().getWorld())) {
            update(event.getPlayer().getUniqueId(), to.getWorld());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRespawn(PlayerRespawnEvent event) {
        Location loc = event.getRespawnLocation();
        if (loc != null && loc.getWorld() != null) {
            update(event.getPlayer().getUniqueId(), loc.getWorld());
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onWorldChange(PlayerChangedWorldEvent event) {
        update(event.getPlayer().getUniqueId(), event.getPlayer().getWorld());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        enabledPlayers.remove(event.getPlayer().getUniqueId());
    }
}
