package dev.cozywinter.extras;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.color.Color;
import com.github.retrooper.packetevents.protocol.particle.Particle;
import com.github.retrooper.packetevents.protocol.particle.data.ParticleDustData;
import com.github.retrooper.packetevents.protocol.particle.type.ParticleTypes;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.util.Vector3f;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerParticle;
import dev.cozywinter.config.ConfigManager;
import dev.cozywinter.config.PlayerPreferenceService;
import dev.cozywinter.hook.RegionGuard;
import dev.cozywinter.season.SeasonService;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.type.Campfire;
import org.bukkit.block.data.type.Candle;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Lightweight cozy winter atmosphere extras (async math + per-player PacketEvents packets):
 * 1. Aurora Borealis (clear winter nights, open sky)
 * 2. Shooting Stars (clear winter nights, open sky, 0 entities)
 * 3. Ambient Snowflakes (optional)
 * 4. Cold Breath (subtle single puff outdoors)
 * 5. Unified Indoor Coziness (single 4-block scan per 1.5s):
 *    - Campfire/Fireplace warmth aura (embers + gentle Regeneration I + cozy actionbar)
 *    - Lit Candles golden sparkle
 *    - Lit Spruce Leaves fairy lights
 *    - Lantern warm/soul halo
 * 6. Subtle Ambient Winter Chimes
 * 7. Christmas Join Greeting
 */
public final class CozyExtrasService implements Listener {

    private static final MiniMessage MM = MiniMessage.miniMessage();
    private static final PotionEffect FIREPLACE_REGEN = new PotionEffect(
            PotionEffectType.REGENERATION, 90, 0, true, false, false);

    private static final Particle<ParticleDustData>[] AURORA_PARTICLES = createAuroraPalette();
    private static final Particle<ParticleDustData>[] FAIRY_LIGHT_PARTICLES = createFairyLightPalette();
    private static final Particle<ParticleDustData> CANDLE_SPARKLE =
            new Particle<>(ParticleTypes.DUST, new ParticleDustData(0.95f, new Color(255, 220, 95)));
    private static final Particle<ParticleDustData> ICE_CRYSTAL_SPARKLE =
            new Particle<>(ParticleTypes.DUST, new ParticleDustData(1.10f, new Color(130, 225, 255)));
    private static final Particle<ParticleDustData> LANTERN_WARM_HALO =
            new Particle<>(ParticleTypes.DUST, new ParticleDustData(1.25f, new Color(255, 195, 80)));
    private static final Particle<ParticleDustData> LANTERN_SOUL_HALO =
            new Particle<>(ParticleTypes.DUST, new ParticleDustData(1.25f, new Color(75, 225, 245)));

    private static final Particle<?> SNOWFLAKE_PARTICLE = new Particle<>(ParticleTypes.SNOWFLAKE);
    private static final Particle<?> BREATH_PARTICLE = new Particle<>(ParticleTypes.WHITE_SMOKE);
    private static final Particle<?> EMBER_PARTICLE = new Particle<>(ParticleTypes.SMALL_FLAME);
    private static final Particle<?> STAR_PARTICLE = new Particle<>(ParticleTypes.END_ROD);

    private static final Vector3f ZERO_OFFSET = new Vector3f(0f, 0f, 0f);
    private static final Vector3f SNOW_OFFSET = new Vector3f(0.15f, 0.1f, 0.15f);
    private static final Vector3f EMBER_OFFSET = new Vector3f(0.28f, 0.25f, 0.28f);
    private static final Vector3f HALO_OFFSET = new Vector3f(0.32f, 0.26f, 0.32f);
    private static final Vector3f CANDLE_OFFSET = new Vector3f(0.14f, 0.12f, 0.14f);

    private static final double BREATH_VIEW_DIST_SQ = 24.0 * 24.0;

    private record PlayerSnapshot(User user, double x, double y, double z, double dirX, double dirY, double dirZ) {}
    private record BreathSnapshot(List<User> viewers, double x, double y, double z, double dirX, double dirY, double dirZ) {}
    private record ParticleJob(User user, Particle<?> particle, double x, double y, double z, Vector3f offset, float speed, int count) {}

