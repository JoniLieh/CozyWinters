package dev.cozywinter.biome;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.world.biome.Biome;
import com.github.retrooper.packetevents.protocol.world.biome.Biomes;
import com.github.retrooper.packetevents.util.mappings.VersionedRegistry;
import com.github.retrooper.packetevents.wrapper.configuration.server.WrapperConfigServerRegistryData;
import dev.cozywinter.config.ConfigManager;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Lock-free O(1) biome network-ID mapping cache.
 * <p>
 * Dynamically resolves biome keys (no hardcoded numeric IDs):
 * - Initialized at startup via PacketEvents' server-version Biome registry.
 * - Automatically refined from live {@code REGISTRY_DATA} ({@code minecraft:worldgen/biome}) packets
 *   sent by the server during player configuration, ensuring 100% accuracy across MC 26.3 -> 26.4+
 *   and custom datapack biomes.
 */
public final class BiomeMappingCache {

    private static final int[] EMPTY_MAP = new int[0];

    private final JavaPlugin plugin;
    private final ConfigManager configManager;

    /**
     * Ordered biome keys by network ID as sent in minecraft:worldgen/biome REGISTRY_DATA.
     * Null until the first player configures (fallback uses PacketEvents Biomes registry).
     */
    private volatile String[] liveRegistryKeys = null;

    /**
     * Primitive lookup table: index = original biome network ID, value = target biome network ID.
     * Replaced atomically on startup, registry update, and /winter reload.
     */
    private volatile int[] idMapping = EMPTY_MAP;

    public BiomeMappingCache(JavaPlugin plugin, ConfigManager configManager) {
        this.plugin = plugin;
        this.configManager = configManager;
    }

    /**
     * Builds the primitive int[] mapping table from the best available biome registry.
     */
    public synchronized void rebuild() {
        String[] live = this.liveRegistryKeys;
        if (live != null && live.length > 0) {
            this.idMapping = buildMappingFromOrderedKeys(live, configManager.get());
            return;
        }
        this.idMapping = buildMappingFromPacketEventsRegistry(configManager.get());
    }

    /**
     * Updates the ordered biome registry keys from an outgoing minecraft:worldgen/biome REGISTRY_DATA packet.
     * Called from the Netty I/O thread; only rebuilds if the registry layout actually changed.
     */
    public void updateFromRegistryPacket(List<WrapperConfigServerRegistryData.RegistryElement> elements) {
        if (elements == null || elements.isEmpty()) {
            return;
        }
        String[] existing = this.liveRegistryKeys;
        if (existing != null && existing.length == elements.size()) {
            boolean identical = true;
            for (int i = 0; i < existing.length; i++) {
                String key = ConfigManager.normalizeKey(elements.get(i).getId().toString());
                if (!existing[i].equals(key)) {
                    identical = false;
                    break;
                }
            }
            if (identical) {
                return;
            }
        }

        String[] keys = new String[elements.size()];
        for (int i = 0; i < elements.size(); i++) {
            keys[i] = ConfigManager.normalizeKey(elements.get(i).getId().toString());
        }
        synchronized (this) {
            this.liveRegistryKeys = keys;
            this.idMapping = buildMappingFromOrderedKeys(keys, configManager.get());
        }
        plugin.getLogger().info("Live REGISTRY_DATA (worldgen/biome) geladen: " + keys.length
                + " Biome, " + getMappedCount() + " gemappt.");
    }

    /**
     * Returns the current immutable lookup array for O(1) zero-allocation access in Netty thread.
     */
    public int[] getMappingTable() {
        return idMapping;
    }

    public boolean isUsingLiveRegistry() {
        return liveRegistryKeys != null && liveRegistryKeys.length > 0;
    }

    public int getMappedCount() {
        int[] map = idMapping;
        int count = 0;
        for (int i = 0; i < map.length; i++) {
            if (map[i] != i) {
                count++;
            }
        }
        return count;
    }

    private int[] buildMappingFromOrderedKeys(String[] orderedKeys, ConfigManager.Settings settings) {
        Map<String, Integer> keyToId = new HashMap<>(orderedKeys.length * 2);
        for (int i = 0; i < orderedKeys.length; i++) {
            keyToId.put(orderedKeys[i], i);
        }

        int[] table = new int[orderedKeys.length];
        for (int id = 0; id < orderedKeys.length; id++) {
            table[id] = resolveTargetId(id, orderedKeys[id], keyToId, settings);
        }
        return table;
    }

    private int[] buildMappingFromPacketEventsRegistry(ConfigManager.Settings settings) {
        ClientVersion version = PacketEvents.getAPI().getServerManager().getVersion().toClientVersion();
        VersionedRegistry<Biome> registry = Biomes.getRegistry();

        Map<String, Integer> keyToId = new HashMap<>();
        int maxId = -1;
        for (Biome biome : registry.getEntries()) {
            int id = biome.getId(version);
            if (id >= 0) {
                String key = ConfigManager.normalizeKey(biome.getName().toString());
                keyToId.put(key, id);
                if (id > maxId) {
                    maxId = id;
                }
            }
        }

        if (maxId < 0) {
            return EMPTY_MAP;
        }

        String[] orderedKeys = new String[maxId + 1];
        for (Map.Entry<String, Integer> entry : keyToId.entrySet()) {
            orderedKeys[entry.getValue()] = entry.getKey();
        }

        int[] table = new int[maxId + 1];
        for (int id = 0; id <= maxId; id++) {
            String key = orderedKeys[id];
            table[id] = (key == null) ? id : resolveTargetId(id, key, keyToId, settings);
        }
        return table;
    }

    private int resolveTargetId(
            int originalId,
            String key,
            Map<String, Integer> keyToId,
            ConfigManager.Settings settings
    ) {
        // Strict biome whitelist: only mapped temperate biomes are spoofed.
        String explicitTarget = settings.biomeMappings().get(key);
        if (explicitTarget == null) {
            return originalId;
        }
        Integer targetId = keyToId.get(explicitTarget);
        if (targetId != null) {
            return targetId;
        }
        plugin.getLogger().warning("Zielbiom '" + explicitTarget + "' fuer '" + key + "' nicht gefunden.");
        return originalId;
    }
}
