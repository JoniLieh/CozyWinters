# CozyWinters

A lightweight, **real-life calendar-driven** **Paper 26.4+** plugin that automatically brings a cozy winter & holiday atmosphere to Survival servers — **set it and forget it**, with **zero survival penalties** (no temperature damage, no slowness, no frozen crops).

![CozyWinters Preview](assets/winter-preview.gif)

---

## Gallery

| | |
| :---: | :---: |
| ![Frozen River at Sunset](assets/frozen-river-sunset.png)<br>*Frozen river & snowy landscape at sunset* | ![Christmas Tree Lights](assets/christmas-tree.png)<br>*Calm multi-color fairy lights on lit spruce trees* |
| ![Indoor Coziness](assets/indoor-cozy.png)<br>*Campfire warmth aura, candles & 26.4 Ice Crystals* | ![Lantern Halos](assets/lantern-halos.png)<br>*Warm & soul lantern glow halos* |
| ![Roof Icicles](assets/roof-icicles.png)<br>*26.4 growing exterior roof icicles* | ![Snow Fox](assets/snow-fox.png)<br>*Winter wildlife: natural snow foxes* |
| ![Snowfall Fog](assets/snowfall-fog.png)<br>*Gentle snowfall across temperate biomes* | ![Biome Transition](assets/biome-boundary.png)<br>*Sharp winter/warm transition (badlands edge / unrefreshed chunk)* |

---

## Why CozyWinters?

Most season plugins either turn winter into a survival chore (temperature damage, freezing mechanics, ruined crops) or tie seasons to in-game days instead of the **real-world calendar**. I built **CozyWinters** for my own Survival server because no up-to-date Paper plugin offered **automatic, real-life date-driven winter** — just install it once, leave the server running year-round, and winter automatically arrives in December, celebrates Advent, Christmas, and New Year's Eve, and melts away cleanly when spring comes.

Everything stays lightweight, configurable via simple presets, and cleanly respects existing plugins like ViaVersion/ViaBackwards, BlueMap, and ViewDistanceTweaks.

---

## Features

### Real-Life Calendar Automation (Set & Forget)
- **Automatic Real-World Date Detection (`mode: AUTO`):** Uses your server's real system date (`LocalDate` + configurable IANA timezone, e.g. `Europe/Berlin`) with year-wrapping `MM-DD` windows (default `12-01` to `02-28`).
- **Zero Admin Maintenance:** Leave CozyWinters installed year-round — when winter starts, snowfall, biomes, and cozy extras activate automatically; when winter ends, everything refreshes and auto-melts back to normal with **0 overhead** during spring/summer/autumn.
- **Automatic Holiday Events:** Advent Calendar (Dec 1–24), Christmas join greeting (Dec 20–26), and New Year's Eve fireworks (Dec 31 23:55 – Jan 1 00:15) all trigger automatically by real-world date.
- **Instant Override Anytime:** Admins can still switch `/winter on`, `/winter off`, or `/winter auto` live at any moment.
- **Per-Player Winter Opt-Out (`/winter toggle`):** Winter is enabled by default for everyone, but players can toggle winter effects off for themselves (`allow-player-toggle: true`, persisted in `player-prefs.yml`). Opted-out players see original biomes, no cozy particles/sounds/fireworks, and chunks occupied only by opted-out players do not accumulate snow, ice, icicles, or winter wildlife.

### Client-Side Biome Spoofing (Netty I/O Thread, 0 ms Main-Thread Impact)
- Intercepts outgoing `CHUNK_DATA` and `CHUNK_BIOMES` packets via **PacketEvents** so real Vanilla snow falls across temperate biomes and foliage/grass take on a wintry look.
- **Full Minecraft 26.4 `BIOME_26_4` (`16×16×16`) support** with O(1) fast-paths (`SingletonPalette` + single-target palette collapse) and dynamic registry resolution (`REGISTRY_DATA`, zero hardcoded biome IDs).
- **Strict Biome Whitelist:** Only temperate Overworld surface biomes (forests, plains, rivers, beaches, oceans, including `dappled_forest` & `stony_peaks`) are transformed. Deserts, badlands, savannas, caves (including 26.4 `ice_caves`), Nether, End, and existing winter biomes remain untouched automatically.
- **Throttled Live Chunk Refresh:** Switching `/winter on|off|auto` smoothly updates `player.getSentChunks()` without lag spikes.

### Ground Snow, Ice & 26.4 Roof Icicles (`ground-effects.mode`)
- **`NONE` (Pure Client / Zero World Changes):** 100% traceless — no blocks are ever modified on disk.
- **`SERVER_BLOCKS` (Cozy Survival Default):**
  - Throttled Vanilla-style snow accumulation (natural terrain/leaves only by default, protecting roofs, paths, and redstone; torch/lantern light protection; proper `snowy=true/false` grass sides).
  - Natural shoreline water freezing with farmland/crop protection (`protect-farmland-radius`) and light protection.
  - **26.4 Exterior Roof Icicles:** Sparsely spaced (≥ 3 blocks apart) hanging `ICICLE` tips on exterior roof overhangs (strict outdoor skylight check — never inside attics/rooms), growing slowly up to 3 blocks.
  - **Fast Systematic Auto-Melt:** When winter ends or `/winter off` is run, loaded non-winter chunks thaw systematically (~15–20s) without leaving stray snow patches or touching real winter biomes.

