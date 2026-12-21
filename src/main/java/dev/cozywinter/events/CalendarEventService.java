package dev.cozywinter.events;

import dev.cozywinter.config.ConfigManager;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FireworkEffect;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Firework;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.Month;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Real-life calendar seasonal events:
 * 1. Advent Calendar (Dec 1-24): 1x daily gift on player join (persisted in advent-claims.yml).
 * 2. New Year's Eve Fireworks (Dec 31 23:55 - Jan 1 00:15): harmless celebratory sky fireworks.
 */
public final class CalendarEventService implements Listener {

    private static final MiniMessage MM = MiniMessage.miniMessage();
    private static final Color[] FIREWORK_COLORS = {
            Color.fromRGB(255, 77, 77),
            Color.fromRGB(255, 215, 0),
            Color.fromRGB(56, 189, 248),
            Color.fromRGB(167, 139, 250),
            Color.fromRGB(74, 222, 128),
            Color.WHITE
    };

    private record AdventReward(Material material, int minAmount, int maxAmount, String displayName, int weight) {}

    private static final List<AdventReward> ADVENT_POOL = List.of(
            new AdventReward(Material.COAL, 6, 14, "Kohle", 18),
            new AdventReward(Material.RAW_IRON, 3, 7, "Roheisen", 16),
            new AdventReward(Material.RAW_COPPER, 6, 12, "Rohkupfer", 12),
            new AdventReward(Material.RAW_GOLD, 2, 5, "Rohgold", 12),
            new AdventReward(Material.LAPIS_LAZULI, 6, 14, "Lapislazuli", 10),
            new AdventReward(Material.REDSTONE, 8, 16, "Redstone", 10),
            new AdventReward(Material.EMERALD, 1, 3, "Smaragd", 8),
            new AdventReward(Material.DIAMOND, 1, 2, "Diamant", 6),
            new AdventReward(Material.COOKIE, 4, 10, "Kekse", 14),
            new AdventReward(Material.RED_CANDLE, 2, 6, "Weihnachtskerzen", 10),
            new AdventReward(Material.LANTERN, 1, 3, "Laternen", 10),
            new AdventReward(Material.SNOWBALL, 8, 16, "Schneebaelle", 8),
            new AdventReward(Material.SNOW_BRICKS, 8, 16, "Schneeziegel", 10),
            new AdventReward(Material.CHISELED_PACKED_ICE, 4, 8, "Gemeisseltes Packeis", 8),
            new AdventReward(Material.ICE_CRYSTAL, 2, 4, "Eiskristalle", 8),
            new AdventReward(Material.MUSIC_DISC_FLURRY, 1, 1, "Schallplatte 'Flurry'", 3),
            new AdventReward(Material.GOLDEN_APPLE, 1, 1, "Goldener Apfel", 5)
    );
    private static final int TOTAL_WEIGHT = ADVENT_POOL.stream().mapToInt(AdventReward::weight).sum();

    private final JavaPlugin plugin;
    private final ConfigManager configManager;
    private final NamespacedKey harmlessFireworkKey;
    private final File claimsFile;
    private final Set<UUID> pendingClaims = new HashSet<>();
    private YamlConfiguration claimsYaml;
    private BukkitTask newYearTask;

    public CalendarEventService(JavaPlugin plugin, ConfigManager configManager) {
        this.plugin = plugin;
        this.configManager = configManager;
        this.harmlessFireworkKey = new NamespacedKey(plugin, "harmless_firework");
        this.claimsFile = new File(plugin.getDataFolder(), "advent-claims.yml");
    }

