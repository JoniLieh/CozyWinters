package dev.cozywinter.packet;

import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.packettype.PacketTypeCommon;
import com.github.retrooper.packetevents.protocol.world.chunk.BaseChunk;
import com.github.retrooper.packetevents.protocol.world.chunk.Column;
import com.github.retrooper.packetevents.protocol.world.chunk.impl.v_1_18.Chunk_v1_18;
import com.github.retrooper.packetevents.protocol.world.chunk.palette.DataPalette;
import com.github.retrooper.packetevents.protocol.world.chunk.palette.SingletonPalette;
import com.github.retrooper.packetevents.resources.ResourceLocation;
import com.github.retrooper.packetevents.wrapper.configuration.server.WrapperConfigServerRegistryData;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerChunkBiomes;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerChunkData;
import dev.cozywinter.biome.BiomeMappingCache;
import dev.cozywinter.config.PlayerPreferenceService;
import dev.cozywinter.season.SeasonService;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Netty I/O thread packet listener for client-side biome spoofing.
 * <p>
 * Performance guarantees:
 * - Zero Bukkit API calls.
 * - Immediate early-return when winter is inactive or player is not in an enabled world.
 * - O(1) primitive int[] lookup; SingletonPalette fast-path avoids 4x4x4 loops completely.
 * - Only marks packets for re-encoding when at least one biome ID actually changed.
 */
public final class ChunkBiomeSpoofer extends PacketListenerAbstract {

    private static final ResourceLocation BIOME_REGISTRY_KEY = ResourceLocation.minecraft("worldgen/biome");
    private static final Field CHUNK_BIOME_SECTIONS_FIELD = resolveChunkBiomeSectionsField();

    private final SeasonService seasonService;
    private final BiomeMappingCache biomeCache;
    private final PlayerWorldTracker worldTracker;
    private final PlayerPreferenceService playerPrefs;
    private final AtomicLong spoofedChunks = new AtomicLong();

    public ChunkBiomeSpoofer(
            SeasonService seasonService,
            BiomeMappingCache biomeCache,
            PlayerWorldTracker worldTracker,
            PlayerPreferenceService playerPrefs
    ) {
        super(PacketListenerPriority.NORMAL);
        this.seasonService = seasonService;
        this.biomeCache = biomeCache;
        this.worldTracker = worldTracker;
        this.playerPrefs = playerPrefs;
    }

    @Override
    public void onPacketSend(PacketSendEvent event) {
        PacketTypeCommon type = event.getPacketType();

        // Capture live server biome registry IDs during configuration (works across 26.3 -> 26.4+ & datapacks)
        if (type == PacketType.Configuration.Server.REGISTRY_DATA) {
            handleRegistryData(event);
            return;
        }

        // Fast early return: 0 work when winter is off
        if (!seasonService.isWinterActive()) {
            return;
        }

        if (type == PacketType.Play.Server.CHUNK_DATA) {
            UUID uuid = event.getUser().getUUID();
            if (!worldTracker.isInEnabledWorld(uuid) || playerPrefs.isOptedOut(uuid)) {
                return;
            }
            handleChunkData(event);
        } else if (type == PacketType.Play.Server.CHUNK_BIOMES) {
            UUID uuid = event.getUser().getUUID();
            if (!worldTracker.isInEnabledWorld(uuid) || playerPrefs.isOptedOut(uuid)) {
                return;
            }
            handleChunkBiomes(event);
        }
    }

    private void handleRegistryData(PacketSendEvent event) {
        WrapperConfigServerRegistryData packet = new WrapperConfigServerRegistryData(event);
        ResourceLocation registryKey = packet.getRegistryKey();
        if (BIOME_REGISTRY_KEY.equals(registryKey)) {
            biomeCache.updateFromRegistryPacket(packet.getElements());
        }
    }

    private void handleChunkData(PacketSendEvent event) {
        int[] mapping = biomeCache.getMappingTable();
        if (mapping.length == 0) {
            return;
        }

        WrapperPlayServerChunkData packet = new WrapperPlayServerChunkData(event);
        Column column = packet.getColumn();
        if (column == null) {
            return;
        }
        BaseChunk[] sections = column.getChunks();
        if (sections == null) {
            return;
        }

        boolean modified = false;
        for (BaseChunk section : sections) {
            if (section instanceof Chunk_v1_18 modernSection) {
                DataPalette biomeData = modernSection.getBiomeData();
                if (biomeData != null && rewritePalette(biomeData, mapping)) {
                    modified = true;
                }
            }
        }

        if (modified) {
            spoofedChunks.incrementAndGet();
            event.markForReEncode(true);
        }
    }

