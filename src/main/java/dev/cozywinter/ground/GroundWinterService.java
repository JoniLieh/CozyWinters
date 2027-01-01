package dev.cozywinter.ground;

import dev.cozywinter.config.ConfigManager;
import dev.cozywinter.config.GroundMode;
import dev.cozywinter.config.PlayerPreferenceService;
import dev.cozywinter.hook.RegionGuard;
import dev.cozywinter.season.SeasonService;
import org.bukkit.Bukkit;
import org.bukkit.HeightMap;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Levelled;
import org.bukkit.block.data.Snowable;
import org.bukkit.block.data.type.Icicle;
import org.bukkit.block.data.type.Snow;
import org.bukkit.block.data.type.Speleothem;
import org.bukkit.entity.Boat;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.BoundingBox;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Throttled surface snow accumulation, water freezing, roof icicles, and systematic spring auto-melting
 * for whitelisted temperate biomes (ground-effects.mode: SERVER_BLOCKS).
 */
public final class GroundWinterService {

    private static final int MAX_TRACKED_MELT_CHUNKS_PER_WORLD = 16_384;
    private static final int MAX_ROOF_ICICLE_LENGTH = 3;

    private static final BlockFace[] HORIZONTAL_FACES = {
            BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST
    };

    private static final Set<Material> NATURAL_SNOW_SURFACES = EnumSet.of(
            Material.GRASS_BLOCK,
            Material.DIRT,
            Material.COARSE_DIRT,
            Material.ROOTED_DIRT,
            Material.PODZOL,
            Material.MYCELIUM,
            Material.MOSS_BLOCK,
            Material.PALE_MOSS_BLOCK,
            Material.MUD,
            Material.CLAY,
            Material.GRAVEL,
            Material.SAND,
            Material.RED_SAND,
            Material.STONE,
            Material.DEEPSLATE,
            Material.ANDESITE,
            Material.DIORITE,
            Material.GRANITE,
            Material.TUFF,
            Material.CALCITE,
            Material.SANDSTONE,
            Material.TERRACOTTA
    );

    private record MeltChunk(UUID worldId, int chunkX, int chunkZ) {}

    private final JavaPlugin plugin;
    private final ConfigManager configManager;
    private final SeasonService seasonService;
    private final PlayerPreferenceService playerPrefs;
    private final RegionGuard regionGuard;

    private BukkitTask winterTask;
    private BukkitTask meltScanTask;
    private BukkitTask meltSweepTask;

    private final Queue<MeltChunk> meltQueue = new ArrayDeque<>();
    private final Map<UUID, Set<Long>> queuedOrMeltedChunks = new HashMap<>();
    private MeltChunk activeMeltChunk;
    private int activeColumnIndex;