### Weather & Cozy Extras (All Individually Toggleable)
- **Day/Night Snowfall Control:** Separate day/night snowfall chances (`snow-chance-day-percent`, `snow-chance-night-percent`), thunderstorm suppression, and optional longer winter nights.
- **Night Sky & Outdoors:** Async-computed **Aurora Borealis**, **Shooting Stars**, subtle directional **Cold Breath** (`WHITE_SMOKE`), optional **Ambient Snowflakes**, and quiet **Amethyst Wind Chimes**.
- **Indoor Coziness (Unified 12-Block Chunk-Grouped Scan):**
  - **Fireplace Warmth Aura:** Warm embers, gentle Regeneration I, and cozy actionbar near lit campfires.
  - **Christmas Tree Fairy Lights:** Calm, multi-colored steady bulbs on lit `SPRUCE_LEAVES`.
  - **Candles, 26.4 Ice Crystals & Lantern Halos:** Golden candle sparkles, icy-blue `ICE_CRYSTAL` glints, and warm/soul lantern halos.
- **Winter Wildlife:** Natural foxes/rabbits spawn as snow foxes & white rabbits; rare capped snow foxes (avoiding chicken/rabbit pens) & adult-only shoreline polar bears; snow golem melt protection.
- **Real-Life Calendar Events:**
  - **Advent Calendar (Dec 1–24):** Daily survival gift on join (coal, ores, diamonds, candles, cookies, 26.4 `SNOW_BRICKS`, `CHISELED_PACKED_ICE`, `ICE_CRYSTAL`, and the new **`Flurry`** music disc, plus a Dec 24 special bundle).
  - **New Year's Eve Fireworks (Dec 31 23:55 – Jan 1 00:15):** Harmless celebratory sky fireworks.

---

## Presets & Configuration

`config.yml` is intentionally slim and preset-driven. Built-in **English (`en`)** and **German (`de`)** translations are included via `language: en | de`, and any message (including the fireplace actionbar and Advent messages) can be customized for any other language under `overrides.messages:`.

| Preset | Description |
| :--- | :--- |
| `COZY_DEFAULT` | *(Default)* Real 1-layer snow, ice & roof icicles + fast auto-melt + 75% night snow + all cozy extras & wildlife |
| `PURE_CLIENT` | Zero block/disk changes — biome spoofing, snowfall & cozy extras only |
| `HEAVY_WINTER` | Up to 3 snow layers, 100% night snowfall, ambient snow & all extras enabled |
| `PERFORMANCE_LITE` | Biome spoofing only — no ground blocks, no particle extras, no extra wildlife |

> **Config Hygiene:** CozyWinters **never** overwrites `config.yml` on shutdown. Only `/winter on|off|auto` updates the single `mode:` line in-place, preserving all comments and manual edits.

---

## Commands & Permissions

| Command | Permission | Description |
| :--- | :--- | :--- |
| `/winter status` | `cozywinter.status` *(default: `true`)* | Shows mode, preset, real-life date/timezone, world status & biome info |
| `/winter toggle` | `cozywinter.toggle` *(default: `true`)* | Toggles personal winter effects ON/OFF for yourself (stored in `player-prefs.yml`) |
| `/winter on` | `cozywinter.admin` *(default: `op`)* | Forces winter ON and refreshes chunks |
| `/winter off` | `cozywinter.admin` *(default: `op`)* | Pauses winter, refreshes chunks & triggers auto-melt |
| `/winter auto` | `cozywinter.admin` *(default: `op`)* | Uses real-life date range (`MM-DD`, year-wrapping) |
| `/winter snow` | `cozywinter.admin` *(default: `op`)* | Toggles calm snowfall in the current world |
| `/winter reload` | `cozywinter.admin` *(default: `op`)* | Live-reloads `config.yml`, presets & caches without restart |

---

## Optional Integrations

### PlaceholderAPI
Zero overhead when not installed. Available placeholders:
- `%cozywinters_active%` — `true` / `false` (global winter state)
- `%cozywinters_status%` — Localized status (`Active`/`Inactive` or `Aktiv`/`Inaktiv`)
- `%cozywinters_mode%` — Current mode (`AUTO`, `ON`, `OFF`)
- `%cozywinters_preset%` — Active preset name
- `%cozywinters_christmas%` — `true` / `false` (Christmas greeting window)
- `%cozywinters_window%` — Configured winter date window (e.g. `12-01 - 02-28`)
- `%cozywinters_personal%` — `true` / `false` (player's `/winter toggle` state)
- `%cozywinters_effective%` — `true` / `false` (winter active + enabled world + not opted out)

### WorldGuard
Zero overhead when not installed. Custom region flags (all default `ALLOW`):
- `cozywinters-snow` — Controls snow layers, ice freezing & roof icicles *(also respects WorldGuard's built-in `snow-fall` and `ice-form` flags)*
- `cozywinters-extras` — Controls cozy particles, campfire aura, ambient sounds & New Year fireworks
- `cozywinters-wildlife` — Controls extra winter wildlife spawns (snow foxes & polar bears)

---

## Installation

### Requirements
- **Paper 26.4.1+** (Java 25)
- **[PacketEvents](https://modrinth.com/plugin/packetevents) 2.15.2+** *(installed separately in `plugins/` — not shaded into CozyWinters)*

### Setup
1. Place `packetevents-spigot-2.15.2+.jar` and `CozyWinters-1.2.0.jar` into your server's `plugins/` directory.
2. Start the server to generate `plugins/CozyWinters/config.yml`.
3. Choose a `preset` or customize options, then apply live with `/winter reload`.

### Building from Source
```bash
# Linux / macOS
./gradlew clean build

# Windows (PowerShell)
.\gradlew.bat clean build
```
The compiled JAR is output to `build/libs/CozyWinters-1.2.0.jar`.

---

## Development & Transparency

This plugin was developed with the assistance of AI coding agents, guided, architected, audited, and tested with 11+ years of software development experience.

## License

Licensed under the [Creative Commons Attribution-NonCommercial-ShareAlike 4.0 International (CC BY-NC-SA 4.0)](LICENSE).