    @SuppressWarnings("unchecked")
    private void handleChunkBiomes(PacketSendEvent event) {
        if (CHUNK_BIOME_SECTIONS_FIELD == null) {
            return;
        }
        int[] mapping = biomeCache.getMappingTable();
        if (mapping.length == 0) {
            return;
        }

        WrapperPlayServerChunkBiomes packet = new WrapperPlayServerChunkBiomes(event);
        Map<?, WrapperPlayServerChunkBiomes.ChunkBiomeData> chunks = packet.getChunks();
        if (chunks == null || chunks.isEmpty()) {
            return;
        }

        boolean modified = false;
        for (WrapperPlayServerChunkBiomes.ChunkBiomeData data : chunks.values()) {
            try {
                List<DataPalette> palettes = (List<DataPalette>) CHUNK_BIOME_SECTIONS_FIELD.get(data);
                if (palettes != null) {
                    for (DataPalette biomeData : palettes) {
                        if (biomeData != null && rewritePalette(biomeData, mapping)) {
                            modified = true;
                        }
                    }
                }
            } catch (IllegalAccessException ignored) {
                return;
            }
        }

        if (modified) {
            spoofedChunks.incrementAndGet();
            event.markForReEncode(true);
        }
    }

    public long getSpoofedChunkCount() {
        return spoofedChunks.get();
    }

    /**
     * Rewrites biome IDs in a biome DataPalette in-place.
     * Supports both legacy 4x4x4 (bitShift=2) and MC 26.4+ 16x16x16 per-block biome palettes (bitShift=4).
     * Uses O(1) fast-paths for SingletonPalette, unchanged palettes, and palettes collapsing to a single target biome.
     */
    private static boolean rewritePalette(DataPalette biomeData, int[] mapping) {
        if (biomeData.palette instanceof SingletonPalette) {
            int original = biomeData.palette.idToState(0);
            if (original >= 0 && original < mapping.length) {
                int target = mapping[original];
                if (target != original) {
                    biomeData.palette = new SingletonPalette(target);
                    return true;
                }
            }
            return false;
        }

        // Fast-path for indirect palettes (ListPalette / MapPalette): check palette entries first!
        int paletteSize = biomeData.palette.size();
        if (paletteSize > 0 && paletteSize < 256) {
            boolean anyChanged = false;
            int singleTarget = -1;
            boolean allSameTarget = true;

            for (int i = 0; i < paletteSize; i++) {
                int orig = biomeData.palette.idToState(i);
                int target = (orig >= 0 && orig < mapping.length) ? mapping[orig] : orig;
                if (target != orig) {
                    anyChanged = true;
                }
                if (i == 0) {
                    singleTarget = target;
                } else if (target != singleTarget) {
                    allSameTarget = false;
                }
            }

            if (!anyChanged) {
                return false;
            }
            if (allSameTarget && singleTarget >= 0) {
                // Entire section collapses to one winter biome -> O(1) + smaller packet!
                biomeData.palette = new SingletonPalette(singleTarget);
                biomeData.storage = null;
                return true;
            }
        }

        // Dynamic dimension: 4 on <=26.3 (BIOME), 16 on 26.4+ (BIOME_26_4)
        int dim = 1 << biomeData.paletteType.getBitShift();
        boolean modified = false;
        for (int x = 0; x < dim; x++) {
            for (int y = 0; y < dim; y++) {
                for (int z = 0; z < dim; z++) {
                    int original = biomeData.get(x, y, z);
                    if (original >= 0 && original < mapping.length) {
                        int target = mapping[original];
                        if (target != original) {
                            biomeData.set(x, y, z, target);
                            modified = true;
                        }
                    }
                }
            }
        }
        return modified;
    }

    private static Field resolveChunkBiomeSectionsField() {
        try {
            Field field = WrapperPlayServerChunkBiomes.ChunkBiomeData.class.getDeclaredField("sections");
            field.setAccessible(true);
            return field;
        } catch (ReflectiveOperationException ignored) {
            return null;
        }
    }
}
