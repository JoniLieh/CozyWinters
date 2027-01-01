package dev.cozywinter.config;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.MonthDay;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class ConfigManager {

    private static final int CURRENT_CONFIG_VERSION = 2;
    private static final Pattern MODE_LINE_PATTERN = Pattern.compile("(?m)^(\\s*mode\\s*:\\s*)([^#\\r\\n]*?)(\\s*(?:#.*)?)$");
    private static final Pattern CONFIG_VERSION_PATTERN = Pattern.compile("(?m)^(\\s*config-version\\s*:\\s*)([^#\\r\\n]*?)(\\s*(?:#.*)?)$");

    private static final Map<String, String> DEFAULT_BIOME_MAPPINGS = createDefaultBiomeMappings();
    private static final Map<String, String> DEFAULT_MESSAGES_EN = createDefaultMessagesEn();
    private static final Map<String, String> DEFAULT_MESSAGES_DE = createDefaultMessagesDe();

    private final JavaPlugin plugin;
    private final File configFile;
    private volatile Settings settings;

    public ConfigManager(JavaPlugin plugin) {
        this.plugin = plugin;
        this.configFile = new File(plugin.getDataFolder(), "config.yml");
    }

    public void load() {
        if (!configFile.exists()) {
            plugin.saveDefaultConfig();
        } else {
            upgradeConfigIfNeeded();
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(configFile);
        this.settings = parseSettings(yaml);
    }

    /**
     * Non-destructive config upgrade: appends newly introduced top-level keys without
     * rewriting existing YAML, preserving 100% of user comments, formatting, and edits.
     */
    private void upgradeConfigIfNeeded() {
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(configFile);
        int fileVersion = yaml.getInt("config-version", 1);
        if (fileVersion >= CURRENT_CONFIG_VERSION) {
            return;
        }
        try {
            String content = Files.readString(configFile.toPath(), StandardCharsets.UTF_8);
            String nl = content.contains("\r\n") ? "\r\n" : "\n";
            StringBuilder appended = new StringBuilder();
            List<String> addedKeys = new ArrayList<>();

            // v1 -> v2 (CozyWinters 1.1.0+): per-player opt-out toggle
            if (!yaml.contains("allow-player-toggle") && !content.contains("allow-player-toggle:")) {
                appended.append(nl)
                        .append("# Added by CozyWinters config upgrade (v1.1.0+):").append(nl)
                        .append("# Allow players to opt out of winter effects for themselves via /winter toggle").append(nl)
                        .append("allow-player-toggle: true").append(nl);
                addedKeys.add("allow-player-toggle");
            }

            String updated = content;
            if (!appended.isEmpty()) {
                if (!updated.endsWith("\n")) {
                    updated += nl;
                }
                updated += appended.toString();
            }

            Matcher verMatcher = CONFIG_VERSION_PATTERN.matcher(updated);
            if (verMatcher.find()) {
                updated = verMatcher.replaceFirst("$1" + CURRENT_CONFIG_VERSION + "$3");
            } else {
                if (!updated.endsWith("\n")) {
                    updated += nl;
                }
                updated += nl + "# Internal schema version for safe non-destructive config upgrades" + nl
                        + "config-version: " + CURRENT_CONFIG_VERSION + nl;
            }

            Files.writeString(configFile.toPath(), updated, StandardCharsets.UTF_8);
            if (!addedKeys.isEmpty()) {
                plugin.getLogger().info("Upgraded config.yml (v" + fileVersion + " -> v" + CURRENT_CONFIG_VERSION
                        + ") with new options: " + String.join(", ", addedKeys));
            }
        } catch (IOException ex) {
            plugin.getLogger().warning("Could not auto-upgrade config.yml: " + ex.getMessage());
        }
    }

    public Settings get() {
        return settings;
    }

    /**
     * Persists ONLY the top-level "mode:" line without rewriting the whole YAML file,
     * preserving all comments, formatting, and manual edits.
     */
    public void persistMode(WinterMode mode) {
        if (!configFile.exists()) {
            plugin.saveDefaultConfig();
        }
        try {
            String content = Files.readString(configFile.toPath(), StandardCharsets.UTF_8);
            Matcher matcher = MODE_LINE_PATTERN.matcher(content);
            String updated;
            if (matcher.find()) {
                updated = matcher.replaceFirst("$1" + mode.name() + "$3");
            } else {
                updated = "mode: " + mode.name() + System.lineSeparator() + content;
            }
            Files.writeString(configFile.toPath(), updated, StandardCharsets.UTF_8);
            Settings current = this.settings;
            if (current != null) {
                this.settings = current.withMode(mode);
            }
        } catch (IOException ex) {
            plugin.getLogger().warning("Konnte mode in config.yml nicht speichern: " + ex.getMessage());
        }
    }

    private Settings parseSettings(YamlConfiguration yaml) {
        String language = normalizeLanguage(yaml.getString("language", "en"));
        boolean isGerman = "de".equals(language);
        WinterPreset preset = WinterPreset.fromString(yaml.getString("preset", "COZY_DEFAULT"), WinterPreset.COZY_DEFAULT);
        WinterMode mode = WinterMode.fromString(yaml.getString("mode", "AUTO"), WinterMode.AUTO);
        boolean allowPlayerToggle = yaml.getBoolean("allow-player-toggle", true);

        ZoneId timezone;
        String tzRaw = yaml.getString("timezone", "Europe/Berlin");
        try {
            timezone = ZoneId.of(tzRaw);
        } catch (Exception ex) {
            plugin.getLogger().warning("Invalid timezone '" + tzRaw + "', falling back to Europe/Berlin.");
            timezone = ZoneId.of("Europe/Berlin");
        }

        MonthDay winterStart = parseMonthDay(yaml.getString("winter.start", "12-01"), MonthDay.of(12, 1));
        MonthDay winterEnd = parseMonthDay(yaml.getString("winter.end", "02-28"), MonthDay.of(2, 28));

        boolean christmasEnabled = yaml.getBoolean("christmas.enabled", true);
        MonthDay christmasStart = parseMonthDay(yaml.getString("christmas.start", "12-20"), MonthDay.of(12, 20));
        MonthDay christmasEnd = parseMonthDay(yaml.getString("christmas.end", "12-26"), MonthDay.of(12, 26));
        String defaultChristmasMsg = isGerman
                ? "<gradient:#ff4d4d:#ffd700>Frohe Weihnachten!</gradient> <gray>Geniess die gemütliche Winterzeit auf dem Server.</gray>"
                : "<gradient:#ff4d4d:#ffd700>Merry Christmas!</gradient> <gray>Enjoy the cozy winter season on the server.</gray>";
        String christmasJoinMessage = yaml.getString("christmas.join-message", defaultChristmasMsg);

        Set<String> enabledWorlds = new HashSet<>();
        for (String world : yaml.getStringList("enabled-worlds")) {
            if (world != null && !world.isBlank()) {
                enabledWorlds.add(world.trim());
            }
        }
        if (enabledWorlds.isEmpty()) {
            enabledWorlds.add("world");
        }

        // Strict biome whitelist: only biomes in biomeMappings are spoofed/snowed/melted.
        // Deserts, badlands, savannas, caves (incl. 26.4 ice_caves), and real winter biomes stay untouched automatically.
        Map<String, String> biomeMappings = new HashMap<>(DEFAULT_BIOME_MAPPINGS);
        applyBiomeMapSection(yaml.getConfigurationSection("overrides.biome-mappings"), biomeMappings);
        for (String excluded : normalizeKeySet(yaml.getStringList("overrides.exclude-biomes"))) {
            biomeMappings.remove(excluded);
        }

        int chunksPerTick = Math.max(1, firstInt(yaml, "overrides.refresh-chunks-per-tick", "refresh.chunks-per-tick", 12));

        // Weather (preset defaults + overrides)
        boolean weatherEnabled = yaml.getBoolean("weather.enabled", true);
        boolean suppressThunder = yaml.getBoolean("weather.suppress-thunder", false);
        boolean gentleSnowEnabled = yaml.getBoolean("weather.gentle-snow-enabled", true);
        int weatherCheckIntervalSec = Math.max(30, yaml.getInt("weather.check-interval-seconds", 300));
        int snowChanceDayPercent = Math.clamp(yaml.getInt("weather.snow-chance-day-percent", preset.snowChanceDayPercent), 0, 100);
        int snowChanceNightPercent = Math.clamp(yaml.getInt("weather.snow-chance-night-percent", preset.snowChanceNightPercent), 0, 100);
        int snowDurationSec = Math.max(30, yaml.getInt("weather.snow-duration-seconds", 480));
        int commandSnowDurationSec = Math.max(10, yaml.getInt("weather.command-snow-duration-seconds", 300));
        boolean longerNightsEnabled = yaml.getBoolean("weather.longer-nights", false);
        int nightExtensionPercent = Math.clamp(yaml.getInt("weather.night-extension-percent", 15), 5, 50);

        // Ground effects (preset defaults + overrides)
        GroundMode groundMode = GroundMode.fromString(yaml.getString("ground-effects.mode", preset.groundMode.name()), preset.groundMode);
        int groundIntervalTicks = Math.max(2, yaml.getInt("ground-effects.interval-ticks", 10));
        int groundAttemptsPerCycle = Math.clamp(yaml.getInt("ground-effects.attempts-per-cycle", 24), 1, 200);
        int groundRadiusChunks = Math.clamp(yaml.getInt("ground-effects.radius-chunks", 5), 1, 12);

        boolean snowAccumEnabled = firstBoolean(yaml, "ground-effects.snow-accumulation.enabled", "ground-effects.snow", true);
        boolean snowOnlyDuringSnowfall = firstBoolean(yaml, "ground-effects.only-during-snowfall", "ground-effects.snow-accumulation.only-during-snowfall", preset.snowOnlyDuringSnowfall);
        int snowMaxLayers = Math.clamp(firstInt(yaml, "ground-effects.snow-max-layers", "ground-effects.snow-accumulation.max-layers", preset.snowMaxLayers), 1, 8);
        int snowMaxBlockLight = Math.clamp(firstInt(yaml, "ground-effects.snow-max-block-light", "ground-effects.snow-accumulation.max-block-light", 12), 0, 15);
        boolean snowNaturalBlocksOnly = firstBoolean(yaml, "ground-effects.natural-blocks-only", "ground-effects.snow-accumulation.natural-blocks-only", true);

        boolean iceFreezeEnabled = firstBoolean(yaml, "ground-effects.ice-freezing", "ground-effects.ice-freezing.enabled", preset.iceFreezeEnabled);
        boolean iciclesEnabled = yaml.getBoolean("ground-effects.icicles", preset.iciclesEnabled);
        int iceMaxBlockLight = Math.clamp(firstInt(yaml, "ground-effects.ice-max-block-light", "ground-effects.ice-freezing.max-block-light", 11), 0, 15);
        int icicleMaxBlockLight = Math.clamp(yaml.getInt("ground-effects.icicle-max-block-light", 13), 0, 15);
        int iceProtectFarmlandRadius = Math.clamp(yaml.getInt("ground-effects.ice-freezing.protect-farmland-radius", 4), 0, 8);
        boolean iceRequireAdjacent = yaml.getBoolean("ground-effects.ice-freezing.require-adjacent-solid-or-ice", true);

        boolean autoMeltEnabled = firstBoolean(yaml, "ground-effects.auto-melt", "ground-effects.auto-melt.enabled", true);
        int autoMeltColumnsPerTick = Math.clamp(yaml.getInt("ground-effects.auto-melt.columns-per-tick", 96), 8, 512);

        // Cozy Extras (preset defaults + overrides)
        boolean auroraEnabled = firstBoolean(yaml, "extras.aurora", "extras.aurora.enabled", preset.auroraEnabled);
        boolean auroraOnlyClearNight = firstBoolean(yaml, "extras.aurora-only-clear-night", "extras.aurora.only-clear-night", true);
        int auroraIntervalTicks = Math.max(2, yaml.getInt("extras.aurora.interval-ticks", 8));
        int auroraParticlesPerPlayer = Math.clamp(yaml.getInt("extras.aurora.particles-per-player", 10), 1, 40);
        double auroraHeightOffset = yaml.getDouble("extras.aurora.height-offset", 28.0);
        double auroraRadius = Math.max(4.0, yaml.getDouble("extras.aurora.radius", 36.0));

        boolean ambientSnowEnabled = firstBoolean(yaml, "extras.ambient-snow", "extras.ambient-snow.enabled", preset.ambientSnowEnabled);
        int ambientSnowIntervalTicks = Math.max(2, yaml.getInt("extras.ambient-snow.interval-ticks", 6));
        int ambientSnowParticlesPerPlayer = Math.clamp(yaml.getInt("extras.ambient-snow.particles-per-player", 8), 1, 30);
        double ambientSnowRadius = Math.max(4.0, yaml.getDouble("extras.ambient-snow.radius", 16.0));

        boolean coldBreathEnabled = yaml.getBoolean("extras.cold-breath", preset.coldBreathEnabled);
        boolean campfireCozyEnabled = yaml.getBoolean("extras.campfire-cozy", preset.campfireCozyEnabled);
        boolean candlesEnabled = yaml.getBoolean("extras.candles", preset.candlesEnabled);
        boolean spruceLightsEnabled = yaml.getBoolean("extras.spruce-lights", preset.spruceLightsEnabled);
        boolean lanternHaloEnabled = yaml.getBoolean("extras.lantern-halo", preset.lanternHaloEnabled);
        boolean shootingStarsEnabled = yaml.getBoolean("extras.shooting-stars", preset.shootingStarsEnabled);
        boolean ambientSoundsEnabled = yaml.getBoolean("extras.ambient-sounds", preset.ambientSoundsEnabled);

        // Winter Wildlife
        boolean wildlifeEnabled = yaml.getBoolean("wildlife.enabled", preset.wildlifeEnabled);
        boolean wildlifeConvertSpawns = yaml.getBoolean("wildlife.convert-spawns", true);
        boolean wildlifeRarePolarBears = yaml.getBoolean("wildlife.rare-polar-bears", true);
        boolean wildlifeRareSnowFoxes = yaml.getBoolean("wildlife.rare-snow-foxes", true);
        boolean protectSnowGolems = yaml.getBoolean("wildlife.protect-snow-golems", true);

        // Calendar Events
        boolean adventCalendarEnabled = yaml.getBoolean("events.advent-calendar", true);
        boolean newYearFireworksEnabled = yaml.getBoolean("events.new-year-fireworks", true);

        // Messages (built-in EN or DE defaults + optional overrides for any language)
        Map<String, String> messages = new HashMap<>(isGerman ? DEFAULT_MESSAGES_DE : DEFAULT_MESSAGES_EN);
        applyStringMapSection(yaml.getConfigurationSection("messages"), messages);
        applyStringMapSection(yaml.getConfigurationSection("overrides.messages"), messages);

        return new Settings(
                language,
                preset,
                mode,
                allowPlayerToggle,
                timezone,
                winterStart,
                winterEnd,
                christmasEnabled,
                christmasStart,
                christmasEnd,
                christmasJoinMessage,
                Collections.unmodifiableSet(enabledWorlds),
                Collections.unmodifiableMap(biomeMappings),
                chunksPerTick,
                weatherEnabled,
                suppressThunder,
                gentleSnowEnabled,
                weatherCheckIntervalSec,
                snowChanceDayPercent,
                snowChanceNightPercent,
                snowDurationSec,
                commandSnowDurationSec,
                longerNightsEnabled,
                nightExtensionPercent,
                groundMode,
                groundIntervalTicks,
                groundAttemptsPerCycle,
                groundRadiusChunks,
                snowAccumEnabled,
                snowOnlyDuringSnowfall,
                snowMaxLayers,
                snowMaxBlockLight,
                snowNaturalBlocksOnly,
                iceFreezeEnabled,
                iciclesEnabled,
                iceMaxBlockLight,
                icicleMaxBlockLight,
                iceProtectFarmlandRadius,
                iceRequireAdjacent,
                autoMeltEnabled,
                autoMeltColumnsPerTick,
                auroraEnabled,
                auroraOnlyClearNight,
                auroraIntervalTicks,
                auroraParticlesPerPlayer,
                auroraHeightOffset,
                auroraRadius,
                ambientSnowEnabled,
                ambientSnowIntervalTicks,
                ambientSnowParticlesPerPlayer,
                ambientSnowRadius,
                coldBreathEnabled,
                campfireCozyEnabled,
                candlesEnabled,
                spruceLightsEnabled,
                lanternHaloEnabled,
                shootingStarsEnabled,
                ambientSoundsEnabled,
                wildlifeEnabled,
                wildlifeConvertSpawns,
                wildlifeRarePolarBears,
                wildlifeRareSnowFoxes,
                protectSnowGolems,
                adventCalendarEnabled,
                newYearFireworksEnabled,
                Collections.unmodifiableMap(messages)
        );
    }

    private static boolean firstBoolean(YamlConfiguration yaml, String primary, String secondary, boolean fallback) {
        if (yaml.isBoolean(primary)) {
            return yaml.getBoolean(primary);
        }
        if (yaml.isBoolean(secondary)) {
            return yaml.getBoolean(secondary);
        }
        return fallback;
    }

    private static int firstInt(YamlConfiguration yaml, String primary, String secondary, int fallback) {
        if (yaml.isInt(primary)) {
            return yaml.getInt(primary);
        }
        if (yaml.isInt(secondary)) {
            return yaml.getInt(secondary);
        }
        return fallback;
    }

    private static String firstString(YamlConfiguration yaml, String primary, String secondary, String fallback) {
        if (yaml.isString(primary)) {
            return yaml.getString(primary, fallback);
        }
        if (yaml.isString(secondary)) {
            return yaml.getString(secondary, fallback);
        }
        return fallback;
    }

    private static void applyBiomeMapSection(ConfigurationSection sec, Map<String, String> target) {
        if (sec == null) {
            return;
        }
        for (String key : sec.getKeys(false)) {
            String val = sec.getString(key);
            if (val != null && !val.isBlank()) {
                target.put(normalizeKey(key), normalizeKey(val));
            }
        }
    }

    private static void applyStringMapSection(ConfigurationSection sec, Map<String, String> target) {
        if (sec == null) {
            return;
        }
        for (String key : sec.getKeys(false)) {
            String val = sec.getString(key);
            if (val != null) {
                target.put(key, val);
            }
        }
    }

    private MonthDay parseMonthDay(String raw, MonthDay fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            return MonthDay.parse("--" + raw.trim());
        } catch (DateTimeParseException ex) {
            plugin.getLogger().warning("Ungueltiges Datum '" + raw + "' (erwartet MM-DD), nutze " + fallback);
            return fallback;
        }
    }

    private static Set<String> normalizeKeySet(List<String> keys) {
        Set<String> set = new HashSet<>(keys.size());
        for (String key : keys) {
            if (key != null && !key.isBlank()) {
                set.add(normalizeKey(key));
            }
        }
        return set;
    }

    public static String normalizeKey(String key) {
        String trimmed = key.trim().toLowerCase(Locale.ROOT);
        return trimmed.contains(":") ? trimmed : "minecraft:" + trimmed;
    }

    private static Map<String, String> createDefaultBiomeMappings() {
        Map<String, String> m = new HashMap<>();
        for (String forest : List.of(
                "minecraft:forest", "minecraft:birch_forest", "minecraft:old_growth_birch_forest",
                "minecraft:dark_forest", "minecraft:dappled_forest", "minecraft:flower_forest", "minecraft:taiga",
                "minecraft:old_growth_pine_taiga", "minecraft:old_growth_spruce_taiga",
                "minecraft:cherry_grove", "minecraft:pale_garden", "minecraft:jungle",
                "minecraft:sparse_jungle", "minecraft:bamboo_jungle", "minecraft:windswept_forest")) {
            m.put(forest, "minecraft:snowy_taiga");
        }
        m.put("minecraft:river", "minecraft:frozen_river");
        m.put("minecraft:beach", "minecraft:snowy_beach");
        for (String plains : List.of(
                "minecraft:plains", "minecraft:sunflower_plains", "minecraft:meadow",
                "minecraft:swamp", "minecraft:mangrove_swamp", "minecraft:windswept_hills",
                "minecraft:windswept_gravelly_hills", "minecraft:stony_peaks",
                "minecraft:stony_shore", "minecraft:mushroom_fields")) {
            m.put(plains, "minecraft:snowy_plains");
        }
        m.put("minecraft:ocean", "minecraft:frozen_ocean");
        m.put("minecraft:lukewarm_ocean", "minecraft:frozen_ocean");
        m.put("minecraft:deep_ocean", "minecraft:deep_frozen_ocean");
        m.put("minecraft:deep_lukewarm_ocean", "minecraft:deep_frozen_ocean");
        return Collections.unmodifiableMap(m);
    }

    private static String normalizeLanguage(String raw) {
        if (raw == null || raw.isBlank()) {
            return "en";
        }
        String lower = raw.trim().toLowerCase(Locale.ROOT);
        return lower.startsWith("de") ? "de" : "en";
    }

    private static Map<String, String> createDefaultMessagesEn() {
        Map<String, String> m = new HashMap<>();
        m.put("prefix", "<gradient:#7dd3fc:#e0f2fe><bold>CozyWinters</bold></gradient> <dark_gray>»</dark_gray> ");
        m.put("no-permission", "<red>You do not have permission to do that.</red>");
        m.put("player-only", "<red>This command can only be used by players.</red>");
        m.put("unknown-subcommand", "<red>Unknown subcommand. Use <white>/winter <status|toggle|on|off|auto|snow|reload></white>.</red>");
        m.put("toggle-disabled", "<red>Personal winter toggling is disabled on this server.</red>");
        m.put("toggle-on", "<aqua>Winter effects enabled</aqua> <gray>for you. Refreshing nearby chunks...</gray>");
        m.put("toggle-off", "<gray>Winter effects <yellow>disabled</yellow> for you. Refreshing nearby chunks...</gray>");
        m.put("status-line-personal", "<gray>• Personal Winter:</gray> <personal_status> <dark_gray>(/winter toggle)</dark_gray>");
        m.put("personal-enabled", "<green>Enabled</green>");
        m.put("personal-disabled", "<yellow>Disabled</yellow>");
        m.put("mode-changed", "<gray>Mode set to <aqua><mode></aqua>. Winter is now <status>.</gray>");
        m.put("status-active", "<aqua>ACTIVE</aqua>");
        m.put("status-inactive", "<gray>INACTIVE</gray>");
        m.put("status-header", "<gradient:#7dd3fc:#e0f2fe><bold>CozyWinters Status</bold></gradient>");
        m.put("status-line-mode", "<gray>• Mode:</gray> <white><mode></white> <gray>(Winter: <status><gray> | Preset: <white><preset></white>)</gray>");
        m.put("status-line-date", "<gray>• Date:</gray> <white><date></white> <dark_gray>(<timezone>)</dark_gray>");
        m.put("status-line-window", "<gray>• Winter Window:</gray> <white><start></white> <gray>to</gray> <white><end></white>");
        m.put("status-line-world", "<gray>• Current World (<world>):</gray> <world_status>");
        m.put("status-line-biome", "<gray>• Your Biome:</gray> <white><real></white> <dark_gray>→</dark_gray> <aqua><mapped></aqua> <dark_gray>(<src>, <count> chunks spoofed)</dark_gray>");
        m.put("biome-unchanged", "unchanged");
        m.put("world-enabled", "<green>Enabled</green>");
        m.put("world-disabled", "<yellow>Ignored</yellow>");
        m.put("refresh-started", "<gray>Refreshing <white><chunks></white> chunks for <white><players></white> player(s)...</gray>");
        m.put("snow-started", "<aqua>Snowfall</aqua> <gray>started in world <white><world></white>.</gray>");
        m.put("snow-stopped", "<gray>Snowfall stopped in world <white><world></white>.</gray>");
        m.put("snow-not-winter", "<yellow>Note: Winter is currently inactive – it will rain instead of snow.</yellow>");
        m.put("reloaded", "<green>Configuration and biome cache reloaded live.</green>");
        m.put("fireplace-actionbar", "<gradient:#fb923c:#fde047>✦ The fireplace crackles warmly… ✦</gradient>");
        m.put("advent-day-message", "<gradient:#ffd700:#7dd3fc><bold>Advent Calendar – Day <day></bold></gradient> <gray>You received <white><reward></white>!</gray>");
        m.put("advent-eve-message", "<gradient:#ff4d4d:#ffd700><bold>Christmas Eve Gift (Dec 24)!</bold></gradient> <gray>You received <white><reward></white>!</gray>");
        return Collections.unmodifiableMap(m);
    }

    private static Map<String, String> createDefaultMessagesDe() {
        Map<String, String> m = new HashMap<>();
        m.put("prefix", "<gradient:#7dd3fc:#e0f2fe><bold>CozyWinters</bold></gradient> <dark_gray>»</dark_gray> ");
        m.put("no-permission", "<red>Dazu hast du keine Berechtigung.</red>");
        m.put("player-only", "<red>Dieser Befehl kann nur von Spielern verwendet werden.</red>");
        m.put("unknown-subcommand", "<red>Unbekannter Befehl. Nutze <white>/winter <status|toggle|on|off|auto|snow|reload></white>.</red>");
        m.put("toggle-disabled", "<red>Persönliches Umschalten ist auf diesem Server deaktiviert.</red>");
        m.put("toggle-on", "<aqua>Winter-Effekte</aqua> <gray>für dich <green>aktiviert</green>. Aktualisiere Chunks...</gray>");
        m.put("toggle-off", "<gray>Winter-Effekte für dich <yellow>deaktiviert</yellow>. Aktualisiere Chunks...</gray>");
        m.put("status-line-personal", "<gray>• Persönlicher Winter:</gray> <personal_status> <dark_gray>(/winter toggle)</dark_gray>");
        m.put("personal-enabled", "<green>Aktiviert</green>");
        m.put("personal-disabled", "<yellow>Deaktiviert</yellow>");
        m.put("mode-changed", "<gray>Modus auf <aqua><mode></aqua> gesetzt. Winter ist jetzt <status>.</gray>");
        m.put("status-active", "<aqua>AKTIV</aqua>");
        m.put("status-inactive", "<gray>INAKTIV</gray>");
        m.put("status-header", "<gradient:#7dd3fc:#e0f2fe><bold>CozyWinters Status</bold></gradient>");
        m.put("status-line-mode", "<gray>• Modus:</gray> <white><mode></white> <gray>(Winter: <status><gray> | Preset: <white><preset></white>)</gray>");
        m.put("status-line-date", "<gray>• Datum:</gray> <white><date></white> <dark_gray>(<timezone>)</dark_gray>");
        m.put("status-line-window", "<gray>• Winterzeitraum:</gray> <white><start></white> <gray>bis</gray> <white><end></white>");
        m.put("status-line-world", "<gray>• Aktuelle Welt (<world>):</gray> <world_status>");
        m.put("status-line-biome", "<gray>• Dein Biom:</gray> <white><real></white> <dark_gray>→</dark_gray> <aqua><mapped></aqua> <dark_gray>(<src>, <count> Chunks gespooft)</dark_gray>");
        m.put("biome-unchanged", "unveraendert");
        m.put("world-enabled", "<green>Aktiviert</green>");
        m.put("world-disabled", "<yellow>Ignoriert</yellow>");
        m.put("refresh-started", "<gray>Aktualisiere <white><chunks></white> Chunks fuer <white><players></white> Spieler...</gray>");
        m.put("snow-started", "<aqua>Schneefall</aqua> <gray>in Welt <white><world></white> gestartet.</gray>");
        m.put("snow-stopped", "<gray>Schneefall in Welt <white><world></white> gestoppt.</gray>");
        m.put("snow-not-winter", "<yellow>Hinweis: Winter ist aktuell inaktiv – es wird Regen statt Schnee fallen.</yellow>");
        m.put("reloaded", "<green>Konfiguration und Biom-Cache wurden live neu geladen.</green>");
        m.put("fireplace-actionbar", "<gradient:#fb923c:#fde047>✦ Es knistert gemütlich am Kamin… ✦</gradient>");
        m.put("advent-day-message", "<gradient:#ffd700:#7dd3fc><bold>Adventskalender – Türchen <day></bold></gradient> <gray>Du hast <white><reward></white> erhalten!</gray>");
        m.put("advent-eve-message", "<gradient:#ff4d4d:#ffd700><bold>Heiligabend-Geschenk (24. Dez)!</bold></gradient> <gray>Du hast <white><reward></white> erhalten!</gray>");
        return Collections.unmodifiableMap(m);
    }

    public record Settings(
            String language,
            WinterPreset preset,
            WinterMode mode,
            boolean allowPlayerToggle,
            ZoneId timezone,
            MonthDay winterStart,
            MonthDay winterEnd,
            boolean christmasEnabled,
            MonthDay christmasStart,
            MonthDay christmasEnd,
            String christmasJoinMessage,
            Set<String> enabledWorlds,
            Map<String, String> biomeMappings,
            int chunksPerTick,
            boolean weatherEnabled,
            boolean suppressThunder,
            boolean gentleSnowEnabled,
            int weatherCheckIntervalSec,
            int snowChanceDayPercent,
            int snowChanceNightPercent,
            int snowDurationSec,
            int commandSnowDurationSec,
            boolean longerNightsEnabled,
            int nightExtensionPercent,
            GroundMode groundMode,
            int groundIntervalTicks,
            int groundAttemptsPerCycle,
            int groundRadiusChunks,
            boolean snowAccumEnabled,
            boolean snowOnlyDuringSnowfall,
            int snowMaxLayers,
            int snowMaxBlockLight,
            boolean snowNaturalBlocksOnly,
            boolean iceFreezeEnabled,
            boolean iciclesEnabled,
            int iceMaxBlockLight,
            int icicleMaxBlockLight,
            int iceProtectFarmlandRadius,
            boolean iceRequireAdjacent,
            boolean autoMeltEnabled,
            int autoMeltColumnsPerTick,
            boolean auroraEnabled,
            boolean auroraOnlyClearNight,
            int auroraIntervalTicks,
            int auroraParticlesPerPlayer,
            double auroraHeightOffset,
            double auroraRadius,
            boolean ambientSnowEnabled,
            int ambientSnowIntervalTicks,
            int ambientSnowParticlesPerPlayer,
            double ambientSnowRadius,
            boolean coldBreathEnabled,
            boolean campfireCozyEnabled,
            boolean candlesEnabled,
            boolean spruceLightsEnabled,
            boolean lanternHaloEnabled,
            boolean shootingStarsEnabled,
            boolean ambientSoundsEnabled,
            boolean wildlifeEnabled,
            boolean wildlifeConvertSpawns,
            boolean wildlifeRarePolarBears,
            boolean wildlifeRareSnowFoxes,
            boolean protectSnowGolems,
            boolean adventCalendarEnabled,
            boolean newYearFireworksEnabled,
            Map<String, String> messages
    ) {
        public Settings withMode(WinterMode newMode) {
            return new Settings(
                    language, preset, newMode, allowPlayerToggle, timezone, winterStart, winterEnd,
                    christmasEnabled, christmasStart, christmasEnd, christmasJoinMessage,
                    enabledWorlds, biomeMappings,
                    chunksPerTick, weatherEnabled, suppressThunder, gentleSnowEnabled,
                    weatherCheckIntervalSec, snowChanceDayPercent, snowChanceNightPercent, snowDurationSec, commandSnowDurationSec,
                    longerNightsEnabled, nightExtensionPercent,
                    groundMode, groundIntervalTicks, groundAttemptsPerCycle, groundRadiusChunks,
                    snowAccumEnabled, snowOnlyDuringSnowfall, snowMaxLayers, snowMaxBlockLight, snowNaturalBlocksOnly,
                    iceFreezeEnabled, iciclesEnabled, iceMaxBlockLight, icicleMaxBlockLight, iceProtectFarmlandRadius, iceRequireAdjacent,
                    autoMeltEnabled, autoMeltColumnsPerTick,
                    auroraEnabled, auroraOnlyClearNight, auroraIntervalTicks, auroraParticlesPerPlayer,
                    auroraHeightOffset, auroraRadius,
                    ambientSnowEnabled, ambientSnowIntervalTicks, ambientSnowParticlesPerPlayer, ambientSnowRadius,
                    coldBreathEnabled, campfireCozyEnabled, candlesEnabled, spruceLightsEnabled,
                    lanternHaloEnabled, shootingStarsEnabled, ambientSoundsEnabled,
                    wildlifeEnabled, wildlifeConvertSpawns, wildlifeRarePolarBears, wildlifeRareSnowFoxes, protectSnowGolems,
                    adventCalendarEnabled, newYearFireworksEnabled,
                    messages
            );
        }

        public String message(String key, String fallback) {
            return messages.getOrDefault(key, fallback);
        }
    }
}
