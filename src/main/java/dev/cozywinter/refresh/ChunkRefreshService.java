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
    private final Set<ChunkTarget> queuedSet = new HashSet<>();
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
        queuedSet.clear();
        for (ChunkTarget target : uniqueTargets) {
            queuedSet.add(target);
            queue.add(target);
        }

        if (!queue.isEmpty() && activeTask == null) {
            startDrainTask();
        }

        return new RefreshSummary(uniqueTargets.size(), affectedPlayers);
    }

    public RefreshSummary refreshPlayer(Player player) {
        World world = player.getWorld();
        if (!configManager.get().enabledWorlds().contains(world.getName())) {
            return new RefreshSummary(0, 0);
        }
        UUID worldId = world.getUID();
        int added = 0;
        for (Chunk chunk : player.getSentChunks()) {
            ChunkTarget target = new ChunkTarget(worldId, chunk.getX(), chunk.getZ());
            if (queuedSet.add(target)) {
                queue.add(target);
                added++;
            }
        }
        if (!queue.isEmpty() && activeTask == null) {
            startDrainTask();
        }
        return new RefreshSummary(added, 1);
    }

    public void stop() {
        if (activeTask != null) {
            activeTask.cancel();
            activeTask = null;
        }
        queue.clear();
        queuedSet.clear();
    }

    @SuppressWarnings("deprecation")
    private void startDrainTask() {
        this.activeTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            int budget = configManager.get().chunksPerTick();
            int processed = 0;
            while (processed < budget && !queue.isEmpty()) {
                ChunkTarget target = queue.poll();
                queuedSet.remove(target);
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
