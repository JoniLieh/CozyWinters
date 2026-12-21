package dev.cozywinter.refresh;

import dev.cozywinter.config.ConfigManager;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;

/**
 * Throttled live chunk refresher so switching /winter on|off|auto updates clients
 * smoothly without main-thread lag spikes.
 */
public final class ChunkRefreshService {

    private record ChunkTarget(UUID worldId, int chunkX, int chunkZ) {}

    public record RefreshSummary(int chunkCount, int playerCount) {}

    private final JavaPlugin plugin;
    private final ConfigManager configManager;
    private final Queue<ChunkTarget> queue = new ArrayDeque<>();
    private BukkitTask activeTask;

    public ChunkRefreshService(JavaPlugin plugin, ConfigManager configManager) {
        this.plugin = plugin;
        this.configManager = configManager;
    }

    public RefreshSummary refreshAllEnabledWorlds() {
        Set<String> enabledWorlds = configManager.get().enabledWorlds();
        Set<ChunkTarget> uniqueTargets = new HashSet<>();
        int affectedPlayers = 0;

        for (Player player : Bukkit.getOnlinePlayers()) {
            World world = player.getWorld();
            if (!enabledWorlds.contains(world.getName())) {
                continue;
            }
            affectedPlayers++;
            UUID worldId = world.getUID();
            // Paper's exact set of chunks currently loaded on this client (includes +1 border ring & ViewDistanceTweaks)
            for (Chunk chunk : player.getSentChunks()) {
                uniqueTargets.add(new ChunkTarget(worldId, chunk.getX(), chunk.getZ()));
            }
        }

        queue.clear();
        queue.addAll(uniqueTargets);

        if (!queue.isEmpty() && activeTask == null) {
            startDrainTask();
        }

        return new RefreshSummary(uniqueTargets.size(), affectedPlayers);
    }

    public void stop() {
        if (activeTask != null) {
            activeTask.cancel();
            activeTask = null;
        }
        queue.clear();
    }

    @SuppressWarnings("deprecation")
    private void startDrainTask() {
        this.activeTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            int budget = configManager.get().chunksPerTick();
            int processed = 0;
            while (processed < budget && !queue.isEmpty()) {
                ChunkTarget target = queue.poll();
                World world = Bukkit.getWorld(target.worldId());
                if (world != null && world.isChunkLoaded(target.chunkX(), target.chunkZ())) {
                    world.refreshChunk(target.chunkX(), target.chunkZ());
                    processed++;
                }
            }
            if (queue.isEmpty() && activeTask != null) {
                activeTask.cancel();
                activeTask = null;
            }
        }, 1L, 1L);
    }
}
