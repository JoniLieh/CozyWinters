package dev.cozywinter.command;

import dev.cozywinter.CozyWinterPlugin;
import dev.cozywinter.config.ConfigManager;
import dev.cozywinter.config.WinterMode;
import dev.cozywinter.refresh.ChunkRefreshService;
import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;

public final class WinterCommand implements BasicCommand {

    private static final MiniMessage MM = MiniMessage.miniMessage();
    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ISO_LOCAL_DATE;
    private static final DateTimeFormatter MONTH_DAY_FMT = DateTimeFormatter.ofPattern("MM-dd");

    private static final String PERM_STATUS = "cozywinter.status";
    private static final String PERM_TOGGLE = "cozywinter.toggle";
    private static final String PERM_ADMIN = "cozywinter.admin";

    private final CozyWinterPlugin plugin;

    public WinterCommand(CozyWinterPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public void execute(CommandSourceStack stack, String[] args) {
        CommandSender sender = stack.getSender();
        String sub = args.length == 0 ? "status" : args[0].toLowerCase(Locale.ROOT);

        switch (sub) {
            case "status" -> handleStatus(sender);
            case "toggle" -> handleToggle(sender);
            case "on" -> handleModeChange(sender, WinterMode.ON);
            case "off" -> handleModeChange(sender, WinterMode.OFF);
            case "auto" -> handleModeChange(sender, WinterMode.AUTO);
            case "snow" -> handleSnow(sender);
            case "reload" -> handleReload(sender);
            default -> sendPrefixed(sender, "unknown-subcommand",
                    "<red>Unknown command. Use <white>/winter <status|toggle|on|off|auto|snow|reload></white>.</red>");
        }
    }

    @Override
    public Collection<String> suggest(CommandSourceStack stack, String[] args) {
        if (args.length > 1) {
            return List.of();
        }
        CommandSender sender = stack.getSender();
        String prefix = args.length == 1 ? args[0].toLowerCase(Locale.ROOT) : "";
        List<String> suggestions = new ArrayList<>();

        if (sender.hasPermission(PERM_STATUS)) {
            addIfMatches(suggestions, "status", prefix);
        }
        if (plugin.getConfigManager().get().allowPlayerToggle()
                && (sender.hasPermission(PERM_TOGGLE) || sender.hasPermission(PERM_ADMIN))) {
            addIfMatches(suggestions, "toggle", prefix);
        }
        if (sender.hasPermission(PERM_ADMIN)) {
            addIfMatches(suggestions, "on", prefix);
            addIfMatches(suggestions, "off", prefix);
            addIfMatches(suggestions, "auto", prefix);
            addIfMatches(suggestions, "snow", prefix);
            addIfMatches(suggestions, "reload", prefix);
        }
        return suggestions;
    }

    @Override
    public boolean canUse(CommandSender sender) {
        return sender.hasPermission(PERM_STATUS) || sender.hasPermission(PERM_TOGGLE) || sender.hasPermission(PERM_ADMIN);
    }

    private void handleStatus(CommandSender sender) {
        if (!sender.hasPermission(PERM_STATUS) && !sender.hasPermission(PERM_ADMIN)) {
            sendNoPermission(sender);
            return;
        }
        ConfigManager.Settings settings = plugin.getConfigManager().get();
        boolean winterActive = plugin.getSeasonService().isWinterActive();
        Component statusComp = MM.deserialize(winterActive
                ? settings.message("status-active", "<aqua>AKTIV</aqua>")
                : settings.message("status-inactive", "<gray>INAKTIV</gray>"));

        sender.sendMessage(MM.deserialize(settings.message("status-header", "<aqua><bold>CozyWinter Status</bold></aqua>")));
        sender.sendMessage(MM.deserialize(
                settings.message("status-line-mode", "<gray>• Modus:</gray> <white><mode></white> <gray>(Winter: <status><gray> | Preset: <white><preset></white>)</gray>"),
                Placeholder.unparsed("mode", settings.mode().name()),
                Placeholder.component("status", statusComp),
                Placeholder.unparsed("preset", settings.preset().name())
        ));
        sender.sendMessage(MM.deserialize(
                settings.message("status-line-date", "<gray>• Datum:</gray> <white><date></white> <dark_gray>(<timezone>)</dark_gray>"),
                Placeholder.unparsed("date", plugin.getSeasonService().currentDate().format(DATE_FMT)),
                Placeholder.unparsed("timezone", settings.timezone().getId())
        ));
        sender.sendMessage(MM.deserialize(
                settings.message("status-line-window", "<gray>• Winterzeitraum:</gray> <white><start></white> <gray>bis</gray> <white><end></white>"),
                Placeholder.unparsed("start", settings.winterStart().format(MONTH_DAY_FMT)),
                Placeholder.unparsed("end", settings.winterEnd().format(MONTH_DAY_FMT))
        ));

        if (sender instanceof Player player) {
            String worldName = player.getWorld().getName();
            boolean enabled = settings.enabledWorlds().contains(worldName);
            Component worldStatus = MM.deserialize(enabled
                    ? settings.message("world-enabled", "<green>Aktiviert</green>")
                    : settings.message("world-disabled", "<yellow>Ignoriert</yellow>"));
            sender.sendMessage(MM.deserialize(
                    settings.message("status-line-world", "<gray>• Aktuelle Welt (<world>):</gray> <world_status>"),
                    Placeholder.unparsed("world", worldName),
                    Placeholder.component("world_status", worldStatus)
            ));
            String realBiome = ConfigManager.normalizeKey(player.getLocation().getBlock().getBiome().getKey().asString());
            String unchangedLabel = settings.message("biome-unchanged", "unchanged");
            String mappedBiome = settings.biomeMappings().getOrDefault(realBiome, unchangedLabel);
            String src = plugin.getBiomeMappingCache().isUsingLiveRegistry() ? "REGISTRY_DATA" : "Fallback";
            sender.sendMessage(MM.deserialize(
                    settings.message("status-line-biome", "<gray>• Your Biome:</gray> <white><real></white> <dark_gray>→</dark_gray> <aqua><mapped></aqua> <dark_gray>(<src>, <count> chunks spoofed)</dark_gray>"),
                    Placeholder.unparsed("real", realBiome),
                    Placeholder.unparsed("mapped", mappedBiome),
                    Placeholder.unparsed("src", src),
                    Placeholder.unparsed("count", String.valueOf(plugin.getChunkBiomeSpoofer().getSpoofedChunkCount()))
            ));
            if (settings.allowPlayerToggle()) {
                boolean optedOut = plugin.getPlayerPreferenceService().isOptedOut(player.getUniqueId());
                Component personalComp = MM.deserialize(optedOut
                        ? settings.message("personal-disabled", "<gray>OFF (Opted out)</gray>")
                        : settings.message("personal-enabled", "<aqua>ON</aqua>"));
                sender.sendMessage(MM.deserialize(
                        settings.message("status-line-personal", "<gray>• Your Winter:</gray> <personal> <dark_gray>(/winter toggle)</dark_gray>"),
                        Placeholder.component("personal", personalComp)
                ));
            }
        }
    }

    private void handleToggle(CommandSender sender) {
        ConfigManager.Settings settings = plugin.getConfigManager().get();
        if (!settings.allowPlayerToggle()) {
            sendPrefixed(sender, "toggle-disabled",
                    "<red>Personal winter toggling is disabled on this server.</red>");
            return;
        }
        if (!sender.hasPermission(PERM_TOGGLE) && !sender.hasPermission(PERM_ADMIN)) {
            sendNoPermission(sender);
            return;
        }
        if (!(sender instanceof Player player)) {
            sendPrefixed(sender, "player-only", "<red>This command can only be used by players.</red>");
            return;
        }
        boolean nowEnabled = plugin.getPlayerPreferenceService().toggle(player.getUniqueId());
        if (nowEnabled) {
            sendPrefixed(sender, "toggle-on",
                    "<aqua>Winter effects enabled</aqua> <gray>for you! Refreshing your chunks...</gray>");
        } else {
            sendPrefixed(sender, "toggle-off",
                    "<gray>Winter effects disabled for you. Refreshing your chunks...</gray>");
        }
        if (plugin.getSeasonService().isWinterActive()) {
            plugin.getChunkRefreshService().refreshPlayer(player);
        }
    }

    private void handleModeChange(CommandSender sender, WinterMode mode) {
        if (!sender.hasPermission(PERM_ADMIN)) {
            sendNoPermission(sender);
            return;
        }
        plugin.getConfigManager().persistMode(mode);
        plugin.getSeasonService().evaluate(false);
        plugin.getGroundWinterService().onWinterStateChanged();

        ConfigManager.Settings settings = plugin.getConfigManager().get();
        boolean winterActive = plugin.getSeasonService().isWinterActive();
        Component statusComp = MM.deserialize(winterActive
                ? settings.message("status-active", "<aqua>AKTIV</aqua>")
                : settings.message("status-inactive", "<gray>INAKTIV</gray>"));

        sendPrefixed(sender, "mode-changed",
                "<gray>Modus auf <aqua><mode></aqua> gesetzt. Winter ist jetzt <status>.</gray>",
                Placeholder.unparsed("mode", mode.name()),
                Placeholder.component("status", statusComp));

        ChunkRefreshService.RefreshSummary summary = plugin.getChunkRefreshService().refreshAllEnabledWorlds();
        if (summary.chunkCount() > 0) {
            sendPrefixed(sender, "refresh-started",
                    "<gray>Aktualisiere <white><chunks></white> Chunks fuer <white><players></white> Spieler...</gray>",
                    Placeholder.unparsed("chunks", String.valueOf(summary.chunkCount())),
                    Placeholder.unparsed("players", String.valueOf(summary.playerCount())));
        }
    }

    private void handleSnow(CommandSender sender) {
        if (!sender.hasPermission(PERM_ADMIN)) {
            sendNoPermission(sender);
            return;
        }
        if (!(sender instanceof Player player)) {
            sendPrefixed(sender, "player-only", "<red>Dieser Befehl kann nur von Spielern verwendet werden.</red>");
            return;
        }
        boolean started = plugin.getWeatherService().toggleSnow(player.getWorld());
        if (started) {
            sendPrefixed(sender, "snow-started",
                    "<aqua>Schneefall</aqua> <gray>in Welt <white><world></white> gestartet.</gray>",
                    Placeholder.unparsed("world", player.getWorld().getName()));
            if (!plugin.getSeasonService().isWinterActive()) {
                sendPrefixed(sender, "snow-not-winter",
                        "<yellow>Hinweis: Winter ist aktuell inaktiv – es wird Regen statt Schnee fallen.</yellow>");
            }
        } else {
            sendPrefixed(sender, "snow-stopped",
                    "<gray>Schneefall in Welt <white><world></white> gestoppt.</gray>",
                    Placeholder.unparsed("world", player.getWorld().getName()));
        }
    }

    private void handleReload(CommandSender sender) {
        if (!sender.hasPermission(PERM_ADMIN)) {
            sendNoPermission(sender);
            return;
        }
        ChunkRefreshService.RefreshSummary summary = plugin.reloadPlugin();
        sendPrefixed(sender, "reloaded", "<green>Konfiguration und Biom-Cache wurden live neu geladen.</green>");
        if (summary.chunkCount() > 0) {
            sendPrefixed(sender, "refresh-started",
                    "<gray>Aktualisiere <white><chunks></white> Chunks fuer <white><players></white> Spieler...</gray>",
                    Placeholder.unparsed("chunks", String.valueOf(summary.chunkCount())),
                    Placeholder.unparsed("players", String.valueOf(summary.playerCount())));
        }
    }

    private void sendNoPermission(CommandSender sender) {
        sendPrefixed(sender, "no-permission", "<red>Dazu hast du keine Berechtigung.</red>");
    }

    private void sendPrefixed(CommandSender sender, String key, String fallback, TagResolver... resolvers) {
        ConfigManager.Settings settings = plugin.getConfigManager().get();
        String prefix = settings.message("prefix", "");
        String body = settings.message(key, fallback);
        sender.sendMessage(MM.deserialize(prefix + body, resolvers));
    }

    private static void addIfMatches(List<String> target, String candidate, String prefix) {
        if (candidate.startsWith(prefix)) {
            target.add(candidate);
        }
    }
}
