package dev.cozywinter.wildlife;

import dev.cozywinter.config.ConfigManager;
import dev.cozywinter.config.PlayerPreferenceService;
import dev.cozywinter.hook.RegionGuard;
import dev.cozywinter.season.SeasonService;
import org.bukkit.Bukkit;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Fox;
import org.bukkit.entity.Player;
import org.bukkit.entity.PolarBear;
import org.bukkit.entity.Rabbit;
import org.bukkit.entity.Snowman;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Cozy winter wildlife:
 * - Converts newly spawning foxes & rabbits in winter to snow foxes & white rabbits (0 extra mobs).
 * - Optionally spawns rare snow foxes and shoreline polar bears with strict local mob caps.
 */
public final class WinterWildlifeService implements Listener {

    private static final long SPAWN_TASK_PERIOD_TICKS = 1200L; // 60 seconds
    private static final double CAP_RADIUS = 96.0;
    private static final int MAX_NEARBY_FOXES = 3;
    private static final int MAX_NEARBY_POLAR_BEARS = 2;

    private final JavaPlugin plugin;
    private final ConfigManager configManager;
    private final SeasonService seasonService;
    private final PlayerPreferenceService playerPrefs;
    private final RegionGuard regionGuard;
    private BukkitTask spawnTask;

    public WinterWildlifeService(
            JavaPlugin plugin,
            ConfigManager configManager,
            SeasonService seasonService,
            PlayerPreferenceService playerPrefs,
            RegionGuard regionGuard
    ) {
        this.plugin = plugin;
        this.configManager = configManager;
        this.seasonService = seasonService;
        this.playerPrefs = playerPrefs;
        this.regionGuard = regionGuard;
    }