    public void restart() {
        stop();
        loadClaims();
        if (configManager.get().newYearFireworksEnabled()) {
            this.newYearTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickNewYearFireworks, 60L, 60L);
        }
    }

    public void stop() {
        if (newYearTask != null) {
            newYearTask.cancel();
            newYearTask = null;
        }
    }

    private void loadClaims() {
        if (!claimsFile.exists()) {
            claimsYaml = new YamlConfiguration();
            return;
        }
        claimsYaml = YamlConfiguration.loadConfiguration(claimsFile);
    }

    private void saveClaims() {
        try {
            if (!plugin.getDataFolder().exists()) {
                plugin.getDataFolder().mkdirs();
            }
            claimsYaml.save(claimsFile);
        } catch (IOException ex) {
            plugin.getLogger().warning("Konnte advent-claims.yml nicht speichern: " + ex.getMessage());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerJoin(PlayerJoinEvent event) {
        tryScheduleAdventClaim(event.getPlayer(), 40L);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerWorldChange(PlayerChangedWorldEvent event) {
        tryScheduleAdventClaim(event.getPlayer(), 20L);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(PlayerQuitEvent event) {
        pendingClaims.remove(event.getPlayer().getUniqueId());
    }

    private void tryScheduleAdventClaim(Player player, long delayTicks) {
        ConfigManager.Settings settings = configManager.get();
        if (!settings.adventCalendarEnabled()) {
            return;
        }
        LocalDate today = LocalDate.now(settings.timezone());
        if (today.getMonth() != Month.DECEMBER || today.getDayOfMonth() > 24) {
            return;
        }
        UUID uuid = player.getUniqueId();
        String key = "claims." + uuid;
        String todayStr = today.toString();
        if (todayStr.equals(claimsYaml.getString(key)) || !pendingClaims.add(uuid)) {
            return;
        }

        int day = today.getDayOfMonth();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            pendingClaims.remove(uuid);
            if (!player.isOnline()) {
                return; // Disconnected before delivery -> do not burn today's claim!
            }
            ConfigManager.Settings cur = configManager.get();
            if (!cur.enabledWorlds().contains(player.getWorld().getName())
                    || player.getGameMode() == GameMode.SPECTATOR) {
                return; // Wait until player enters an enabled survival world
            }
            if (todayStr.equals(claimsYaml.getString(key))) {
                return;
            }
            claimsYaml.set(key, todayStr);
            saveClaims();
            giveAdventGift(player, day);
        }, delayTicks);
    }

    private void giveAdventGift(Player player, int day) {
        List<ItemStack> items = new ArrayList<>();
        String summary;

        if (day == 24) {
            items.add(new ItemStack(Material.DIAMOND, 2));
            items.add(new ItemStack(Material.GOLDEN_APPLE, 1));
            items.add(new ItemStack(Material.MUSIC_DISC_FLURRY, 1));
            items.add(new ItemStack(Material.ICE_CRYSTAL, 4));
            items.add(new ItemStack(Material.COOKIE, 8));
            items.add(new ItemStack(Material.RED_CANDLE, 4));
            summary = "2x Diamant, 1x Goldener Apfel, Schallplatte 'Flurry', 4x Eiskristalle, 8x Kekse & 4x Weihnachtskerzen";
        } else {
            AdventReward reward = rollReward();
            int amount = reward.minAmount() == reward.maxAmount()
                    ? reward.minAmount()
                    : ThreadLocalRandom.current().nextInt(reward.minAmount(), reward.maxAmount() + 1);
            items.add(new ItemStack(reward.material(), amount));
            summary = amount + "x " + reward.displayName();
        }

        for (ItemStack item : items) {
            Map<Integer, ItemStack> overflow = player.getInventory().addItem(item);
            for (ItemStack drop : overflow.values()) {
                player.getWorld().dropItemNaturally(player.getLocation(), drop);
            }
        }

        String title = (day == 24)
                ? "<gradient:#ff4d4d:#ffd700><bold>Heiligabend-Geschenk (24. Dez)!</bold></gradient>"
                : "<gradient:#ffd700:#7dd3fc><bold>Adventskalender – Tuerchen " + day + "</bold></gradient>";
        player.sendMessage(MM.deserialize(title + " <gray>Du hast <white>" + summary + "</white> erhalten!</gray>"));
        player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.45f, 1.35f);
    }

    private static AdventReward rollReward() {
        int roll = ThreadLocalRandom.current().nextInt(TOTAL_WEIGHT);
        int acc = 0;
        for (AdventReward reward : ADVENT_POOL) {
            acc += reward.weight();
            if (roll < acc) {
                return reward;
            }
        }
        return ADVENT_POOL.getFirst();
    }

    private void tickNewYearFireworks() {
        ConfigManager.Settings settings = configManager.get();
        if (!settings.newYearFireworksEnabled()) {
            return;
        }
        ZonedDateTime now = ZonedDateTime.now(settings.timezone());
        if (!isNewYearWindow(now)) {
            return;
        }

        Set<String> enabledWorlds = settings.enabledWorlds();
        ThreadLocalRandom rnd = ThreadLocalRandom.current();

        for (Player player : Bukkit.getOnlinePlayers()) {
            // Never expose vanished/invisible or spectator admins with real server-side fireworks!
            if (player.getGameMode() == GameMode.SPECTATOR || player.isInvisible() || player.isDead()) {
                continue;
            }
            World world = player.getWorld();
            if (!enabledWorlds.contains(world.getName())) {
                continue;
            }
            Location loc = player.getLocation();
            int highest = world.getHighestBlockYAt(loc.getBlockX(), loc.getBlockZ());
            if (loc.getBlockY() + 2 < highest) {
                continue;
            }
            if (rnd.nextInt(100) >= 55) {
                continue;
            }

            double dx = rnd.nextDouble(-18.0, 18.0);
            double dz = rnd.nextDouble(-18.0, 18.0);
            int fx = (int) Math.floor(loc.getX() + dx);
            int fz = (int) Math.floor(loc.getZ() + dz);
            if (!world.isChunkLoaded(fx >> 4, fz >> 4)) {
                continue;
            }
            int fy = world.getHighestBlockYAt(fx, fz) + 2;
            Location spawnLoc = new Location(world, fx + 0.5, fy, fz + 0.5);

            Firework fw = world.spawn(spawnLoc, Firework.class);
            fw.getPersistentDataContainer().set(harmlessFireworkKey, PersistentDataType.BYTE, (byte) 1);
            FireworkMeta meta = fw.getFireworkMeta();
            Color primary = FIREWORK_COLORS[rnd.nextInt(FIREWORK_COLORS.length)];
            Color fade = FIREWORK_COLORS[rnd.nextInt(FIREWORK_COLORS.length)];
            FireworkEffect.Type[] types = FireworkEffect.Type.values();
            meta.addEffect(FireworkEffect.builder()
                    .with(types[rnd.nextInt(types.length)])
                    .withColor(primary)
                    .withFade(fade)
                    .flicker(rnd.nextBoolean())
                    .trail(true)
                    .build());
            meta.setPower(rnd.nextInt(1, 3));
            fw.setFireworkMeta(meta);
        }
    }

    private static boolean isNewYearWindow(ZonedDateTime now) {
        Month month = now.getMonth();
        int day = now.getDayOfMonth();
        LocalTime time = now.toLocalTime();
        if (month == Month.DECEMBER && day == 31) {
            return !time.isBefore(LocalTime.of(23, 55));
        }
        if (month == Month.JANUARY && day == 1) {
            return !time.isAfter(LocalTime.of(0, 15));
        }
        return false;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onFireworkDamage(EntityDamageByEntityEvent event) {
        if (event.getDamager() instanceof Firework fw
                && fw.getPersistentDataContainer().has(harmlessFireworkKey, PersistentDataType.BYTE)) {
            event.setCancelled(true);
        }
    }
}
