package dev.cozywinter.config;

import java.util.Locale;

public enum WinterPreset {
    /** Standard: Echter 1-Layer-Schnee, Eis & Dach-Eiszapfen + Auto-Melt + 75% Nacht-Schnee + alle Cozy-Extras & Tiere. */
    COZY_DEFAULT(GroundMode.SERVER_BLOCKS, 1, true, true, true, 20, 75, true, false, true, true, true, true, true, true, true, true),
    /** Weg B: 100% spurlos, 0 Block-Aenderungen auf der Festplatte, Biom-Spoofing + Schneefall + Cozy-Extras. */
    PURE_CLIENT(GroundMode.NONE, 1, true, false, false, 20, 75, true, false, true, true, true, true, true, true, true, false),
    /** Tiefer Winter: Bis 3 Schneeschichten, Eis & Eiszapfen, jede Nacht Schnee (100%), Ambient-Schnee + alle Extras. */
    HEAVY_WINTER(GroundMode.SERVER_BLOCKS, 3, false, true, true, 40, 100, true, true, true, true, true, true, true, true, true, true),
    /** Minimal-Setup: Nur Biom-Spoofing, keine Boden-Bloecke, keine Partikel-Extras, keine Extra-Tiere. */
    PERFORMANCE_LITE(GroundMode.NONE, 1, true, false, false, 15, 50, false, false, false, false, false, false, false, false, false, false);

    public final GroundMode groundMode;
    public final int snowMaxLayers;
    public final boolean snowOnlyDuringSnowfall;
    public final boolean iceFreezeEnabled;
    public final boolean iciclesEnabled;
    public final int snowChanceDayPercent;
    public final int snowChanceNightPercent;
    public final boolean auroraEnabled;
    public final boolean ambientSnowEnabled;
    public final boolean coldBreathEnabled;
    public final boolean campfireCozyEnabled;
    public final boolean candlesEnabled;
    public final boolean spruceLightsEnabled;
    public final boolean lanternHaloEnabled;
    public final boolean shootingStarsEnabled;
    public final boolean ambientSoundsEnabled;
    public final boolean wildlifeEnabled;

    WinterPreset(
            GroundMode groundMode,
            int snowMaxLayers,
            boolean snowOnlyDuringSnowfall,
            boolean iceFreezeEnabled,
            boolean iciclesEnabled,
            int snowChanceDayPercent,
            int snowChanceNightPercent,
            boolean auroraEnabled,
            boolean ambientSnowEnabled,
            boolean coldBreathEnabled,
            boolean campfireCozyEnabled,
            boolean candlesEnabled,
            boolean spruceLightsEnabled,
            boolean lanternHaloEnabled,
            boolean shootingStarsEnabled,
            boolean ambientSoundsEnabled,
            boolean wildlifeEnabled
    ) {
        this.groundMode = groundMode;
        this.snowMaxLayers = snowMaxLayers;
        this.snowOnlyDuringSnowfall = snowOnlyDuringSnowfall;
        this.iceFreezeEnabled = iceFreezeEnabled;
        this.iciclesEnabled = iciclesEnabled;
        this.snowChanceDayPercent = snowChanceDayPercent;
        this.snowChanceNightPercent = snowChanceNightPercent;
        this.auroraEnabled = auroraEnabled;
        this.ambientSnowEnabled = ambientSnowEnabled;
        this.coldBreathEnabled = coldBreathEnabled;
        this.campfireCozyEnabled = campfireCozyEnabled;
        this.candlesEnabled = candlesEnabled;
        this.spruceLightsEnabled = spruceLightsEnabled;
        this.lanternHaloEnabled = lanternHaloEnabled;
        this.shootingStarsEnabled = shootingStarsEnabled;
        this.ambientSoundsEnabled = ambientSoundsEnabled;
        this.wildlifeEnabled = wildlifeEnabled;
    }

    public static WinterPreset fromString(String value, WinterPreset fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        try {
            return WinterPreset.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            return fallback;
        }
    }
}