    public void restart() {
        stop();
        ConfigManager.Settings settings = configManager.get();
        if (!settings.wildlifeEnabled()) {
            return;
        }
        if (settings.wildlifeRarePolarBears() || settings.wildlifeRareSnowFoxes()) {
            this.spawnTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickRareSpawns, 600L, SPAWN_TASK_PERIOD_TICKS);
        }
    }

    public void stop() {
        if (spawnTask != null) {
            spawnTask.cancel();
            spawnTask = null;
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onCreatureSpawn(CreatureSpawnEvent event) {
        if (!seasonService.isWinterActive()) {
            return;
        }
        ConfigManager.Settings settings = configManager.get();
        if (!settings.wildlifeEnabled() || !settings.wildlifeConvertSpawns()) {
            return;
        }
        // Only convert wild natural spawns (never override player breeding genetics!)
        if (event.getSpawnReason() != CreatureSpawnEvent.SpawnReason.NATURAL) {
            return;
        }

        Location loc = event.getLocation();
        World world = loc.getWorld();
        if (world == null || !settings.enabledWorlds().contains(world.getName())) {
            return;
        }
        String biomeKey = ConfigManager.normalizeKey(world.getBiome(loc.getBlockX(), loc.getBlockY(), loc.getBlockZ()).getKey().asString());
        if (!settings.biomeMappings().containsKey(biomeKey)) {
            return;
        }

        Entity entity = event.getEntity();
        if (entity instanceof Fox fox) {
            fox.setFoxType(Fox.Type.SNOW);
        } else if (entity instanceof Rabbit rabbit) {
            rabbit.setRabbitType(Rabbit.Type.WHITE);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSnowGolemMelt(EntityDamageEvent event) {
        if (event.getCause() != EntityDamageEvent.DamageCause.MELTING || !(event.getEntity() instanceof Snowman)) {
            return;
        }
        if (!seasonService.isWinterActive()) {
            return;
        }
        ConfigManager.Settings settings = configManager.get();
        if (!settings.protectSnowGolems()) {
            return;
        }
        Location loc = event.getEntity().getLocation();
        World world = loc.getWorld();
        if (world == null || !settings.enabledWorlds().contains(world.getName())) {
            return;
        }
        String biomeKey = ConfigManager.normalizeKey(world.getBiome(loc.getBlockX(), loc.getBlockY(), loc.getBlockZ()).getKey().asString());
        if (settings.biomeMappings().containsKey(biomeKey)) {
            event.setCancelled(true);
        }
    }

    private void tickRareSpawns() {
        if (!seasonService.isWinterActive()) {
            return;
        }
        ConfigManager.Settings settings = configManager.get();
        if (!settings.wildlifeEnabled()) {
            return;
        }

        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        for (String worldName : settings.enabledWorlds()) {
            World world = Bukkit.getWorld(worldName);
            if (world == null) {
                continue;
            }
            List<Player> allPlayers = world.getPlayers();
            if (allPlayers.isEmpty()) {
                continue;
            }
            List<Player> players = new ArrayList<>(allPlayers.size());
            for (Player p : allPlayers) {
                if (!playerPrefs.isOptedOut(p.getUniqueId())) {
                    players.add(p);
                }
            }
            if (players.isEmpty()) {
                continue;
            }

            Player anchor = players.get(rnd.nextInt(players.size()));
            double angle = rnd.nextDouble() * Math.PI * 2.0;
            double dist = 24.0 + rnd.nextDouble() * 24.0;
            int x = (int) Math.floor(anchor.getLocation().getX() + Math.cos(angle) * dist);
            int z = (int) Math.floor(anchor.getLocation().getZ() + Math.sin(angle) * dist);

            if (!world.isChunkLoaded(x >> 4, z >> 4)) {
                continue;
            }
            int y = world.getHighestBlockYAt(x, z, HeightMap.MOTION_BLOCKING);
            if (y < world.getMinHeight() || y >= world.getMaxHeight() - 3) {
                continue;
            }

            String biomeKey = ConfigManager.normalizeKey(world.getBiome(x, y, z).getKey().asString());
            if (!settings.biomeMappings().containsKey(biomeKey)) {
                continue;
            }

            Block ground = world.getBlockAt(x, y, z);
            Block spawnBlock = world.getBlockAt(x, y + 1, z);
            Block headBlock = world.getBlockAt(x, y + 2, z);
            if ((spawnBlock.getType() != Material.AIR && spawnBlock.getType() != Material.SNOW)
                    || headBlock.getType() != Material.AIR) {
                continue;
            }
            // Never spawn wild bears/foxes inside well-lit player bases/yards
            if (spawnBlock.getLightFromBlocks() >= 8) {
                continue;
            }

            Location spawnLoc = new Location(world, x + 0.5, y + 1.0, z + 0.5, rnd.nextFloat() * 360f, 0f);
            if (!regionGuard.isWildlifeAllowed(spawnLoc)) {
                continue;
            }

            // Try adult-only polar bear on ice or near snowy shoreline (adult-only -> never cub-aggro!)
            if (settings.wildlifeRarePolarBears() && rnd.nextInt(100) < 30 && isPolarBearSpot(ground)) {
                if (countNearby(spawnLoc, EntityType.POLAR_BEAR) < MAX_NEARBY_POLAR_BEARS) {
                    PolarBear bear = (PolarBear) world.spawnEntity(spawnLoc, EntityType.POLAR_BEAR);
                    bear.setAdult();
                    bear.setRemoveWhenFarAway(true);
                    continue;
                }
            }

            // Try snow fox on grass/snow/dirt (skip if player chickens/rabbits are within 20 blocks!)
            if (settings.wildlifeRareSnowFoxes() && rnd.nextInt(100) < 45 && isFoxSpot(ground)) {
                if (!hasNearbyPreyLivestock(spawnLoc) && countNearby(spawnLoc, EntityType.FOX) < MAX_NEARBY_FOXES) {
                    Fox fox = (Fox) world.spawnEntity(spawnLoc, EntityType.FOX);
                    fox.setFoxType(Fox.Type.SNOW);
                    fox.setRemoveWhenFarAway(true);
                }
            }
        }
    }

    private static boolean hasNearbyPreyLivestock(Location loc) {
        for (Entity e : loc.getWorld().getNearbyEntities(loc, 20.0, 10.0, 20.0)) {
            EntityType t = e.getType();
            if (t == EntityType.CHICKEN || t == EntityType.RABBIT) {
                return true;
            }
        }
        return false;
    }

    private static int countNearby(Location loc, EntityType type) {
        int count = 0;
        for (Entity e : loc.getWorld().getNearbyEntities(loc, CAP_RADIUS, 48.0, CAP_RADIUS)) {
            if (e.getType() == type) {
                count++;
            }
        }
        return count;
    }

    private static boolean isPolarBearSpot(Block ground) {
        Material m = ground.getType();
        if (m == Material.ICE || m == Material.PACKED_ICE || m == Material.SNOW_BLOCK) {
            return true;
        }
        if (m == Material.GRASS_BLOCK || m == Material.SAND || m == Material.GRAVEL) {
            World world = ground.getWorld();
            int gx = ground.getX();
            int gy = ground.getY();
            int gz = ground.getZ();
            int cx = gx >> 4;
            int cz = gz >> 4;
            for (BlockFace face : new BlockFace[] { BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST }) {
                int nx = gx + face.getModX();
                int nz = gz + face.getModZ();
                if ((nx >> 4 != cx || nz >> 4 != cz) && !world.isChunkLoaded(nx >> 4, nz >> 4)) {
                    continue;
                }
                Material neighbor = world.getBlockAt(nx, gy, nz).getType();
                if (neighbor == Material.WATER || neighbor == Material.ICE) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean isFoxSpot(Block ground) {
        Material m = ground.getType();
        return m == Material.GRASS_BLOCK || m == Material.PODZOL || m == Material.COARSE_DIRT
                || m == Material.DIRT || m == Material.SNOW_BLOCK;
    }
}