    public GroundWinterService(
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
        if (settings.groundMode() != GroundMode.SERVER_BLOCKS) {
            return;
        }
        if (settings.snowAccumEnabled() || settings.iceFreezeEnabled() || settings.iciclesEnabled()) {
            long interval = settings.groundIntervalTicks();
            this.winterTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickWinterAccumulation, interval, interval);
        }
        if (settings.autoMeltEnabled()) {
            this.meltScanTask = Bukkit.getScheduler().runTaskTimer(plugin, this::enqueueChunksForMelt, 20L, 40L);
            if (!seasonService.isWinterActive()) {
                enqueueChunksForMelt();
            }
        }
    }

    public void onWinterStateChanged() {
        clearMeltState();
        ConfigManager.Settings settings = configManager.get();
        if (settings.groundMode() == GroundMode.SERVER_BLOCKS
                && settings.autoMeltEnabled()
                && !seasonService.isWinterActive()) {
            enqueueChunksForMelt();
        }
    }

    public void stop() {
        if (winterTask != null) {
            winterTask.cancel();
            winterTask = null;
        }
        if (meltScanTask != null) {
            meltScanTask.cancel();
            meltScanTask = null;
        }
        clearMeltState();
    }

    private void clearMeltState() {
        if (meltSweepTask != null) {
            meltSweepTask.cancel();
            meltSweepTask = null;
        }
        meltQueue.clear();
        queuedOrMeltedChunks.clear();
        activeMeltChunk = null;
        activeColumnIndex = 0;
    }

    private void tickWinterAccumulation() {
        if (!seasonService.isWinterActive()) {
            return;
        }
        ConfigManager.Settings settings = configManager.get();
        if (settings.groundMode() != GroundMode.SERVER_BLOCKS) {
            return;
        }

        int attempts = settings.groundAttemptsPerCycle();
        int radiusChunks = settings.groundRadiusChunks();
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

            boolean allowSnowNow = settings.snowAccumEnabled()
                    && (!settings.snowOnlyDuringSnowfall() || world.hasStorm());
            boolean allowIceNow = settings.iceFreezeEnabled();
            boolean allowIciclesNow = settings.iciclesEnabled();
            if (!allowSnowNow && !allowIceNow && !allowIciclesNow) {
                continue;
            }

            int playerCount = players.size();
            for (int i = 0; i < attempts; i++) {
                Player anchor = players.get(rnd.nextInt(playerCount));
                int baseChunkX = anchor.getLocation().getBlockX() >> 4;
                int baseChunkZ = anchor.getLocation().getBlockZ() >> 4;

                int cx = baseChunkX + rnd.nextInt(-radiusChunks, radiusChunks + 1);
                int cz = baseChunkZ + rnd.nextInt(-radiusChunks, radiusChunks + 1);
                if (!world.isChunkLoaded(cx, cz)) {
                    continue;
                }

                int x = (cx << 4) + rnd.nextInt(16);
                int z = (cz << 4) + rnd.nextInt(16);
                tryApplyWinter(world, x, z, settings, allowSnowNow, allowIceNow, allowIciclesNow);
            }
        }
    }

    private void enqueueChunksForMelt() {
        if (seasonService.isWinterActive()) {
            if (!meltQueue.isEmpty() || activeMeltChunk != null || !queuedOrMeltedChunks.isEmpty()) {
                clearMeltState();
            }
            return;
        }
        ConfigManager.Settings settings = configManager.get();
        if (settings.groundMode() != GroundMode.SERVER_BLOCKS || !settings.autoMeltEnabled()) {
            return;
        }

        int radius = settings.groundRadiusChunks();
        for (String worldName : settings.enabledWorlds()) {
            World world = Bukkit.getWorld(worldName);
            if (world == null) {
                continue;
            }
            List<Player> players = world.getPlayers();
            if (players.isEmpty()) {
                continue;
            }

            UUID worldId = world.getUID();
            Set<Long> seen = queuedOrMeltedChunks.computeIfAbsent(worldId, k -> new HashSet<>());
            // Cap memory over months-long summer uptime
            if (seen.size() > MAX_TRACKED_MELT_CHUNKS_PER_WORLD && meltQueue.isEmpty() && activeMeltChunk == null) {
                seen.clear();
            }

            for (Player player : players) {
                int baseX = player.getLocation().getBlockX() >> 4;
                int baseZ = player.getLocation().getBlockZ() >> 4;
                for (int dx = -radius; dx <= radius; dx++) {
                    for (int dz = -radius; dz <= radius; dz++) {
                        int cx = baseX + dx;
                        int cz = baseZ + dz;
                        if (!world.isChunkLoaded(cx, cz)) {
                            continue;
                        }
                        long key = chunkKey(cx, cz);
                        if (seen.add(key)) {
                            meltQueue.add(new MeltChunk(worldId, cx, cz));
                        }
                    }
                }
            }
        }

        if ((activeMeltChunk != null || !meltQueue.isEmpty()) && meltSweepTask == null) {
            this.meltSweepTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickMeltSweep, 1L, 1L);
        }
    }

    private void tickMeltSweep() {
        if (seasonService.isWinterActive()) {
            clearMeltState();
            return;
        }
        ConfigManager.Settings settings = configManager.get();
        if (settings.groundMode() != GroundMode.SERVER_BLOCKS || !settings.autoMeltEnabled()) {
            clearMeltState();
            return;
        }

        int budget = settings.autoMeltColumnsPerTick();
        int processed = 0;

        while (processed < budget) {
            if (activeMeltChunk == null) {
                activeMeltChunk = meltQueue.poll();
                activeColumnIndex = 0;
                if (activeMeltChunk == null) {
                    if (meltSweepTask != null) {
                        meltSweepTask.cancel();
                        meltSweepTask = null;
                    }
                    return;
                }
            }

            World world = Bukkit.getWorld(activeMeltChunk.worldId());
            if (world == null || !world.isChunkLoaded(activeMeltChunk.chunkX(), activeMeltChunk.chunkZ())) {
                activeMeltChunk = null;
                continue;
            }

            int baseX = activeMeltChunk.chunkX() << 4;
            int baseZ = activeMeltChunk.chunkZ() << 4;

            while (processed < budget && activeColumnIndex < 256) {
                int localX = activeColumnIndex & 15;
                int localZ = activeColumnIndex >> 4;
                meltColumnCompletely(world, baseX + localX, baseZ + localZ, settings);
                activeColumnIndex++;
                processed++;
            }

            if (activeColumnIndex >= 256) {
                activeMeltChunk = null;
            }
        }
    }

    private void tryApplyWinter(
            World world,
            int x,
            int z,
            ConfigManager.Settings settings,
            boolean allowSnow,
            boolean allowIce,
            boolean allowIcicles
    ) {
        int y = world.getHighestBlockYAt(x, z, HeightMap.MOTION_BLOCKING);
        if (y <= world.getMinHeight() + 2 || y >= world.getMaxHeight() - 1) {
            return;
        }

        String biomeKey = ConfigManager.normalizeKey(world.getBiome(x, y, z).getKey().asString());
        if (!settings.biomeMappings().containsKey(biomeKey)) {
            return;
        }

        Block surface = world.getBlockAt(x, y, z);
        Block above = world.getBlockAt(x, y + 1, z);
        Material surfaceType = surface.getType();

        if (allowIce && surfaceType == Material.WATER) {
            if (tryFreezeWater(surface, above, settings) && world.hasStorm()) {
                // During active snowfall, water freezes faster: try spreading to 1 adjacent water block
                BlockFace spreadFace = HORIZONTAL_FACES[ThreadLocalRandom.current().nextInt(HORIZONTAL_FACES.length)];
                int nx = x + spreadFace.getModX();
                int nz = z + spreadFace.getModZ();
                if (((nx >> 4) == (x >> 4) && (nz >> 4) == (z >> 4)) || world.isChunkLoaded(nx >> 4, nz >> 4)) {
                    Block neighbor = world.getBlockAt(nx, y, nz);
                    if (neighbor.getType() == Material.WATER) {
                        String nBiome = ConfigManager.normalizeKey(world.getBiome(nx, y, nz).getKey().asString());
                        if (settings.biomeMappings().containsKey(nBiome)) {
                            tryFreezeWater(neighbor, world.getBlockAt(nx, y + 1, nz), settings);
                        }
                    }
                }
            }
            return;
        }

        // Handle roof overhang icicles (even if 2+ layers of snow already sit on top of the roof)
        Block roofCandidate = (surfaceType == Material.SNOW) ? world.getBlockAt(x, y - 1, z) : surface;
        if (allowIcicles && isRoofOverhangBlock(roofCandidate.getType())) {
            tryPlaceRoofIcicle(world, x, roofCandidate.getY(), z, above, settings);
        }

        if (allowSnow) {
            tryPlaceSnow(surface, above, settings);
        }
    }

    private void tryPlaceRoofIcicle(World world, int x, int roofY, int z, Block skyAbove, ConfigManager.Settings settings) {
        if (ThreadLocalRandom.current().nextInt(5) != 0) {
            return;
        }
        if (skyAbove.getLightFromSky() < 15) {
            return;
        }
        Block below = world.getBlockAt(x, roofY - 1, z);
        if (!regionGuard.isSnowAllowed(below.getLocation())) {
            return;
        }

        // If an icicle already hangs here, occasionally grow it downward (up to MAX_ROOF_ICICLE_LENGTH)
        if (below.getType() == Material.ICICLE) {
            int len = 1;
            int tipY = roofY - 1;
            while (len < MAX_ROOF_ICICLE_LENGTH && tipY - 1 > world.getMinHeight()
                    && world.getBlockAt(x, tipY - 1, z).getType() == Material.ICICLE) {
                tipY--;
                len++;
            }
            if (len >= MAX_ROOF_ICICLE_LENGTH || tipY - 2 <= world.getMinHeight()) {
                return;
            }
            // Slower growth for longer icicles (looks natural: mix of 1, 2, and rare 3-block icicles)
            if (ThreadLocalRandom.current().nextInt(len + 2) != 0) {
                return;
            }
            Block nextTip = world.getBlockAt(x, tipY - 1, z);
            if (nextTip.getType() != Material.AIR || nextTip.getLightFromBlocks() >= settings.icicleMaxBlockLight()) {
                return;
            }
            // Keep at least 2 air blocks below the new tip so it never hits floors/doors/heads
            if (world.getBlockAt(x, tipY - 2, z).getType() != Material.AIR) {
                return;
            }
            if (Bukkit.createBlockData(Material.ICICLE) instanceof Icicle icicle) {
                icicle.setVerticalDirection(BlockFace.DOWN);
                icicle.setThickness(Speleothem.Thickness.TIP);
                if (nextTip.canPlace(icicle)) {
                    // applyPhysics = true so Vanilla seamlessly updates upper segment thickness (FRUSTUM/MIDDLE)
                    nextTip.setBlockData(icicle, true);
                }
            }
            return;
        }

        if (below.getType() != Material.AIR || below.getLightFromBlocks() >= settings.icicleMaxBlockLight()) {
            return;
        }
        // Exterior-only check (safe against unloaded neighbor chunks)
        if (below.getLightFromSky() < 13 || !hasOpenSkyHorizontalNeighbor(below)) {
            return;
        }
        if (world.getBlockAt(x, roofY - 2, z).getType() != Material.AIR) {
            return;
        }
        // Natural spacing: never start a new icicle if another icicle already hangs within 2 blocks
        if (hasNearbyIcicle(below, 2)) {
            return;
        }
        if (Bukkit.createBlockData(Material.ICICLE) instanceof Icicle icicle) {
            icicle.setVerticalDirection(BlockFace.DOWN);
            icicle.setThickness(Speleothem.Thickness.TIP);
            if (below.canPlace(icicle)) {
                below.setBlockData(icicle, false);
            }
        }
    }

    private static boolean hasNearbyIcicle(Block center, int radius) {
        World world = center.getWorld();
        int bx = center.getX();
        int by = center.getY();
        int bz = center.getZ();
        int cx = bx >> 4;
        int cz = bz >> 4;
        for (int dx = -radius; dx <= radius; dx++) {
            int nx = bx + dx;
            int ncx = nx >> 4;
            for (int dz = -radius; dz <= radius; dz++) {
                int nz = bz + dz;
                int ncz = nz >> 4;
                if ((ncx != cx || ncz != cz) && !world.isChunkLoaded(ncx, ncz)) {
                    continue;
                }
                for (int dy = -1; dy <= 1; dy++) {
                    if (world.getBlockAt(nx, by + dy, nz).getType() == Material.ICICLE) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static boolean hasOpenSkyHorizontalNeighbor(Block block) {
        World world = block.getWorld();
        int bx = block.getX();
        int by = block.getY();
        int bz = block.getZ();
        int cx = bx >> 4;
        int cz = bz >> 4;
        for (BlockFace face : HORIZONTAL_FACES) {
            int nx = bx + face.getModX();
            int nz = bz + face.getModZ();
            if ((nx >> 4 != cx || nz >> 4 != cz) && !world.isChunkLoaded(nx >> 4, nz >> 4)) {
                continue;
            }
            if (world.getBlockAt(nx, by, nz).getLightFromSky() == 15) {
                return true;
            }
        }
        return false;
    }

    /**
     * Excludes Tag.LOGS so wild forest trees never grow roof icicles on branches.
     */
    private static boolean isRoofOverhangBlock(Material mat) {
        return Tag.STAIRS.isTagged(mat) || Tag.SLABS.isTagged(mat) || Tag.PLANKS.isTagged(mat);
    }

    private boolean tryFreezeWater(Block water, Block above, ConfigManager.Settings settings) {
        if (above.getType() != Material.AIR) {
            return false;
        }
        if (above.getLightFromSky() < 15 || water.getLightFromBlocks() >= settings.iceMaxBlockLight()) {
            return false;
        }
        if (!(water.getBlockData() instanceof Levelled levelled) || levelled.getLevel() != 0) {
            return false;
        }
        // Protect waterfall top source blocks (water feeding a drop or flowing neighbor)
        if (isWaterfallSource(water)) {
            return false;
        }
        if (settings.iceRequireAdjacent() && !hasAdjacentSolidOrIce(water)) {
            return false;
        }
        // Protect sugar cane along riverbanks/beaches (Vanilla sugar cane breaks if its water freezes)
        if (isAdjacentToSugarCane(water)) {
            return false;
        }
        int farmRadius = settings.iceProtectFarmlandRadius();
        if (farmRadius > 0 && isNearFarmland(water, farmRadius)) {
            return false;
        }
        // Never freeze water containing any living entity (players, fish, mobs) or boat -> prevents suffocation!
        if (hasEntityInWater(water)) {
            return false;
        }
        if (!regionGuard.isIceAllowed(water.getLocation())) {
            return false;
        }
        water.setType(Material.ICE, false);
        return true;
    }

    private static boolean isWaterfallSource(Block water) {
        World world = water.getWorld();
        int bx = water.getX();
        int by = water.getY();
        int bz = water.getZ();
        if (by > world.getMinHeight()) {
            Block under = world.getBlockAt(bx, by - 1, bz);
            Material underType = under.getType();
            if (underType == Material.AIR || underType == Material.CAVE_AIR || underType == Material.BUBBLE_COLUMN) {
                return true;
            }
            if (underType == Material.WATER && under.getBlockData() instanceof Levelled ul && ul.getLevel() != 0) {
                return true;
            }
        }
        int cx = bx >> 4;
        int cz = bz >> 4;
        for (BlockFace face : HORIZONTAL_FACES) {
            int nx = bx + face.getModX();
            int nz = bz + face.getModZ();
            if ((nx >> 4 != cx || nz >> 4 != cz) && !world.isChunkLoaded(nx >> 4, nz >> 4)) {
                continue;
            }
            Block neighbor = world.getBlockAt(nx, by, nz);
            if (neighbor.getType() == Material.WATER
                    && neighbor.getBlockData() instanceof Levelled nl && nl.getLevel() != 0) {
                return true;
            }
        }
        return false;
    }

    private static boolean isAdjacentToSugarCane(Block water) {
        World world = water.getWorld();
        int bx = water.getX();
        int by = water.getY();
        int bz = water.getZ();
        int cx = bx >> 4;
        int cz = bz >> 4;
        for (BlockFace face : HORIZONTAL_FACES) {
            int nx = bx + face.getModX();
            int nz = bz + face.getModZ();
            if ((nx >> 4 != cx || nz >> 4 != cz) && !world.isChunkLoaded(nx >> 4, nz >> 4)) {
                continue;
            }
            if (world.getBlockAt(nx, by + 1, nz).getType() == Material.SUGAR_CANE
                    || world.getBlockAt(nx, by, nz).getType() == Material.SUGAR_CANE) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasEntityInWater(Block water) {
        BoundingBox box = BoundingBox.of(water).expand(0.35, 0.5, 0.35);
        for (Entity entity : water.getWorld().getNearbyEntities(box)) {
            if (entity instanceof LivingEntity || entity instanceof Boat) {
                return true;
            }
        }
        return false;
    }

    private void tryPlaceSnow(Block surface, Block above, ConfigManager.Settings settings) {
        if (above.getLightFromSky() < 15 || above.getLightFromBlocks() >= settings.snowMaxBlockLight()) {
            return;
        }
        if (!regionGuard.isSnowAllowed(above.getLocation())) {
            return;
        }

        if (above.getType() == Material.SNOW) {
            if (settings.snowMaxLayers() > 1 && above.getBlockData() instanceof Snow snow) {
                if (snow.getLayers() < settings.snowMaxLayers()) {
                    snow.setLayers(snow.getLayers() + 1);
                    above.setBlockData(snow, false);
                }
            }
            return;
        }
        if (surface.getType() == Material.SNOW) {
            if (surface.getBlockData() instanceof Snow snow && snow.getLayers() < settings.snowMaxLayers()) {
                snow.setLayers(snow.getLayers() + 1);
                surface.setBlockData(snow, false);
            }
            return;
        }

        if (above.getType() != Material.AIR) {
            return;
        }
        if (!isValidSnowSupport(surface.getType(), settings.snowNaturalBlocksOnly())) {
            return;
        }
        above.setType(Material.SNOW, false);
        setSnowyGrassState(surface, true);
    }

    private void meltColumnCompletely(World world, int x, int z, ConfigManager.Settings settings) {
        int y = world.getHighestBlockYAt(x, z, HeightMap.MOTION_BLOCKING);
        if (y <= world.getMinHeight() + 1 || y >= world.getMaxHeight() - 1) {
            return;
        }

        Block above = world.getBlockAt(x, y + 1, z);
        Block surface = world.getBlockAt(x, y, z);
        Material aboveType = above.getType();
        Material surfaceType = surface.getType();

        // If surface itself is multi-layer SNOW (layers >= 2), the roof/ground support is y-1 and any hanging icicle is y-2
        Block support = (surfaceType == Material.SNOW) ? world.getBlockAt(x, y - 1, z) : surface;
        Block belowSupport = world.getBlockAt(x, support.getY() - 1, z);
        Material belowSupportType = belowSupport.getType();

        if (aboveType != Material.SNOW && surfaceType != Material.SNOW
                && surfaceType != Material.ICE && belowSupportType != Material.ICICLE) {
            return;
        }

        String biomeKey = ConfigManager.normalizeKey(world.getBiome(x, y, z).getKey().asString());
        if (!settings.biomeMappings().containsKey(biomeKey)) {
            return;
        }

        if (aboveType == Material.SNOW) {
            above.setType(Material.AIR, false);
            setSnowyGrassState(surface, false);
        }
        if (surfaceType == Material.SNOW) {
            surface.setType(Material.AIR, false);
            setSnowyGrassState(support, false);
        } else if (surfaceType == Material.ICE) {
            // Only restore WATER if contained like a natural pond/river (prevents flooding if a player placed decorative ICE in air)
            if (isSafeWaterBasin(surface)) {
                surface.setType(Material.WATER, false);
            }
        }
        if (belowSupportType == Material.ICICLE) {
            // Melt entire hanging icicle chain cleanly from top to bottom
            int iy = belowSupport.getY();
            for (int step = 0; step < MAX_ROOF_ICICLE_LENGTH + 2 && iy >= world.getMinHeight(); step++, iy--) {
                Block icicleBlock = world.getBlockAt(x, iy, z);
                if (icicleBlock.getType() != Material.ICICLE) {
                    break;
                }
                icicleBlock.setType(Material.AIR, false);
            }
        }
    }

    private static void setSnowyGrassState(Block ground, boolean snowy) {
        BlockData data = ground.getBlockData();
        if (data instanceof Snowable snowable && snowable.isSnowy() != snowy) {
            snowable.setSnowy(snowy);
            ground.setBlockData(snowable, false);
        }
    }

    private static boolean isSafeWaterBasin(Block iceBlock) {
        World world = iceBlock.getWorld();
        int bx = iceBlock.getX();
        int by = iceBlock.getY();
        int bz = iceBlock.getZ();
        Material under = world.getBlockAt(bx, by - 1, bz).getType();
        if (under == Material.AIR || under == Material.CAVE_AIR) {
            return false;
        }
        int cx = bx >> 4;
        int cz = bz >> 4;
        for (BlockFace face : HORIZONTAL_FACES) {
            int nx = bx + face.getModX();
            int nz = bz + face.getModZ();
            if ((nx >> 4 != cx || nz >> 4 != cz) && !world.isChunkLoaded(nx >> 4, nz >> 4)) {
                continue;
            }
            Material neighbor = world.getBlockAt(nx, by, nz).getType();
            if (neighbor == Material.AIR) {
                return false;
            }
        }
        return true;
    }

    private static long chunkKey(int cx, int cz) {
        return (((long) cx) << 32) ^ (cz & 0xFFFFFFFFL);
    }

    private static boolean isValidSnowSupport(Material mat, boolean naturalOnly) {
        if (mat == Material.ICE || mat == Material.PACKED_ICE || mat == Material.BLUE_ICE
                || mat == Material.BRITTLE_ICE || mat == Material.BARRIER
                || mat == Material.HONEY_BLOCK || mat == Material.SOUL_SAND) {
            return false;
        }
        if (naturalOnly) {
            return NATURAL_SNOW_SURFACES.contains(mat)
                    || Tag.LEAVES.isTagged(mat)
                    || Tag.LOGS.isTagged(mat);
        }
        return mat.isOccluding() || Tag.LEAVES.isTagged(mat);
    }

    private static boolean hasAdjacentSolidOrIce(Block water) {
        World world = water.getWorld();
        int bx = water.getX();
        int by = water.getY();
        int bz = water.getZ();
        int cx = bx >> 4;
        int cz = bz >> 4;
        for (BlockFace face : HORIZONTAL_FACES) {
            int nx = bx + face.getModX();
            int nz = bz + face.getModZ();
            if ((nx >> 4 != cx || nz >> 4 != cz) && !world.isChunkLoaded(nx >> 4, nz >> 4)) {
                continue;
            }
            Material neighbor = world.getBlockAt(nx, by, nz).getType();
            if (neighbor == Material.ICE || neighbor.isOccluding()) {
                return true;
            }
        }
        return false;
    }

    private static boolean isNearFarmland(Block water, int radius) {
        World world = water.getWorld();
        int bx = water.getX();
        int by = water.getY();
        int bz = water.getZ();
        int cx = bx >> 4;
        int cz = bz >> 4;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                int nx = bx + dx;
                int nz = bz + dz;
                if ((nx >> 4 != cx || nz >> 4 != cz) && !world.isChunkLoaded(nx >> 4, nz >> 4)) {
                    continue;
                }
                if (world.getBlockAt(nx, by, nz).getType() == Material.FARMLAND
                        || world.getBlockAt(nx, by + 1, nz).getType() == Material.FARMLAND) {
                    return true;
                }
            }
        }
        return false;
    }
}