    private final JavaPlugin plugin;
    private final ConfigManager configManager;
    private final SeasonService seasonService;
    private final PlayerPreferenceService playerPrefs;
    private final RegionGuard regionGuard;

    private final Map<UUID, Long> lastFireplaceMessageMs = new HashMap<>();

    private BukkitTask auroraTask;
    private BukkitTask ambientSnowTask;
    private BukkitTask coldBreathTask;
    private BukkitTask indoorCozyTask;
    private BukkitTask shootingStarTask;
    private BukkitTask ambientSoundTask;
    private long auroraPhase = 0L;

    public CozyExtrasService(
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

        if (settings.auroraEnabled()) {
            long interval = settings.auroraIntervalTicks();
            this.auroraTask = Bukkit.getScheduler().runTaskTimer(plugin, this::scheduleAuroraTick, interval, interval);
        }
        if (settings.ambientSnowEnabled()) {
            long interval = settings.ambientSnowIntervalTicks();
            this.ambientSnowTask = Bukkit.getScheduler().runTaskTimer(plugin, this::scheduleAmbientSnowTick, interval, interval);
        }
        if (settings.coldBreathEnabled()) {
            this.coldBreathTask = Bukkit.getScheduler().runTaskTimer(plugin, this::scheduleColdBreathTick, 85L, 85L);
        }
        if (settings.campfireCozyEnabled() || settings.candlesEnabled()
                || settings.spruceLightsEnabled() || settings.lanternHaloEnabled()) {
            // Scan once every 5s (100 ticks) with 12-block visual radius, emitting 10 smooth async waves (every 0.5s)
            this.indoorCozyTask = Bukkit.getScheduler().runTaskTimer(plugin, this::scheduleIndoorCozyTick, 20L, 100L);
        }
        if (settings.shootingStarsEnabled()) {
            this.shootingStarTask = Bukkit.getScheduler().runTaskTimer(plugin, this::scheduleShootingStarTick, 200L, 300L);
        }
        if (settings.ambientSoundsEnabled()) {
            this.ambientSoundTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickAmbientSounds, 240L, 260L);
        }
    }

    public void stop() {
        cancel(auroraTask); auroraTask = null;
        cancel(ambientSnowTask); ambientSnowTask = null;
        cancel(coldBreathTask); coldBreathTask = null;
        cancel(indoorCozyTask); indoorCozyTask = null;
        cancel(shootingStarTask); shootingStarTask = null;
        cancel(ambientSoundTask); ambientSoundTask = null;
        lastFireplaceMessageMs.clear();
    }

    private static void cancel(BukkitTask task) {
        if (task != null) {
            task.cancel();
        }
    }

    private void scheduleAuroraTick() {
        if (!seasonService.isWinterActive()) {
            return;
        }
        ConfigManager.Settings settings = configManager.get();
        if (!settings.auroraEnabled()) {
            return;
        }

        List<PlayerSnapshot> eligible = collectOpenSkyPlayers(settings.enabledWorlds(), settings.auroraOnlyClearNight(), true);
        if (eligible.isEmpty()) {
            return;
        }

        final long phase = ++auroraPhase;
        final int count = settings.auroraParticlesPerPlayer();
        final double heightOffset = settings.auroraHeightOffset();
        final double radius = settings.auroraRadius();

        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            ThreadLocalRandom rnd = ThreadLocalRandom.current();
            double time = phase * 0.08;

            for (PlayerSnapshot snap : eligible) {
                for (int i = 0; i < count; i++) {
                    double t = (i / (double) count) * Math.PI * 2.0 + rnd.nextDouble(-0.25, 0.25);
                    double ribbonDist = radius * (0.45 + 0.55 * rnd.nextDouble());
                    double px = snap.x() + Math.cos(t * 0.5 + time * 0.15) * ribbonDist;
                    double pz = snap.z() + Math.sin(t * 0.5 + time * 0.15) * ribbonDist;
                    double wave = Math.sin(px * 0.06 + time) * 3.5 + Math.cos(pz * 0.05 - time * 0.7) * 2.5;
                    double py = snap.y() + heightOffset + wave + rnd.nextDouble(0.0, 5.0);

                    int colorIdx = Math.floorMod((int) ((px * 0.04 + time * 0.5) + rnd.nextInt(2)), AURORA_PARTICLES.length);
                    snap.user().sendPacket(new WrapperPlayServerParticle(
                            AURORA_PARTICLES[colorIdx], true, new Vector3d(px, py, pz), ZERO_OFFSET, 0f, 1));
                }
            }
        });
    }

    private void scheduleShootingStarTick() {
        if (!seasonService.isWinterActive()) {
            return;
        }
        ConfigManager.Settings settings = configManager.get();
        if (!settings.shootingStarsEnabled()) {
            return;
        }
        // ~35% chance every 15s -> roughly one shooting star every 45s on clear winter nights
        if (ThreadLocalRandom.current().nextInt(100) >= 35) {
            return;
        }

        List<PlayerSnapshot> eligible = collectOpenSkyPlayers(settings.enabledWorlds(), true, true);
        if (eligible.isEmpty()) {
            return;
        }

        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            ThreadLocalRandom rnd = ThreadLocalRandom.current();
            for (PlayerSnapshot snap : eligible) {
                double angle = rnd.nextDouble() * Math.PI * 2.0;
                double dist = rnd.nextDouble(28.0, 52.0);
                double startX = snap.x() + Math.cos(angle) * dist;
                double startY = snap.y() + rnd.nextDouble(42.0, 62.0);
                double startZ = snap.z() + Math.sin(angle) * dist;

                double moveAngle = angle + Math.PI * 0.5 + rnd.nextDouble(-0.4, 0.4);
                double stepX = Math.cos(moveAngle) * 1.9;
                double stepY = -0.55;
                double stepZ = Math.sin(moveAngle) * 1.9;

                for (int step = 0; step < 14; step++) {
                    final double px = startX + stepX * step;
                    final double py = startY + stepY * step;
                    final double pz = startZ + stepZ * step;
                    Bukkit.getScheduler().runTaskLaterAsynchronously(plugin, () ->
                            snap.user().sendPacket(new WrapperPlayServerParticle(
                                    STAR_PARTICLE, true, new Vector3d(px, py, pz), ZERO_OFFSET, 0.01f, 2)),
                            step);
                }
            }
        });
    }

    private void scheduleAmbientSnowTick() {
        if (!seasonService.isWinterActive()) {
            return;
        }
        ConfigManager.Settings settings = configManager.get();
        if (!settings.ambientSnowEnabled()) {
            return;
        }

        List<PlayerSnapshot> eligible = collectOpenSkyPlayers(settings.enabledWorlds(), false, false);
        if (eligible.isEmpty()) {
            return;
        }

        final int count = settings.ambientSnowParticlesPerPlayer();
        final double radius = settings.ambientSnowRadius();

        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            ThreadLocalRandom rnd = ThreadLocalRandom.current();
            for (PlayerSnapshot snap : eligible) {
                for (int i = 0; i < count; i++) {
                    double px = snap.x() + rnd.nextDouble(-radius, radius);
                    double py = snap.y() + rnd.nextDouble(2.0, 12.0);
                    double pz = snap.z() + rnd.nextDouble(-radius, radius);
                    snap.user().sendPacket(new WrapperPlayServerParticle(
                            SNOWFLAKE_PARTICLE, false, new Vector3d(px, py, pz), SNOW_OFFSET, 0.02f, 1));
                }
            }
        });
    }

    private void scheduleColdBreathTick() {
        if (!seasonService.isWinterActive()) {
            return;
        }
        ConfigManager.Settings settings = configManager.get();
        if (!settings.coldBreathEnabled()) {
            return;
        }

        Set<String> enabledWorlds = settings.enabledWorlds();
        List<BreathSnapshot> snapshots = null;

        for (Player emitter : Bukkit.getOnlinePlayers()) {
            if (emitter.getGameMode() == GameMode.SPECTATOR || emitter.isDead() || emitter.isInWater()
                    || playerPrefs.isOptedOut(emitter.getUniqueId())) {
                continue;
            }
            World world = emitter.getWorld();
            if (!enabledWorlds.contains(world.getName())) {
                continue;
            }
            Location loc = emitter.getLocation();
            int highestY = world.getHighestBlockYAt(loc.getBlockX(), loc.getBlockZ());
            if (loc.getBlockY() + 2 < highestY || !regionGuard.isExtrasAllowed(loc)) {
                continue;
            }

            User emitterUser = PacketEvents.getAPI().getPlayerManager().getUser(emitter);
            if (emitterUser == null) {
                continue;
            }

            List<User> viewers = new ArrayList<>(2);
            viewers.add(emitterUser);

            // Share breath puff with nearby players (never expose invisible or vanished players!)
            if (!emitter.isInvisible()) {
                for (Player viewer : world.getPlayers()) {
                    if (viewer == emitter || !viewer.canSee(emitter) || playerPrefs.isOptedOut(viewer.getUniqueId())) {
                        continue;
                    }
                    if (viewer.getLocation().distanceSquared(loc) > BREATH_VIEW_DIST_SQ) {
                        continue;
                    }
                    User viewerUser = PacketEvents.getAPI().getPlayerManager().getUser(viewer);
                    if (viewerUser != null) {
                        viewers.add(viewerUser);
                    }
                }
            }

            Vector dir = loc.getDirection();
            if (snapshots == null) {
                snapshots = new ArrayList<>(4);
            }
            snapshots.add(new BreathSnapshot(viewers, loc.getX(), loc.getY(), loc.getZ(), dir.getX(), dir.getY(), dir.getZ()));
        }

        if (snapshots == null || snapshots.isEmpty()) {
            return;
        }

        final List<BreathSnapshot> finalSnapshots = snapshots;
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            for (BreathSnapshot snap : finalSnapshots) {
                // Spawn slightly below eye level & forward so it never blocks the crosshair
                double px = snap.x() + snap.dirX() * 0.62;
                double py = snap.y() + 1.32 + snap.dirY() * 0.25;
                double pz = snap.z() + snap.dirZ() * 0.62;
                // count = 0 -> offset acts as exact directional velocity vector (drifts forward & gently down)
                Vector3f velocity = new Vector3f(
                        (float) snap.dirX(),
                        (float) (snap.dirY() * 0.35 - 0.08),
                        (float) snap.dirZ()
                );
                for (User viewer : snap.viewers()) {
                    viewer.sendPacket(new WrapperPlayServerParticle(
                            BREATH_PARTICLE, false, new Vector3d(px, py, pz), velocity, 0.055f, 0));
                }
            }
        });
    }

    /**
     * Unified, cached 12-block visual indoor scan (runs once every 5s per player):
     * - Fireplace warmth aura (Regen + Actionbar) applies within 5 blocks.
     * - Visual particles (campfires, candles, ice crystals, lanterns, lit spruce trees)
     *   are visible up to 12 blocks away via 10 smooth async waves (0 extra main-thread scans).
     */
    private void scheduleIndoorCozyTick() {
        if (!seasonService.isWinterActive()) {
            return;
        }
        ConfigManager.Settings settings = configManager.get();
        boolean doCampfire = settings.campfireCozyEnabled();
        boolean doCandles = settings.candlesEnabled();
        boolean doSpruce = settings.spruceLightsEnabled();
        boolean doLanterns = settings.lanternHaloEnabled();
        if (!doCampfire && !doCandles && !doSpruce && !doLanterns) {
            return;
        }

        List<ParticleJob> jobs = null;
        Set<String> enabledWorlds = settings.enabledWorlds();
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        long nowMs = System.currentTimeMillis();

        for (Player player : Bukkit.getOnlinePlayers()) {
            if (player.getGameMode() == GameMode.SPECTATOR || playerPrefs.isOptedOut(player.getUniqueId())) {
                continue;
            }
            World world = player.getWorld();
            if (!enabledWorlds.contains(world.getName())) {
                continue;
            }
            User user = PacketEvents.getAPI().getPlayerManager().getUser(player);
            if (user == null) {
                continue;
            }

            Location loc = player.getLocation();
            if (!regionGuard.isExtrasAllowed(loc)) {
                continue;
            }
            int bx = loc.getBlockX();
            int by = loc.getBlockY();
            int bz = loc.getBlockZ();
            int minY = Math.max(world.getMinHeight(), by - 3);
            int maxY = Math.min(world.getMaxHeight() - 1, by + 10);

            int campfires = 0;
            boolean nearCampfireForWarmth = false;
            int candles = 0;
            int spruceLights = 0;
            int lanterns = 0;

            int minCx = (bx - 12) >> 4;
            int maxCx = (bx + 12) >> 4;
            int minCz = (bz - 12) >> 4;
            int maxCz = (bz + 12) >> 4;

            // Chunk-grouped iteration avoids repeated chunk map lookups
            for (int cx = minCx; cx <= maxCx; cx++) {
                for (int cz = minCz; cz <= maxCz; cz++) {
                    if (!world.isChunkLoaded(cx, cz)) {
                        continue;
                    }
                    org.bukkit.Chunk chunk = world.getChunkAt(cx, cz);
                    int startX = Math.max(0, (bx - 12) - (cx << 4));
                    int endX = Math.min(15, (bx + 12) - (cx << 4));
                    int startZ = Math.max(0, (bz - 12) - (cz << 4));
                    int endZ = Math.min(15, (bz + 12) - (cz << 4));

                    for (int lx = startX; lx <= endX; lx++) {
                        int wx = (cx << 4) + lx;
                        int dx = wx - bx;
                        for (int lz = startZ; lz <= endZ; lz++) {
                            int wz = (cz << 4) + lz;
                            int dz = wz - bz;
                            if (dx * dx + dz * dz > 144) {
                                continue; // Circular 12-block radius (skips corners)
                            }
                            for (int y = minY; y <= maxY; y++) {
                                Block block = chunk.getBlock(lx, y, lz);
                                Material type = block.getType();
                                if (type == Material.AIR || type == Material.CAVE_AIR) {
                                    continue;
                                }

                                if (doCampfire && campfires < 4
                                        && (type == Material.CAMPFIRE || type == Material.SOUL_CAMPFIRE)
                                        && block.getBlockData() instanceof Campfire cf && cf.isLit()) {
                                    if (jobs == null) jobs = new ArrayList<>(24);
                                    jobs.add(new ParticleJob(user, EMBER_PARTICLE,
                                            wx + 0.5, y + 0.72, wz + 0.5, EMBER_OFFSET, 0.025f, 4));
                                    campfires++;
                                    if (dx * dx + dz * dz <= 25 && Math.abs(y - by) <= 3) {
                                        nearCampfireForWarmth = true;
                                    }
                                } else if (doCandles && candles < 10
                                        && Tag.CANDLES.isTagged(type)
                                        && block.getBlockData() instanceof Candle candle && candle.isLit()) {
                                    if (jobs == null) jobs = new ArrayList<>(24);
                                    jobs.add(new ParticleJob(user, CANDLE_SPARKLE,
                                            wx + 0.5, y + 0.62, wz + 0.5, CANDLE_OFFSET, 0f, 2));
                                    candles++;
                                } else if (doCandles && candles < 10 && type == Material.ICE_CRYSTAL) {
                                    if (jobs == null) jobs = new ArrayList<>(24);
                                    jobs.add(new ParticleJob(user, ICE_CRYSTAL_SPARKLE,
                                            wx + 0.5, y + 0.55, wz + 0.5, HALO_OFFSET, 0f, 3));
                                    candles++;
                                } else if (doLanterns && lanterns < 8
                                        && (type == Material.LANTERN || type == Material.SOUL_LANTERN)) {
                                    if (jobs == null) jobs = new ArrayList<>(24);
                                    Particle<?> halo = (type == Material.SOUL_LANTERN) ? LANTERN_SOUL_HALO : LANTERN_WARM_HALO;
                                    jobs.add(new ParticleJob(user, halo,
                                            wx + 0.5, y + 0.48, wz + 0.5, HALO_OFFSET, 0f, 4));
                                    lanterns++;
                                } else if (doSpruce && spruceLights < 36
                                        && type == Material.SPRUCE_LEAVES
                                        && block.getLightFromBlocks() >= 7) {
                                    // Rotate gently every 5s scan: each color sits at its own outer spot on the leaf
                                    int slot = (wx * 73428767) ^ (y * 912931) ^ (wz * 19349663);
                                    if ((slot & 1) == 0) {
                                        if (jobs == null) jobs = new ArrayList<>(32);
                                        int colorIdx = rnd.nextInt(FAIRY_LIGHT_PARTICLES.length);
                                        int posSeed = slot ^ (colorIdx * 0x9E3779B9);
                                        double ox = ((posSeed >> 2) & 1) == 0 ? -0.06 : 1.06;
                                        double oy = 0.22 + (((posSeed >> 3) & 3) * 0.19);
                                        double oz = 0.18 + (((posSeed >> 5) & 3) * 0.21);
                                        if (((posSeed >> 7) & 1) == 0) {
                                            double tmp = ox;
                                            ox = oz;
                                            oz = tmp;
                                        }
                                        jobs.add(new ParticleJob(user, FAIRY_LIGHT_PARTICLES[colorIdx],
                                                wx + ox, y + oy, wz + oz,
                                                ZERO_OFFSET, 0f, 1));
                                        spruceLights++;
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (nearCampfireForWarmth) {
                player.addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION, 130, 0, true, false, false));
                long prev = lastFireplaceMessageMs.getOrDefault(player.getUniqueId(), 0L);
                if (nowMs - prev > 12_000L) {
                    lastFireplaceMessageMs.put(player.getUniqueId(), nowMs);
                    String actionbar = settings.message("fireplace-actionbar", "");
                    if (!actionbar.isBlank()) {
                        player.sendActionBar(MM.deserialize(actionbar));
                    }
                }
            }
        }

        if (jobs == null || jobs.isEmpty()) {
            return;
        }

        // Send 3 calm async waves (every 34 ticks = ~1.7s across 5s) -> longer-lived steady glow, minimal respawning
        final List<ParticleJob> finalJobs = jobs;
        for (int wave = 0; wave < 3; wave++) {
            final int delay = wave * 34;
            Bukkit.getScheduler().runTaskLaterAsynchronously(plugin, () -> {
                for (ParticleJob job : finalJobs) {
                    job.user().sendPacket(new WrapperPlayServerParticle(
                            job.particle(), true, new Vector3d(job.x(), job.y(), job.z()), job.offset(), job.speed(), job.count()));
                }
            }, delay);
        }
    }

    private void tickAmbientSounds() {
        if (!seasonService.isWinterActive()) {
            return;
        }
        ConfigManager.Settings settings = configManager.get();
        if (!settings.ambientSoundsEnabled()) {
            return;
        }

        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        Set<String> enabledWorlds = settings.enabledWorlds();

        for (Player player : Bukkit.getOnlinePlayers()) {
            if (playerPrefs.isOptedOut(player.getUniqueId())) {
                continue;
            }
            World world = player.getWorld();
            if (!enabledWorlds.contains(world.getName())) {
                continue;
            }
            if (rnd.nextInt(100) >= 30) {
                continue;
            }
            Location loc = player.getLocation();
            int highest = world.getHighestBlockYAt(loc.getBlockX(), loc.getBlockZ());
            if (loc.getBlockY() + 2 < highest || !regionGuard.isExtrasAllowed(loc)) {
                continue;
            }
            long time = world.getTime();
            boolean isNight = time >= 13000L && time <= 23000L;
            if (isNight || world.hasStorm()) {
                float pitch = 0.85f + rnd.nextFloat() * 0.35f;
                player.playSound(loc, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.12f, pitch);
            }
        }
    }

    private List<PlayerSnapshot> collectOpenSkyPlayers(Set<String> enabledWorlds, boolean requireClearNight, boolean skipStorm) {
        List<PlayerSnapshot> result = null;
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (player.getGameMode() == GameMode.SPECTATOR || player.isDead() || player.isInWater()
                    || playerPrefs.isOptedOut(player.getUniqueId())) {
                continue;
            }
            World world = player.getWorld();
            if (!enabledWorlds.contains(world.getName())) {
                continue;
            }
            if (requireClearNight) {
                long time = world.getTime();
                if (time < 13000L || time > 23000L || !world.isClearWeather()) {
                    continue;
                }
            } else if (!skipStorm && world.hasStorm()) {
                continue;
            }

            Location loc = player.getLocation();
            int highestY = world.getHighestBlockYAt(loc.getBlockX(), loc.getBlockZ());
            if (loc.getBlockY() + 2 < highestY || !regionGuard.isExtrasAllowed(loc)) {
                continue;
            }

            User user = PacketEvents.getAPI().getPlayerManager().getUser(player);
            if (user == null) {
                continue;
            }

            Vector dir = loc.getDirection();
            if (result == null) {
                result = new ArrayList<>(4);
            }
            result.add(new PlayerSnapshot(user, loc.getX(), loc.getY(), loc.getZ(), dir.getX(), dir.getY(), dir.getZ()));
        }
        return result == null ? List.of() : result;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerJoin(PlayerJoinEvent event) {
        if (!seasonService.isChristmasActive()) {
            return;
        }
        String rawMsg = configManager.get().christmasJoinMessage();
        if (rawMsg == null || rawMsg.isBlank()) {
            return;
        }
        Player player = event.getPlayer();
        if (playerPrefs.isOptedOut(player.getUniqueId())) {
            return;
        }
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (player.isOnline() && !playerPrefs.isOptedOut(player.getUniqueId())) {
                player.sendMessage(MM.deserialize(rawMsg));
            }
        }, 20L);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(PlayerQuitEvent event) {
        lastFireplaceMessageMs.remove(event.getPlayer().getUniqueId());
    }

    @SuppressWarnings("unchecked")
    private static Particle<ParticleDustData>[] createAuroraPalette() {
        return new Particle[] {
                new Particle<>(ParticleTypes.DUST, new ParticleDustData(2.6f, new Color(46, 232, 146))),
                new Particle<>(ParticleTypes.DUST, new ParticleDustData(2.8f, new Color(34, 211, 238))),
                new Particle<>(ParticleTypes.DUST, new ParticleDustData(2.5f, new Color(110, 231, 183))),
                new Particle<>(ParticleTypes.DUST, new ParticleDustData(2.7f, new Color(167, 139, 250)))
        };
    }

    @SuppressWarnings("unchecked")
    private static Particle<ParticleDustData>[] createFairyLightPalette() {
        // Larger scale (2.3f) extends Vanilla DUST lifetime (~2.3-2.8s); festive multi-color cozy bulbs
        return new Particle[] {
                new Particle<>(ParticleTypes.DUST, new ParticleDustData(2.3f, new Color(255, 210, 80))),  // Warm Gold
                new Particle<>(ParticleTypes.DUST, new ParticleDustData(2.3f, new Color(255, 242, 200))), // Warm White
                new Particle<>(ParticleTypes.DUST, new ParticleDustData(2.3f, new Color(235, 65, 60))),   // Christmas Red
                new Particle<>(ParticleTypes.DUST, new ParticleDustData(2.3f, new Color(70, 215, 115))),  // Pine Green
                new Particle<>(ParticleTypes.DUST, new ParticleDustData(2.3f, new Color(110, 195, 255))), // Soft Ice Blue
                new Particle<>(ParticleTypes.DUST, new ParticleDustData(2.3f, new Color(255, 155, 65)))   // Cozy Amber
        };
    }
}
